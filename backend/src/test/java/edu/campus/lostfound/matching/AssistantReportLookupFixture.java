package edu.campus.lostfound.matching;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public class AssistantReportLookupFixture extends AssistantReportLookup {
    public UUID queriedActor;
    public AssistantReportLookupFixture() { super(null, null, null); }
    @Override public Object reports(UUID actor) {
        queriedActor = actor;
        return Map.of("items", List.of());
    }
    @Override public Object candidates(UUID actor, UUID report) {
        queriedActor = actor;
        return Map.of("items", List.of());
    }
}
