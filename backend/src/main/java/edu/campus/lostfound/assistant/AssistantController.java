package edu.campus.lostfound.assistant;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.identity.IdentityModels.CurrentActor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import edu.campus.lostfound.common.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

@RestController
@RequestMapping("/api/v1/assistant")
class AssistantController {
    private final AssistantProvider provider;
    private final AssistantAdmission admission;
    private final RouteAssistant routes;
    private final ItemDescriptionAssistant descriptions;
    private final AssistantAgent agent;
    private final ObjectMapper json;
    private final String speech;

    AssistantController(AssistantProvider provider, AssistantAdmission admission, RouteAssistant routes,
                        ItemDescriptionAssistant descriptions, AssistantAgent agent, ObjectMapper json,
                        @Value("${app.assistant.speech-model}") String speech) {
        this.provider = provider;
        this.admission = admission;
        this.routes = routes;
        this.descriptions = descriptions;
        this.agent = agent;
        this.json = json;
        this.speech = speech;
    }

    record Description(String description) {}
    record Transcript(String transcript) {}
    record RouteInput(String text, boolean consent) {}

    @PostMapping(path = "/descriptions", consumes = "multipart/form-data")
    ApiResponses.Success<Description> describe(@RequestParam MultipartFile file, @RequestParam boolean consent,
                                                HttpServletRequest request, @AuthenticationPrincipal CurrentActor actor) {
        requireConsent(consent);
        return ApiResponses.success(request, admission.execute(actor.userId(), () -> {}, () -> new Description(descriptions.describe(file))));
    }

    @PostMapping(path = "/chat", consumes = "multipart/form-data")
    ApiResponses.Success<AssistantAgent.Reply> chat(@RequestPart("turn") AssistantAgent.Input input,
                                                     @RequestPart(value = "file", required = false) MultipartFile file,
                                                     HttpServletRequest request, @AuthenticationPrincipal CurrentActor actor) {
        requireConsent(input.consent());
        return ApiResponses.success(request, admission.execute(actor.userId(), () -> {}, () -> agent.reply(input, file, actor.userId())));
    }

    @PostMapping(path = "/chat/stream", consumes = "multipart/form-data", produces = "application/x-ndjson")
    void streamChat(@RequestPart("turn") AssistantAgent.Input input,
                    @RequestPart(value = "file", required = false) MultipartFile file,
                    HttpServletResponse response, @AuthenticationPrincipal CurrentActor actor) throws IOException {
        requireConsent(input.consent());
        response.setContentType("application/x-ndjson");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader("X-Accel-Buffering", "no");
        var output = response.getOutputStream();
        Consumer<Map<String, Object>> write = event -> {
            try {
                output.write(json.writeValueAsBytes(event));
                output.write('\n');
                output.flush();
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        };
        try {
            Map<String, Object> terminal;
            try {
                var reply = admission.execute(actor.userId(), () -> write.accept(Map.of("type", "queued")),
                        () -> agent.reply(input, file, actor.userId(), text -> write.accept(Map.of("type", "delta", "text", text)),
                                names -> write.accept(Map.of("type", "tools", "names", names))));
                terminal = Map.of("type", "done", "reply", reply);
            } catch (ApiFailure failure) {
                terminal = Map.of("type", "error", "status", failure.status(), "code", failure.code(),
                        "message", failure.getMessage());
            }
            write.accept(terminal);
        } catch (UncheckedIOException disconnected) {
            // The client disconnected. Unwinding closes the current upstream response.
        }
    }

    @PostMapping(path = "/transcriptions", consumes = "multipart/form-data")
    ApiResponses.Success<Transcript> transcribe(@RequestParam MultipartFile file, @RequestParam boolean consent,
                                               HttpServletRequest request, @AuthenticationPrincipal CurrentActor actor) throws IOException {
        requireConsent(consent);
        if (file.isEmpty()) throw ApiFailure.validation("未检测到录音，请重录或手动输入");
        if (file.getSize() > 10L * 1024 * 1024) throw ApiFailure.validation("录音不能超过 10 MB");
        String type = file.getContentType() == null ? "" : file.getContentType().split(";", 2)[0].toLowerCase(Locale.ROOT);
        String extension = switch (type) {
            case "audio/webm" -> "webm";
            case "audio/ogg" -> "ogg";
            case "audio/mp4" -> "m4a";
            case "audio/wav", "audio/x-wav" -> "wav";
            default -> throw ApiFailure.validation("浏览器录音格式暂不支持，请使用文字");
        };
        byte[] audio = file.getBytes();
        String transcript = admission.execute(actor.userId(), () -> {}, () -> provider.transcribe(speech, audio, extension, type));
        if (transcript.isBlank() || transcript.length() > 3000) {
            throw new ApiFailure(422, "ASSISTANT_EMPTY", "未听清录音，请重录或手动输入");
        }
        return ApiResponses.success(request, new Transcript(transcript));
    }

    @PostMapping(path = "/routes", consumes = "application/json")
    ApiResponses.Success<RouteAssistant.Draft> route(@RequestBody RouteInput input, HttpServletRequest request, @AuthenticationPrincipal CurrentActor actor) {
        requireConsent(input.consent());
        return ApiResponses.success(request, admission.execute(actor.userId(), () -> {}, () -> routes.analyze(input.text())));
    }

    private static void requireConsent(boolean consent) {
        if (!consent) throw ApiFailure.validation("请先确认同意发送本次材料");
    }
}
