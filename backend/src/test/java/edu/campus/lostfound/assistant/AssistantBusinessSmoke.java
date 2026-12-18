package edu.campus.lostfound.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import edu.campus.lostfound.items.AssistantItemLookupFixture;
import edu.campus.lostfound.matching.AssistantReportLookupFixture;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Executable smoke test that uses a deterministic fake model and never writes business records. */
public class AssistantBusinessSmoke {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID ACTOR = UUID.randomUUID();

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static JsonNode call(String id, String name, Map<String, Object> args) {
        return JSON.valueToTree(Map.of("tool_calls", List.of(Map.of("id", id, "type", "function",
                "function", Map.of("name", name, "arguments", JSON.valueToTree(args).toString())))));
    }

    private static class Model extends AssistantProvider {
        final ArrayDeque<JsonNode> replies = new ArrayDeque<>();
        boolean sawSearch;
        int photoCalls;
        @Override String chat(String model, String system, Object content, boolean structure) {
            photoCalls++;
            return "深蓝色封皮，长方形笔记本。";
        }
        Model() { super(JSON, "", ""); }
        @Override JsonNode complete(String model, ArrayNode messages, List<Map<String, Object>> tools, Object choice) {
            JsonNode last = messages.get(messages.size() - 1);
            if ("tool".equals(last.path("role").asText()) && last.path("content").asText().contains("蓝色笔记本")) {
                sawSearch = true;
                check(!last.path("content").asText().contains("/media/test"), "Private media URL reached model");
            }
            return replies.remove();
        }
        @Override JsonNode completeStream(String model, ArrayNode messages, List<Map<String, Object>> tools,
                Object choice, Consumer<String> onText) {
            JsonNode result = complete(model, messages, tools, choice);
            if (result.has("content")) {
                String content = result.path("content").asText();
                for (int i = 0; i < content.length(); i++) onText.accept(content.substring(i, i + 1));
            }
            return result;
        }
    }

    public static void main(String[] args) throws Exception {
        var model = new Model();
        var items = new AssistantItemLookupFixture();
        var reports = new AssistantReportLookupFixture();
        var agent = new AssistantAgent(model, null, null, JSON, items, reports, "fake");
        var deltas = new StringBuilder();
        var info = agent.reply(new AssistantAgent.Input(List.of(), "给我接口详情可以吗", "auto", null, true),
                null, ACTOR, deltas::append, names -> { throw new AssertionError("Internal request called tools"); });
        check(info.answer().contains("查找拾获物") && info.answer().equals(deltas.toString()), "Internal request must return user capabilities");
        model.replies.add(JSON.valueToTree(Map.of("content", "以下是内部接口清单：search_items，参数 areaId。")));
        deltas.setLength(0);
        info = agent.reply(new AssistantAgent.Input(List.of(), "再详细一点", "auto", null, true),
                null, ACTOR, deltas::append, names -> {});
        check(info.answer().contains("查找拾获物") && !deltas.toString().contains("search_items")
                && !deltas.toString().contains("areaId"), "Internal tool details escaped through streaming");
        model.replies.add(JSON.valueToTree(Map.of("content", "可调用 prepare_claim")));
        info = agent.reply(new AssistantAgent.Input(List.of(), "继续", "auto", null, true), null, ACTOR);
        check(!info.answer().contains("prepare_claim"), "Internal tool details escaped through regular chat");
        String guidance = "在招领页搜索笔记本，也可以按照最近拾获的地点筛选。找到疑似物品后进入详情申请认领。";
        model.replies.add(JSON.valueToTree(Map.of("content", guidance)));
        deltas.setLength(0);
        info = agent.reply(new AssistantAgent.Input(List.of(), "怎么操作", "auto", null, true),
                null, ACTOR, deltas::append, names -> {});
        check(guidance.equals(info.answer()) && guidance.equals(deltas.toString()), "Normal guidance was changed by stream protection");
        model.replies.add(call("catalog", "get_catalog", Map.of()));
        model.replies.add(call("search", "search_items", Map.of("keyword", "笔记本", "areaId", 2)));
        model.replies.add(call("draft", "prepare_lost_report", Map.of("categoryId", 4, "areaId", 2, "publicTags", List.of("蓝色"))));
        model.replies.add(JSON.valueToTree(Map.of("content", "找到候选，请确认登记草稿。")));
        var progress = new java.util.ArrayList<String>();
        var result = agent.reply(new AssistantAgent.Input(List.of(), "帮我查找并登记蓝色笔记本", "auto", null, true),
                null, ACTOR, text -> {}, progress::addAll);
        check(progress.equals(List.of("get_catalog", "search_items", "prepare_lost_report")), "Unexpected tool chain");
        check("笔记本".equals(items.keyword) && model.sawSearch, "Real tool result not used");
        check(result.results().size() == 2 && result.results().getFirst().type().equals("search")
                && result.results().getLast().type().equals("report"), "Search and draft cards missing");
        check(result.results().getFirst().data().path("items").get(0).path("coverUrl").asText().equals("/media/test"), "UI image lost");
        check(result.results().getLast().data().path("categoryId").asInt() == 4, "Draft has wrong category");

        model.replies.add(call("reports", "get_my_reports", Map.of()));
        model.replies.add(JSON.valueToTree(Map.of("content", "暂无登记")));
        agent.reply(new AssistantAgent.Input(List.of(), "查看我的登记", "auto", null, true), null, ACTOR);
        check(ACTOR.equals(reports.queriedActor), "Read was not scoped to authenticated actor");

        model.replies.add(call("claim", "prepare_claim", Map.of("id", AssistantItemLookupFixture.ITEM.toString())));
        model.replies.add(JSON.valueToTree(Map.of("content", "请确认认领")));
        result = agent.reply(new AssistantAgent.Input(List.of(), "我想认领", "auto", null, true), null, ACTOR);
        check(result.results().getFirst().type().equals("claim"), "Claim confirmation missing");
        var image = AssistantMultimodalSmoke.image();
        var vision = new ItemDescriptionAssistant(model, "vision", "fake");
        var publishing = new AssistantAgent(model, vision, null, JSON, items, reports, "fake");
        model.replies.add(call("catalog2", "get_catalog", Map.of()));
        model.replies.add(call("photo", "describe_item", Map.of()));
        model.replies.add(call("publish", "prepare_found_item", Map.of(
                "name", "蓝色笔记本", "categoryId", 4, "areaId", 2, "pickupPlace", "图书馆服务台",
                "publicTags", List.of("蓝色", "长方形"))));
        model.replies.add(JSON.valueToTree(Map.of("content", "请核对发布草稿")));
        result = publishing.reply(new AssistantAgent.Input(List.of(), "帮我根据照片发布，图书馆捡到，放在服务台", "auto", null, true), image, ACTOR);
        check(model.photoCalls == 1 && result.results().size() == 1, "Photo analysis must be merged into the publish card");
        var draft = result.results().getFirst().data();
        check(draft.path("description").asText().contains("深蓝色") && draft.path("categoryId").asInt() == 4, "Photo draft fields missing");
        check(draft.path("contactLabel").asText().equals("请站内联系发布者"), "Default contact missing");

        model.replies.add(call("publish2", "prepare_found_item", Map.of("name", "蓝色笔记本", "description", "用户已填写的书籍描述",
                "categoryId", 999, "usePreviousPhoto", true)));
        model.replies.add(JSON.valueToTree(Map.of("content", "请确认")));
        result = publishing.reply(new AssistantAgent.Input(List.of(), "已有描述，直接使用", "auto", null, true), image, ACTOR);
        check(model.photoCalls == 1 && result.results().getFirst().data().path("description").asText().equals("用户已填写的书籍描述"),
                "Unrequested photo analysis or overwritten description");
        check(!result.results().getFirst().data().has("categoryId"), "Invalid catalog ID must not be filled");
        System.out.println("PASS: chained tool calls, model result privacy, editable registration draft, actor-scoped reports, claim confirmation");
    }
}
