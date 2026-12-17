package edu.campus.lostfound.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.campus.lostfound.common.ApiFailure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

@Component
class AssistantProvider {
    private static final Logger LOGGER = LoggerFactory.getLogger(AssistantProvider.class);
    private static final int MAX_ANSWER = 6000;
    private static final Duration STREAM_TIMEOUT = Duration.ofSeconds(40);
    private static final ScheduledThreadPoolExecutor STREAM_DEADLINES = new ScheduledThreadPoolExecutor(1, task -> {
        var thread = new Thread(task, "assistant-stream-deadline");
        thread.setDaemon(true);
        return thread;
    });

    static {
        STREAM_DEADLINES.setRemoveOnCancelPolicy(true);
    }
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final Semaphore requests = new Semaphore(4);
    private final ObjectMapper json;
    private final String base;
    private final String key;

    AssistantProvider(ObjectMapper json, @Value("${app.assistant.api-base}") String base,
                      @Value("${app.assistant.api-key}") String key) {
        this.json = json;
        this.base = base.strip().replaceAll("/+$", "");
        this.key = key.strip();
        if (!this.base.isEmpty()) {
            var uri = URI.create(this.base);
            boolean local = uri.getHost() != null && List.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost());
            if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                    || uri.getFragment() != null || (!"https".equals(uri.getScheme())
                    && !(local && "http".equals(uri.getScheme())))) {
                throw new IllegalArgumentException("Assistant endpoint requires HTTPS or loopback HTTP");
            }
        }
    }

    String chat(String model, String system, Object userContent, boolean structure) {
        var payload = json.createObjectNode();
        payload.put("model", model);
        payload.set("messages", json.valueToTree(List.of(Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", userContent))));
        if (structure) payload.putObject("response_format").put("type", "json_object");
        return send(model, "/chat/completions", "application/json", HttpRequest.BodyPublishers.ofString(payload.toString()),
                Duration.ofSeconds(13)).path("choices").path(0).path("message").path("content").asText("").strip();
    }

    JsonNode complete(String model, ArrayNode messages, List<Map<String, Object>> tools, Object toolChoice) {
        var payload = completionPayload(model, messages, tools, toolChoice);
        var message = send(model, "/chat/completions", "application/json",
                HttpRequest.BodyPublishers.ofString(payload.toString()), Duration.ofSeconds(13))
                .path("choices").path(0).path("message");
        if (!message.isObject()) throw unavailable();
        return message;
    }

    private ObjectNode completionPayload(String model, ArrayNode messages, List<Map<String, Object>> tools,
                                         Object toolChoice) {
        var payload = json.createObjectNode();
        payload.put("model", model);
        payload.set("messages", messages);
        if (!tools.isEmpty()) {
            payload.set("tools", json.valueToTree(tools));
            payload.set("tool_choice", json.valueToTree(toolChoice));
        }
        return payload;
    }

    JsonNode completeStream(String model, ArrayNode messages, List<Map<String, Object>> tools, Object toolChoice,
                            Consumer<String> onText) {
        var payload = completionPayload(model, messages, tools, toolChoice).put("stream", true);
        acquire(model);
        try {
            long started = System.nanoTime();
            var request = request("/chat/completions", "application/json", "text/event-stream", STREAM_TIMEOUT)
                    .POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build();
            var response = http.send(request, info ->
                    new LimitedResponse<>(HttpResponse.BodySubscribers.ofInputStream(), 1024 * 1024));
            try (var body = response.body()) {
                if (response.statusCode() < 200 || response.statusCode() >= 300
                        || !response.headers().firstValue("Content-Type").orElse("").startsWith("text/event-stream")) {
                    throw unavailable();
                }
                var deadline = STREAM_DEADLINES.schedule(() -> {
                    try {
                        body.close();
                    } catch (IOException ignored) {
                        // The response reader will report the interrupted stream.
                    }
                }, Math.max(0, STREAM_TIMEOUT.toNanos() - (System.nanoTime() - started)), TimeUnit.NANOSECONDS);
                try {
                    return readCompletion(new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8)), onText);
                } finally {
                    deadline.cancel(false);
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (IOException exception) {
            throw unavailable();
        } finally {
            requests.release();
        }
    }

    private JsonNode readCompletion(BufferedReader reader, Consumer<String> onText) throws IOException {
        var answer = new StringBuilder();
        var calls = new TreeMap<Integer, StreamToolCall>();
        boolean finished = false;
        for (String line; (line = reader.readLine()) != null;) {
            if (!line.startsWith("data:")) continue;
            String data = line.substring(5).stripLeading();
            if (data.equals("[DONE]")) {
                finished = true;
                break;
            }
            var event = json.readTree(data);
            if (event == null || event.has("error")) throw unavailable();
            var choice = event.path("choices").path(0);
            var delta = choice.path("delta");
            String part = delta.path("content").asText("");
            if (!part.isEmpty() && answer.length() < MAX_ANSWER) {
                part = part.substring(0, Math.min(part.length(), MAX_ANSWER - answer.length()));
                answer.append(part);
                onText.accept(part);
            }
            for (var tool : delta.path("tool_calls")) {
                int index = tool.path("index").asInt(-1);
                if (index < 0 || index >= 2) throw unavailable();
                calls.computeIfAbsent(index, ignored -> new StreamToolCall()).append(tool);
            }
            String reason = choice.path("finish_reason").asText("");
            if (reason.equals("content_filter") || (reason.equals("length") && !calls.isEmpty())) throw unavailable();
            if (!reason.isBlank()) {
                finished = true;
                break;
            }
        }
        if (!finished) throw unavailable();
        var message = json.createObjectNode().put("content", answer.toString());
        if (!calls.isEmpty()) {
            var tools = message.putArray("tool_calls");
            for (var call : calls.values()) {
                var tool = tools.addObject().put("id", call.id).put("type", call.type);
                tool.putObject("function").put("name", call.name.toString()).put("arguments", call.arguments.toString());
            }
        }
        return message;
    }

    private static final class StreamToolCall {
        private String id;
        private String type;
        private final StringBuilder name = new StringBuilder();
        private final StringBuilder arguments = new StringBuilder();

        void append(JsonNode delta) {
            if (delta.path("id").isTextual()) id = delta.path("id").asText();
            if (delta.path("type").isTextual()) type = delta.path("type").asText();
            name.append(delta.path("function").path("name").asText(""));
            arguments.append(delta.path("function").path("arguments").asText(""));
        }
    }

    String transcribe(String model, byte[] audio, String extension, String type) {
        var boundary = UUID.randomUUID().toString();
        var head = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n"
                + model + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"language\"\r\n\r\nzh"
                + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"clip."
                + extension + "\"\r\nContent-Type: " + type + "\r\n\r\n";
        var body = HttpRequest.BodyPublishers.ofByteArrays(List.of(head.getBytes(StandardCharsets.UTF_8), audio,
                ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8)));
        return send(model, "/audio/transcriptions", "multipart/form-data; boundary=" + boundary, body,
                Duration.ofSeconds(23)).path("text").asText("").strip();
    }

    private void acquire(String model) {
        if (base.isEmpty() || model.isBlank()) {
            throw new ApiFailure(503, "ASSISTANT_NOT_CONFIGURED", "此功能暂未连接模型，可以继续手动填写");
        }
        if (!requests.tryAcquire()) {
            throw new ApiFailure(429, "ASSISTANT_BUSY", "助手正在处理其他任务，请稍后重试", 3L);
        }
    }

    private HttpRequest.Builder request(String resource, String type, String accept, Duration timeout) {
        var request = HttpRequest.newBuilder(URI.create(base + resource)).timeout(timeout)
                .header("Content-Type", type).header("Accept", accept);
        if (!key.isEmpty()) request.header("Authorization", "Bearer " + key);
        return request;
    }

    private JsonNode send(String model, String resource, String type, HttpRequest.BodyPublisher body, Duration timeout) {
        acquire(model);
        try {
            var request = request(resource, type, "application/json", timeout).POST(body).build();
            var exchange = http.sendAsync(request,
                    info -> new LimitedResponse<>(HttpResponse.BodySubscribers.ofByteArray(), 64 * 1024));
            HttpResponse<byte[]> response;
            try {
                response = exchange.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException | InterruptedException exception) {
                exchange.cancel(true);
                throw exception;
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) throw unavailable();
            JsonNode result = json.readTree(response.body());
            if (result == null || !result.isObject()) throw unavailable();
            return result;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (TimeoutException exception) {
            LOGGER.warn("Assistant request timed out operation={}", resource);
            throw unavailable();
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof HttpTimeoutException) {
                LOGGER.warn("Assistant request timed out operation={}", resource);
            }
            throw unavailable();
        } catch (IOException exception) {
            throw unavailable();
        } finally {
            requests.release();
        }
    }

    private static final class LimitedResponse<T> implements HttpResponse.BodySubscriber<T> {
        private final HttpResponse.BodySubscriber<T> delegate;
        private final int limit;
        private Flow.Subscription subscription;
        private long bytes;

        LimitedResponse(HttpResponse.BodySubscriber<T> delegate, int limit) {
            this.delegate = delegate;
            this.limit = limit;
        }

        @Override public CompletionStage<T> getBody() { return delegate.getBody(); }

        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            delegate.onSubscribe(value);
        }

        @Override public void onNext(List<ByteBuffer> buffers) {
            for (var buffer : buffers) bytes += buffer.remaining();
            if (bytes > limit) {
                subscription.cancel();
                delegate.onError(new IOException("Assistant response exceeds size limit"));
            } else {
                delegate.onNext(buffers);
            }
        }

        @Override public void onError(Throwable failure) { delegate.onError(failure); }
        @Override public void onComplete() { delegate.onComplete(); }
    }

    private static ApiFailure unavailable() {
        return new ApiFailure(502, "ASSISTANT_PROVIDER_FAILED", "助手未能完成处理，请重试或继续手动填写");
    }
}
