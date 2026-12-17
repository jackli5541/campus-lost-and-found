package edu.campus.lostfound.items;

import com.fasterxml.jackson.core.JsonProcessingException;
import edu.campus.lostfound.media.MediaService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static edu.campus.lostfound.items.ItemModels.*;

@Repository
class ItemRepository {
    private static final String ITEM_VIEW = """
            SELECT i.*, u.nickname, u.avatar_media_id, c.label AS category_label, a.label AS area_label, a.latitude, a.longitude
            FROM found_item i JOIN app_user u ON u.id = i.publisher_id
            LEFT JOIN campus_category c ON c.id = i.category_id
            LEFT JOIN campus_area a ON a.id = i.area_id
            """;
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    ItemRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    List<ItemRow> list(UUID owner, String pattern, Integer area, Position cursor, int limit) {
        return jdbc.sql(ITEM_VIEW + """
                WHERE i.removed_at IS NULL
                  AND (CAST(:owner AS uuid) IS NULL OR i.publisher_id = :owner)
                  AND (CAST(:area AS smallint) IS NULL OR i.area_id = :area)
                  AND (CAST(:pattern AS text) IS NULL OR i.name ILIKE :pattern
                       OR (i.description || ' ' || i.pickup_place || ' ' || u.nickname || ' ' || i.contact_label) ILIKE :pattern)
                  AND (CAST(:time AS timestamptz) IS NULL OR (i.published_at, i.id) < (:time, :id))
                ORDER BY i.published_at DESC, i.id DESC
                LIMIT :limit
                """).param("owner", owner).param("pattern", pattern).param("area", area)
                .param("time", cursor == null ? null : utc(cursor.publishedAt()))
                .param("id", cursor == null ? null : cursor.id()).param("limit", limit)
                .query((rs, row) -> readItem(rs)).list();
    }

    Optional<ItemRow> find(UUID id) {
        return jdbc.sql(ITEM_VIEW + " WHERE i.id = :id").param("id", id).query((rs, row) -> readItem(rs)).optional();
    }

    Optional<ItemLock> ownerState(UUID id, boolean lock) {
        String sql = """
                SELECT publisher_id, status, version, removed_at IS NOT NULL AS removed
                FROM found_item WHERE id = :id
                """;
        return jdbc.sql(lock ? sql + " FOR UPDATE" : sql).param("id", id).query((rs, row) -> new ItemLock(
                rs.getObject("publisher_id", UUID.class), rs.getString("status"), rs.getLong("version"),
                rs.getBoolean("removed"))).optional();
    }

    UUID create(UUID owner, ItemInput input) {
        return fields("""
                INSERT INTO found_item(publisher_id, category_id, area_id, name, description, pickup_place, contact_label,
                                       cover_media_id, public_tags, found_start_at, found_end_at, map_latitude, map_longitude)
                VALUES (:owner, :category, :area, :name, :description, :pickup, :contact, :cover,
                        ARRAY(SELECT jsonb_array_elements_text(CAST(:tags AS jsonb))), :start, :end, :latitude, :longitude)
                RETURNING id
                """, input).param("owner", owner).query(UUID.class).single();
    }

    void update(UUID id, ItemInput input) {
        fields("""
                UPDATE found_item SET category_id = :category, area_id = :area, name = :name,
                    description = :description, pickup_place = :pickup, contact_label = :contact, cover_media_id = :cover,
                    public_tags = ARRAY(SELECT jsonb_array_elements_text(CAST(:tags AS jsonb))),
                    found_start_at = :start, found_end_at = :end, map_latitude = :latitude, map_longitude = :longitude, version = version + 1, updated_at = clock_timestamp()
                WHERE id = :id
                """, input).param("id", id).update();
    }

    void updateState(UUID id, String status, boolean remove) {
        jdbc.sql("""
                UPDATE found_item SET status = :status, version = version + 1, updated_at = clock_timestamp(),
                    removed_at = CASE WHEN :remove THEN clock_timestamp() ELSE removed_at END
                WHERE id = :id
                """).param("id", id).param("status", status).param("remove", remove).update();
    }

    List<Category> categories() {
        return jdbc.sql("SELECT id, label FROM campus_category WHERE active ORDER BY id").query(Category.class).list();
    }

    List<Area> areas() {
        return jdbc.sql("SELECT id, label, latitude, longitude FROM campus_area WHERE active ORDER BY id")
                .query(Area.class).list();
    }

    boolean activeCategory(int id) {
        return jdbc.sql("SELECT id FROM campus_category WHERE id = :id AND active FOR SHARE")
                .param("id", id).query(Integer.class).optional().isPresent();
    }

    boolean activeArea(int id) {
        return jdbc.sql("SELECT id FROM campus_area WHERE id = :id AND active FOR SHARE")
                .param("id", id).query(Integer.class).optional().isPresent();
    }

    private JdbcClient.StatementSpec fields(String sql, ItemInput input) {
        return jdbc.sql(sql).param("category", input.categoryId()).param("area", input.areaId())
                .param("name", input.name()).param("description", input.description()).param("pickup", input.pickupPlace())
                .param("contact", input.contactLabel()).param("cover", input.coverMediaId())
                .param("tags", tagsJson(input.publicTags())).param("start", utc(input.foundStartAt()))
                .param("end", utc(input.foundEndAt())).param("latitude", input.latitude()).param("longitude", input.longitude());
    }

    private String tagsJson(List<String> tags) {
        try {
            return json.writeValueAsString(tags);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot serialize item tags", exception);
        }
    }

    private static ItemRow readItem(ResultSet rs) throws SQLException {
        Integer categoryId = rs.getObject("category_id", Integer.class);
        Integer areaId = rs.getObject("area_id", Integer.class);
        var category = categoryId == null ? null : new Category(categoryId, rs.getString("category_label"));
        var area = areaId == null ? null : new Area(areaId, rs.getString("area_label"),
                rs.getDouble("latitude"), rs.getDouble("longitude"));
        UUID avatar = rs.getObject("avatar_media_id", UUID.class);
        var publisher = new Publisher(rs.getObject("publisher_id", UUID.class), rs.getString("nickname"),
                avatar == null ? null : MediaService.contentUrl(avatar));
        var array = rs.getArray("public_tags");
        List<String> tags;
        try {
            tags = Arrays.asList((String[]) array.getArray());
        } finally {
            array.free();
        }
        var fields = new ItemInput(rs.getString("name"), rs.getString("description"), rs.getString("pickup_place"),
                rs.getString("contact_label"), rs.getObject("cover_media_id", UUID.class), categoryId, areaId, tags,
                instant(rs, "found_start_at"), instant(rs, "found_end_at"), rs.getObject("map_latitude", Double.class), rs.getObject("map_longitude", Double.class));
        return new ItemRow(rs.getObject("id", UUID.class), publisher, fields, category, area, rs.getString("status"),
                rs.getLong("version"), instant(rs, "published_at"), rs.getObject("removed_at") != null);
    }

    private static OffsetDateTime utc(Instant date) {
        return date == null ? null : date.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String field) throws SQLException {
        OffsetDateTime value = rs.getObject(field, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
