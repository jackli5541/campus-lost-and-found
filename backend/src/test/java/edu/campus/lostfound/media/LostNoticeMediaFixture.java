package edu.campus.lostfound.media;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.util.UUID;

/** Media fixture for the disposable lost-notice integration database. */
public class LostNoticeMediaFixture implements AutoCloseable {
    private final UUID id = UUID.randomUUID();
    private final Path directory;
    private final MediaService media;

    public LostNoticeMediaFixture(JdbcClient jdbc, TransactionTemplate tx, UUID owner, UUID report) throws IOException {
        directory = Files.createTempDirectory("lost-notice-photo-");
        Path file = directory.resolve(id.toString());
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "jpeg", file.toFile());
        media = new MediaService(jdbc, tx, directory.toString(), false);
        jdbc.sql("""
                INSERT INTO media_asset(id, owner_id, purpose, object_key, mime_type, byte_size, stage)
                VALUES (:id, :owner, 'LOST_REPORT', :key, 'image/jpeg', :size, 'BOUND')
                """).param("id", id).param("owner", owner).param("key", id.toString()).param("size", Files.size(file)).update();
        jdbc.sql("UPDATE lost_report SET photo_media_id = :photo WHERE id = :report")
                .param("photo", id).param("report", report).update();
    }

    public UUID id() { return id; }

    public void assertReadable(UUID actor) {
        var access = media.authorizeContent(id, actor);
        if (media.content(id, access, false).length == 0 || access.publicCacheable()) {
            throw new AssertionError("Photo must be readable without persistent caching");
        }
    }

    @Override
    public void close() throws IOException {
        Files.deleteIfExists(directory.resolve(id.toString()));
        Files.deleteIfExists(directory);
    }
}
