package edu.campus.lostfound.items;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public class AssistantItemLookupFixture extends AssistantItemLookup {
    public static final UUID ITEM = UUID.fromString("12345678-1234-1234-1234-123456789abc");
    public String keyword;
    public AssistantItemLookupFixture() { super(null); }

    @Override public Object catalog() {
        return Map.of("categories", List.of(Map.of("id", 4, "label", "书籍")), "areas", List.of(Map.of("id", 2, "label", "图书馆")));
    }
    @Override public Object search(String keyword, Integer areaId) {
        this.keyword = keyword;
        return Map.of("items", List.of(Map.of("id", ITEM, "name", "蓝色笔记本", "description", "蓝色", "coverUrl", "/media/test", "status", "OPEN")));
    }
    @Override public Object detail(UUID id) {
        if (!ITEM.equals(id)) throw new AssertionError("Unexpected item ID");
        return Map.of("id", id, "name", "蓝色笔记本", "version", "1", "status", "OPEN");
    }
}
