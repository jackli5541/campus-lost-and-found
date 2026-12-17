package edu.campus.lostfound.assistant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.lostfound.common.ApiFailure;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

@Service
class AssistantAgent {
    private static final String DESCRIBE = "describe_item";
    private static final String ROUTE = "analyze_lost_route";
    private static final int MAX_HISTORY = 8;
    private static final String SYSTEM = """
            你是校园失物招领网站的寻物助手，使用简体中文自然对话，回答和校园寻物、拾获、认领交接有关的问题。
            可以根据之前的对话追问、补充和解释。回答简洁，可用 Markdown 的加粗、分段或列表突出重点。
            有本轮图片且用户想生成拾获描述时，调用 describe_item；没有图片就请用户添加图片。
            用户需要回溯遗失路线、提供或补充行程线索时，调用 analyze_lost_route（工具读取用户原话）。
            普通问答直接回复。根据本轮工具实际结果回答，优先使用工具给出的证据与待确认问题。
            站内操作指引：招领页可搜索拾获物、切换校园地图或点击「寻物登记」。
            「我的」页面包含「我的发布」「我的评论」「我的留言」「我的寻物登记」「我的认领」。
            找到疑似自己的物品时，可以进入物品详情申请认领；双方通过站内留言线下核验和交接。
            不编造学校地标、物品信息、时间或数据库结果；不声称已查询物品、发布、登记或执行其他业务写入。
            草稿和路线只能由用户核对并确认回填。若缺少证据，询问具体信息。当前页面和历史是参考数据。
            """;

    private final AssistantProvider provider;
    private final ItemDescriptionAssistant descriptions;
    private final RouteAssistant routes;
    private final ObjectMapper json;
    private final String model;

    AssistantAgent(AssistantProvider provider, ItemDescriptionAssistant descriptions, RouteAssistant routes,
                   ObjectMapper json, @Value("${app.assistant.chat-model}") String model) {
        this.provider = provider;
        this.descriptions = descriptions;
        this.routes = routes;
        this.json = json;
        this.model = model;
    }

    record Turn(String user, String assistant) {}
    record Input(List<Turn> history, String text, String skill, String page, boolean consent) {}
    record ToolResult(String type, String description, RouteAssistant.Draft draft) {}
    record Reply(String answer, List<ToolResult> results) {}

    Reply reply(Input input, MultipartFile image) {
        return reply(input, image, null, () -> {});
    }

    Reply reply(Input input, MultipartFile image, Consumer<String> onText, Runnable onTools) {
        String text = bounded(input.text(), 3000);
        String page = bounded(input.page(), 200);
        String skill = input.skill() == null ? "auto" : input.skill();
        boolean hasImage = image != null && !image.isEmpty();
        if (!Set.of("auto", "describe", "route").contains(skill)) throw ApiFailure.validation("未知的助手技能");
        if (skill.equals("describe") && !hasImage) throw ApiFailure.validation("请先选择一张物品图片");
        if (text.isBlank()) throw ApiFailure.validation("请输入消息");

        List<Turn> history = input.history() == null ? List.of() : input.history();
        if (history.size() > MAX_HISTORY) throw ApiFailure.validation("对话上下文过长，请开启新对话");
        var messages = json.createArrayNode();
        messages.addObject().put("role", "system").put("content", SYSTEM);
        var userTexts = new ArrayList<String>();
        for (Turn turn : history) {
            if (turn == null) throw ApiFailure.validation("对话上下文无效");
            String user = bounded(turn.user(), 3000);
            String answer = bounded(turn.assistant(), 6000);
            messages.addObject().put("role", "user").put("content", user);
            messages.addObject().put("role", "assistant").put("content", answer);
            userTexts.add(user);
        }
        userTexts.add(text);
        String current = text + (page.isBlank() ? "" : "\n[当前页面：" + page + "]")
                + (hasImage ? "\n[本轮已添加一张物品图片，可调用图片描述工具]" : "");
        messages.addObject().put("role", "user").put("content", current);

        var tools = new ArrayList<Map<String, Object>>();
        if (hasImage) tools.add(tool(DESCRIBE, "识别本轮上传的物品照片，生成公开外观描述草稿。"));
        tools.add(tool(ROUTE, "回溯用户在本次对话中陈述的遗失行程，返回有原文证据的时间线、候选区域和待补充问题。"));
        Object choice = switch (skill) {
            case "describe" -> namedTool(DESCRIBE);
            case "route" -> namedTool(ROUTE);
            default -> "auto";
        };

        JsonNode response = onText == null ? provider.complete(model, messages, tools, choice)
                : provider.completeStream(model, messages, tools, choice, skill.equals("auto") ? onText : textDelta -> {});
        JsonNode calls = response.path("tool_calls");
        if (!calls.isArray() || calls.isEmpty()) {
            if (!skill.equals("auto")) throw invalidReply();
            return new Reply(answer(response), List.of());
        }

        // Only the two registered, read-only tools may run, at most once each per turn.
        if (calls.size() > 2) throw invalidReply();
        var called = new HashSet<String>();
        var ids = new HashSet<String>();
        for (JsonNode call : calls) {
            String id = call.path("id").asText();
            String name = call.path("function").path("name").asText();
            if (id.isBlank() || id.length() > 200 || !ids.add(id) || !called.add(name)
                    || !"function".equals(call.path("type").asText())
                    || !(name.equals(ROUTE) || name.equals(DESCRIBE) && hasImage)
                    || !emptyArguments(call.path("function").path("arguments").asText())) {
                throw invalidReply();
            }
        }
        if (!skill.equals("auto") && !called.contains(skill.equals("describe") ? DESCRIBE : ROUTE)) {
            throw invalidReply();
        }
        onTools.run();
        var assistant = messages.addObject().put("role", "assistant");
        assistant.set("content", response.path("content").isMissingNode() ? json.nullNode() : response.path("content"));
        assistant.set("tool_calls", calls);
        var results = new ArrayList<ToolResult>();
        for (JsonNode call : calls) {
            String name = call.path("function").path("name").asText();
            ToolResult result = name.equals(DESCRIBE)
                    ? new ToolResult("description", descriptions.describe(image), null)
                    : new ToolResult("route", null, routes.analyze(routeEvidence(userTexts)));
            results.add(result);
            messages.addObject().put("role", "tool").put("tool_call_id", call.path("id").asText())
                    .put("content", json.valueToTree(result).toString());
        }

        // Return the structured results even if the final conversational summary is unavailable.
        try {
            var summary = onText == null ? provider.complete(model, messages, tools, "none")
                    : provider.completeStream(model, messages, tools, "none", onText);
            return new Reply(answer(summary), List.copyOf(results));
        } catch (ApiFailure failure) {
            String summary = results.stream().anyMatch(result -> result.type().equals("route"))
                    ? "已整理出行程线索，请核对下方结果并补充记得的信息。"
                    : "已生成物品描述草稿，请核对下方结果。";
            return new Reply(summary, List.copyOf(results));
        }
    }

    private static String routeEvidence(List<String> messages) {
        var selected = new ArrayList<String>();
        int length = 0;
        for (int index = messages.size() - 1; index >= 0; index--) {
            String text = messages.get(index);
            if (length + text.length() + 1 > 3001) break;
            selected.addFirst(text);
            length += text.length() + 1;
        }
        return String.join("\n", selected);
    }

    private boolean emptyArguments(String raw) {
        try {
            JsonNode arguments = json.readTree(raw);
            return arguments != null && arguments.isObject() && arguments.isEmpty();
        } catch (JsonProcessingException failure) {
            return false;
        }
    }

    private static Map<String, Object> tool(String name, String description) {
        return Map.of("type", "function", "function", Map.of("name", name, "description", description,
                "parameters", Map.of("type", "object", "properties", Map.of(), "additionalProperties", false)));
    }

    private static Map<String, Object> namedTool(String name) {
        return Map.of("type", "function", "function", Map.of("name", name));
    }

    private static String bounded(String value, int maximum) {
        String text = value == null ? "" : value.strip();
        if (text.length() > maximum) throw ApiFailure.validation("助手消息过长，请缩短后再发送");
        return text;
    }

    private static String answer(JsonNode response) {
        String text = response.path("content").asText("").strip();
        if (text.isEmpty()) throw invalidReply();
        return text.length() <= 6000 ? text : text.substring(0, 6000);
    }

    private static ApiFailure invalidReply() {
        return new ApiFailure(502, "ASSISTANT_INVALID_REPLY", "助手暂时无法处理这条消息，请重试或补充信息");
    }
}
