package edu.campus.lostfound.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;

/** Exercises the actual HTTP payload with a generated image and a local model stub. */
public class AssistantMultimodalSmoke {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROMPT = "请描述照片里水杯的颜色";
    private static final String ANSWER = "照片中有一个深蓝色的水杯。";

    public static void main(String[] args) throws Exception {
        var requests = new LinkedBlockingQueue<JsonNode>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                var request = JSON.readTree(exchange.getRequestBody());
                requests.add(request);
                boolean stream = request.path("stream").asBoolean();
                var choice = Map.of(stream ? "delta" : "message", Map.of("content", ANSWER), "finish_reason", "stop");
                var json = JSON.writeValueAsString(Map.of("choices", List.of(choice)));
                var body = (stream ? "data: " + json + "\n\ndata: [DONE]\n\n" : json).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", stream ? "text/event-stream" : "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var provider = new AssistantProvider(JSON, "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "");
            var sameModel = new ItemDescriptionAssistant(provider, "", "vision-chat");
            var agent = new AssistantAgent(provider, sameModel, null, JSON, null, null, "vision-chat");
            var image = image();
            var actor = UUID.randomUUID();
            var deltas = new ArrayList<String>();
            var result = agent.reply(input("auto"), image, actor, deltas::add, ignored -> {});
            check(result.answer().equals(ANSWER) && deltas.equals(List.of(ANSWER)), "Multimodal streaming failed");
            var chat = requests.remove();
            checkImageMessage(chat, "vision-chat");
            check(chat.path("stream").asBoolean() && chat.path("tools").isArray(), "Chat lost streaming or business tools");

            result = agent.reply(input("describe"), image, actor);
            check(result.results().getFirst().description().equals(ANSWER), "Description draft was lost");
            var draft = requests.remove();
            checkImageMessage(draft, "vision-chat");
            check(!draft.has("tools"), "Explicit photo skill unexpectedly depended on tool calling");

            var dedicated = new ItemDescriptionAssistant(provider, "dedicated-vision", "vision-chat");
            check(!dedicated.usesModel("vision-chat"), "The dedicated vision model should stay separate");
            dedicated.describe(image, PROMPT);
            checkImageMessage(requests.remove(), "dedicated-vision");

            agent.reply(input("auto"), null, actor);
            var textOnly = requests.remove();
            check(textOnly.path("messages").get(1).path("content").isTextual(), "Text-only messaging changed");
            check(requests.isEmpty(), "Unexpected additional model call");

            var route = new RouteAssistant(provider, JSON, null, "route") {
                @Override Draft analyze(String text) {
                    check(text.equals("图书馆\n后来去了教学楼"), "Route skill lost conversation evidence");
                    return new Draft(List.of(), null, "请补充遗失时间");
                }
            };
            var routeAgent = new AssistantAgent(provider, sameModel, route, JSON, null, null, "vision-chat");
            var progress = new ArrayList<String>();
            result = routeAgent.reply(new AssistantAgent.Input(List.of(new AssistantAgent.Turn("图书馆", "后来去了哪里？")),
                    "后来去了教学楼", "route", null, true), null, actor, ignored -> {}, progress::addAll);
            check(result.results().getFirst().type().equals("route") && result.results().getFirst().draft().question().equals("请补充遗失时间"),
                    "Explicit route skill lost its editable draft");
            check(progress.equals(List.of("analyze_lost_route")) && requests.isEmpty(), "Explicit route skill made redundant chat requests");

            var large = edu.campus.lostfound.media.MediaService.sanitizedJpeg(image(4800, 3200));
            var resized = ImageIO.read(new ByteArrayInputStream(large));
            check(resized.getWidth() == 1600 && resized.getHeight() == 1066, "Large image lost its expected dimensions");
            System.out.println("PASS: text and image in one streaming request, direct description draft, dedicated model override, text-only chat");
        } finally {
            server.stop(0);
        }
    }

    private static AssistantAgent.Input input(String skill) {
        return new AssistantAgent.Input(List.of(), PROMPT, skill, null, true);
    }

    private static void checkImageMessage(JsonNode request, String model) throws IOException {
        check(request.path("model").asText().equals(model), "Wrong model");
        var parts = request.path("messages").get(1).path("content");
        check(parts.isArray() && parts.size() == 2, "Expected text and image in one message");
        check(parts.get(0).path("type").asText().equals("text") && parts.get(0).path("text").asText().equals(PROMPT),
                "User text missing");
        var image = parts.get(1);
        var url = image.path("image_url").path("url").asText();
        var prefix = "data:image/jpeg;base64,";
        check(image.path("type").asText().equals("image_url") && url.startsWith(prefix), "Image data missing");
        var decoded = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(url.substring(prefix.length()))));
        check(decoded != null && decoded.getWidth() == 16, "Image payload was not a valid picture");
    }

    static MultipartFile image() throws IOException {
        return image(16, 16);
    }

    private static MultipartFile image(int width, int height) throws IOException {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", output);
        var bytes = output.toByteArray();
        return new MultipartFile() {
            public String getName() { return "file"; }
            public String getOriginalFilename() { return "sample.png"; }
            public String getContentType() { return "image/png"; }
            public boolean isEmpty() { return false; }
            public long getSize() { return bytes.length; }
            public byte[] getBytes() { return bytes; }
            public InputStream getInputStream() { return new ByteArrayInputStream(bytes); }
            public void transferTo(File file) throws IOException { Files.write(file.toPath(), bytes); }
        };
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
