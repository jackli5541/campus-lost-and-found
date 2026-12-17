package edu.campus.lostfound.items;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

final class ItemModels {
    private ItemModels() {}

    record Category(int id, String label) {}
    record Area(int id, String label, double latitude, double longitude) {}
    record Publisher(UUID id, String nickname, String avatarUrl) {}
    record ItemInput(String name, String description, String pickupPlace, String contactLabel,
                     UUID coverMediaId, Integer categoryId, Integer areaId, List<String> publicTags,
                     Instant foundStartAt, Instant foundEndAt, Double latitude, Double longitude) {}
    record Card(UUID id, String name, String description, String publicDescription, String coverUrl,
                Instant publishedAt, Publisher publisher, String status, boolean isClaimed, Area area, Double latitude, Double longitude, Integer categoryId) {}
    record Detail(@JsonUnwrapped Card card, String version, String pickupPlace, String contactLabel,
                  Category category, List<String> publicTags, Instant foundStartAt, Instant foundEndAt) {}
    record ManagedCard(@JsonUnwrapped Card card, String version, List<String> actions) {}
    record Editor(@JsonUnwrapped Detail detail, UUID coverMediaId, List<String> actions) {}
    record Receipt(UUID id, String version, String status, String detailHref) {}
    record Action(String type, String expectedVersion, String reason) {}
    record Page<T>(List<T> items, String nextCursor) {}
    record Position(Instant publishedAt, UUID id) {}
    record ItemRow(UUID id, Publisher publisher, ItemInput fields, Category category, Area area, String status,
                   long version, Instant publishedAt, boolean removed) {}
    record ItemLock(UUID publisher, String status, long version, boolean removed) {}
}
