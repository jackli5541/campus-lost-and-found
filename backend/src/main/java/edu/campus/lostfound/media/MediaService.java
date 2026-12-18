package edu.campus.lostfound.media;

import edu.campus.lostfound.common.ApiFailure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.LinkOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;

@Service
public class MediaService {
    private static final Logger LOGGER = LoggerFactory.getLogger(MediaService.class);
    private static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
    private static final long MAX_PIXELS = 24_000_000;
    private static final int COVER_EDGE = 1600;
    private static final int THUMBNAIL_EDGE = 480;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final Path directory;
    private final boolean cleanupEnabled;

    public record Upload(UUID assetId, Instant expiresAt, String previewUrl) {}
    private record Expired(UUID id, String key) {}

    MediaService(JdbcClient jdbc, TransactionTemplate transactions, @Value("${app.media-directory}") String directory,
                 @Value("${app.media-cleanup-enabled}") boolean cleanupEnabled) throws IOException {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.directory = Files.createDirectories(Path.of(directory).toAbsolutePath().normalize()).toRealPath();
        this.cleanupEnabled = cleanupEnabled;
    }

    public static String contentUrl(UUID id) {
        return "/api/v1/media/" + id + "/content";
    }

    @Transactional(propagation = Propagation.NEVER)
    public Upload upload(UUID owner, String purpose, MultipartFile file) {
        if (!"ITEM".equals(purpose) && !"MESSAGE".equals(purpose) && !"AVATAR".equals(purpose)
                && !"LOST_REPORT".equals(purpose)) {
            throw new ApiFailure(422, "MEDIA_PURPOSE_INVALID", "上传渠道不支持此图片用途");
        }
        var id = UUID.randomUUID();
        var key = id.toString();
        Path path = pathFor(key);
        byte[] image = sanitizedJpeg(file);
        byte[] preview;
        try {
            preview = thumbnail(image);
        } catch (IOException exception) {
            throw storageUnavailable();
        }
        // Commit the recovery record before creating a file. An interrupted write can then be collected.
        jdbc.sql("""
                INSERT INTO media_asset(id, owner_id, purpose, object_key, mime_type, byte_size, stage, expires_at)
                VALUES (:id, :owner, :purpose, :key, 'image/jpeg', :size, 'UPLOADING', clock_timestamp() + interval '1 hour')
                """).param("id", id).param("owner", owner).param("purpose", purpose)
                .param("key", key).param("size", image.length).update();
        return transactions.execute(status -> {
            // Hold the row lock until the file write and state transition have both completed.
            var expiration = jdbc.sql("""
                    UPDATE media_asset SET stage = 'STAGED', expires_at = clock_timestamp() + interval '1 hour'
                    WHERE id = :id AND stage = 'UPLOADING' AND expires_at > clock_timestamp()
                    RETURNING expires_at
                    """).param("id", id).query(OffsetDateTime.class).optional().orElseThrow(MediaService::storageUnavailable);
            try {
                Files.write(path, image, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                Files.write(thumbnailPath(key), preview, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            } catch (IOException exception) {
                LOGGER.warn("Media write failed assetId={} type={}", id, exception.getClass().getSimpleName());
                throw storageUnavailable();
            }
            return new Upload(id, expiration.toInstant(), contentUrl(id));
        });
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void bindItemCover(UUID owner, UUID id) {
        bindImage(owner, id, "ITEM");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void bindMessageImage(UUID owner, UUID id) {
        bindImage(owner, id, "MESSAGE");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void bindAvatar(UUID owner, UUID id) {
        bindImage(owner, id, "AVATAR");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void bindLostReportPhoto(UUID owner, UUID id) {
        bindImage(owner, id, "LOST_REPORT");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void expireLostReportPhoto(UUID owner, UUID id) {
        jdbc.sql("""
                UPDATE media_asset SET stage = 'EXPIRED', expires_at = clock_timestamp()
                WHERE id = :id AND owner_id = :owner AND purpose = 'LOST_REPORT' AND stage = 'BOUND'
                """).param("id", id).param("owner", owner).update();
    }

    private void bindImage(UUID owner, UUID id, String purpose) {
        String key = jdbc.sql("""
                UPDATE media_asset SET stage = 'BOUND', expires_at = NULL
                WHERE id = :id AND owner_id = :owner AND purpose = :purpose AND stage = 'STAGED'
                  AND expires_at > clock_timestamp()
                RETURNING object_key
                """).param("id", id).param("owner", owner).param("purpose", purpose).query(String.class).optional()
                .orElseThrow(MediaService::unavailable);
        if (!Files.isRegularFile(pathFor(key), LinkOption.NOFOLLOW_LINKS)) {
            throw unavailable();
        }
    }

    record ReadableMedia(String key, boolean publicCacheable) {}

    ReadableMedia authorizeContent(UUID id, UUID actor) {
        var readable = jdbc.sql("""
                SELECT a.object_key, a.stage = 'BOUND' AND a.purpose IN ('ITEM', 'AVATAR') AS public_cacheable FROM media_asset a
                WHERE a.id = :id AND (
                    (a.purpose IN ('ITEM', 'MESSAGE', 'AVATAR', 'LOST_REPORT') AND a.stage = 'STAGED'
                        AND a.expires_at > clock_timestamp() AND a.owner_id = CAST(:actor AS uuid))
                    OR (a.stage = 'BOUND' AND (
                        (a.purpose = 'ITEM' AND EXISTS (
                            SELECT 1 FROM found_item i WHERE i.cover_media_id = a.id AND i.removed_at IS NULL))
                        OR (a.purpose = 'MESSAGE' AND EXISTS (
                            SELECT 1 FROM message m JOIN conversation c ON c.id = m.conversation_id
                            WHERE m.image_media_id = a.id AND CAST(:actor AS uuid) IN (c.user_low_id, c.user_high_id)))
                        OR (a.purpose = 'AVATAR' AND EXISTS (
                            SELECT 1 FROM app_user u WHERE u.id = a.owner_id AND u.avatar_media_id = a.id))
                        OR (a.purpose = 'LOST_REPORT' AND EXISTS (
                            SELECT 1 FROM lost_report r WHERE r.owner_id = a.owner_id AND r.photo_media_id = a.id
                              AND (r.owner_id = CAST(:actor AS uuid) OR (r.status = 'OPEN' AND EXISTS (
                                  SELECT 1 FROM lost_notice n WHERE n.report_id = r.id AND n.active))))))))
                """).param("id", id).param("actor", actor).query((rs, row) ->
                new ReadableMedia(rs.getString("object_key"), rs.getBoolean("public_cacheable"))).optional()
                .orElseThrow(MediaService::notFound);
        if (!Files.isRegularFile(pathFor(readable.key()), LinkOption.NOFOLLOW_LINKS)) throw notFound();
        return readable;
    }

    byte[] content(UUID id, ReadableMedia readable, boolean thumbnailRequested) {
        String key = readable.key();
        Path variant = thumbnailRequested ? thumbnailPath(key) : pathFor(key);
        if (thumbnailRequested && Files.isRegularFile(variant, LinkOption.NOFOLLOW_LINKS)) {
            try (var file = Files.newInputStream(variant, LinkOption.NOFOLLOW_LINKS)) {
                return file.readAllBytes();
            } catch (IOException ignored) {
                // An older asset or a concurrent cleanup can leave only the original.
            }
        }
        try (var file = Files.newInputStream(pathFor(key), LinkOption.NOFOLLOW_LINKS)) {
            byte[] original = file.readAllBytes();
            if (!thumbnailRequested) return original;
            byte[] preview = thumbnail(original);
            // Reuse a lazily generated variant for immutable bound item and avatar assets.
            // Staged and private media can expire concurrently and are never backfilled here.
            if (readable.publicCacheable()) storeLegacyThumbnail(variant, preview);
            return preview;
        } catch (IOException exception) {
            LOGGER.warn("Media read failed assetId={} type={}", id, exception.getClass().getSimpleName());
            throw notFound();
        }
    }

    private void storeLegacyThumbnail(Path variant, byte[] preview) {
        try {
            Path temporary = Files.createTempFile(directory, "thumbnail-", ".tmp");
            try {
                Files.write(temporary, preview);
                Files.move(temporary, variant, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException failure) {
            LOGGER.debug("Thumbnail backfill unavailable type={}", failure.getClass().getSimpleName());
        }
    }

    @Scheduled(fixedDelayString = "${app.media-cleanup-delay-ms}")
    void cleanExpiredUploads() {
        if (!cleanupEnabled) {
            return;
        }
        jdbc.sql("""
                WITH due AS (
                    SELECT id FROM media_asset WHERE stage IN ('UPLOADING', 'STAGED') AND expires_at <= clock_timestamp()
                    ORDER BY expires_at, id LIMIT 100 FOR UPDATE SKIP LOCKED
                )
                UPDATE media_asset a SET stage = 'EXPIRED' FROM due WHERE a.id = due.id
                """).update();
        var expired = jdbc.sql("""
                SELECT id, object_key FROM media_asset WHERE stage = 'EXPIRED' AND expires_at <= clock_timestamp()
                ORDER BY expires_at, id LIMIT 100
                """).query((rs, row) -> new Expired(rs.getObject("id", UUID.class), rs.getString("object_key"))).list();
        for (var asset : expired) {
            try {
                Files.deleteIfExists(pathFor(asset.key()));
                Files.deleteIfExists(thumbnailPath(asset.key()));
                jdbc.sql("DELETE FROM media_asset WHERE id = :id AND stage = 'EXPIRED'")
                        .param("id", asset.id()).update();
            } catch (IOException | IllegalArgumentException exception) {
                LOGGER.warn("Media cleanup deferred assetId={} type={}", asset.id(), exception.getClass().getSimpleName());
                jdbc.sql("""
                        UPDATE media_asset SET expires_at = clock_timestamp() + interval '15 minutes'
                        WHERE id = :id AND stage = 'EXPIRED'
                        """).param("id", asset.id()).update();
            }
        }
    }

    public static byte[] sanitizedJpeg(MultipartFile file) {
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new ApiFailure(413, "MEDIA_TOO_LARGE", "图片大小不能超过 5 MB");
        }
        try (var stream = file.getInputStream(); var input = ImageIO.createImageInputStream(stream)) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new ApiFailure(415, "MEDIA_TYPE_INVALID", "请选择 JPEG、PNG 或 WebP 图片");
            }
            var reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!format.equals("jpeg") && !format.equals("png") && !format.equals("webp")) {
                    throw new ApiFailure(415, "MEDIA_TYPE_INVALID", "请选择 JPEG、PNG 或 WebP 图片");
                }
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || (long) width * height > MAX_PIXELS) {
                    throw ApiFailure.validation("图片尺寸过大，请选择较小的图片");
                }
                double scale = Math.min(1, (double) COVER_EDGE / Math.max(width, height));
                var clean = new BufferedImage(Math.max(1, (int) (width * scale)),
                        Math.max(1, (int) (height * scale)), BufferedImage.TYPE_INT_RGB);
                var graphics = clean.createGraphics();
                try {
                    graphics.setColor(Color.WHITE);
                    graphics.fillRect(0, 0, clean.getWidth(), clean.getHeight());
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    var parameters = reader.getDefaultReadParam();
                    // Decode only as many source pixels as the stored image needs.
                    int sampling = Math.max(1, Math.max(width, height) / COVER_EDGE);
                    parameters.setSourceSubsampling(sampling, sampling, 0, 0);
                    graphics.drawImage(reader.read(0, parameters), 0, 0, clean.getWidth(), clean.getHeight(), null);
                } finally {
                    graphics.dispose();
                }
                var output = new ByteArrayOutputStream();
                if (!ImageIO.write(clean, "JPEG", output)) {
                    throw new IllegalStateException("JPEG writer unavailable");
                }
                return output.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException exception) {
            throw ApiFailure.validation("图片无法解码，请重新选图");
        }
    }

    static byte[] thumbnail(byte[] jpeg) throws IOException {
        var original = ImageIO.read(new ByteArrayInputStream(jpeg));
        if (original == null) throw new IOException("Invalid JPEG");
        double scale = Math.min(1, (double) THUMBNAIL_EDGE / Math.max(original.getWidth(), original.getHeight()));
        if (scale == 1) return jpeg;
        var resized = new BufferedImage(Math.max(1, (int) (original.getWidth() * scale)),
                Math.max(1, (int) (original.getHeight() * scale)), BufferedImage.TYPE_INT_RGB);
        var graphics = resized.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(original, 0, 0, resized.getWidth(), resized.getHeight(), null);
        } finally { graphics.dispose(); }
        var output = new ByteArrayOutputStream();
        if (!ImageIO.write(resized, "JPEG", output)) throw new IOException("JPEG writer unavailable");
        return output.toByteArray();
    }

    private Path thumbnailPath(String key) {
        return directory.resolve(UUID.fromString(key) + ".thumb.jpg");
    }

    private Path pathFor(String key) {
        return directory.resolve(UUID.fromString(key).toString());
    }

    private static ApiFailure unavailable() {
        return new ApiFailure(422, "MEDIA_UNAVAILABLE", "图片已失效或不可使用，请重新选图");
    }

    private static ApiFailure storageUnavailable() {
        return new ApiFailure(503, "MEDIA_UNAVAILABLE", "图片服务暂时不可用，请重试");
    }

    private static ApiFailure notFound() {
        return new ApiFailure(404, "NOT_FOUND", "图片不存在或暂不可用");
    }
}
