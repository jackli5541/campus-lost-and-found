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
            if (result.has("content")) onText.accept(result.path("content").asText());
            return result;
        }
    }

    public static void main(String[] args) {
        var model = new Model();
        var items = new AssistantItemLookupFixture();
        var reports = new AssistantReportLookupFixture();
        var agent = new AssistantAgent(model, null, null, JSON, items, reports, "fake");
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
        System.out.println("PASS: chained tool calls, model result privacy, editable registration draft, actor-scoped reports, claim confirmation");
    }
}
