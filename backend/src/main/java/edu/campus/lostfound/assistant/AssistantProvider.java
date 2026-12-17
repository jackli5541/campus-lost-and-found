package edu.campus.lostfound.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.lostfound.common.ApiFailure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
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
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
class AssistantProvider {
    private static final Logger LOGGER = LoggerFactory.getLogger(AssistantProvider.class);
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

    private JsonNode send(String model, String resource, String type, HttpRequest.BodyPublisher body, Duration timeout) {
        if (base.isEmpty() || model.isBlank()) {
            throw new ApiFailure(503, "ASSISTANT_NOT_CONFIGURED", "此功能暂未连接模型，可以继续手动填写");
        }
        if (!requests.tryAcquire()) {
            throw new ApiFailure(429, "ASSISTANT_BUSY", "助手正在处理其他任务，请稍后重试", 3L);
        }
        try {
            var request = HttpRequest.newBuilder(URI.create(base + resource)).timeout(timeout)
                    .header("Content-Type", type).header("Accept", "application/json");
            if (!key.isEmpty()) request.header("Authorization", "Bearer " + key);
            var exchange = http.sendAsync(request.POST(body).build(), info -> new LimitedResponse());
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

    private static final class LimitedResponse implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long bytes;

        @Override public CompletionStage<byte[]> getBody() { return delegate.getBody(); }

        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            delegate.onSubscribe(value);
        }

        @Override public void onNext(List<ByteBuffer> buffers) {
            for (var buffer : buffers) bytes += buffer.remaining();
            if (bytes > 64 * 1024) {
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
