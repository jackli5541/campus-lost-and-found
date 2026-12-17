package edu.campus.lostfound.items;

import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Public, read-only projection for the conversational assistant. */
@Service
public class AssistantItemLookup {
    private final ItemQueryService query;

    AssistantItemLookup(ItemQueryService query) {
        this.query = query;
    }

    public Object catalog() {
        return Map.of("categories", query.categories(), "areas", query.areas());
    }

    public Object search(String keyword, Integer areaId) {
        return query.feed(keyword, areaId, null, 12);
    }

    public Object detail(UUID id) {
        return query.publicDetail(id);
    }
}
