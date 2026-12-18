package edu.campus.lostfound.media;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.UUID;

public class MediaThumbnailSmoke {
    public static void main(String[] args) throws Exception {
        var directory = Files.createTempDirectory("media-thumbnail-");
        var id = UUID.randomUUID();
        var original = directory.resolve(id.toString());
        var thumbnail = directory.resolve(id + ".thumb.jpg");
        try {
            ImageIO.write(new BufferedImage(1600, 800, BufferedImage.TYPE_INT_RGB), "jpeg", original.toFile());
            var media = new MediaService(null, null, directory.toString(), false);
            var privateAsset = new MediaService.ReadableMedia(id.toString(), false);
            var publicAsset = new MediaService.ReadableMedia(id.toString(), true);

            byte[] preview = media.content(id, privateAsset, true);
            if (Files.exists(thumbnail)) throw new AssertionError("Private media was backfilled");
            var decoded = ImageIO.read(new ByteArrayInputStream(preview));
            if (decoded.getWidth() != 480 || decoded.getHeight() != 240) throw new AssertionError("Wrong thumbnail dimensions");

            byte[] generated = media.content(id, publicAsset, true);
            if (!Arrays.equals(generated, Files.readAllBytes(thumbnail))) throw new AssertionError("Legacy thumbnail was not persisted");
            if (!Arrays.equals(generated, media.content(id, publicAsset, true))) throw new AssertionError("Cached thumbnail changed");
            if (!Arrays.equals(Files.readAllBytes(original), media.content(id, publicAsset, false))) throw new AssertionError("Full image changed");
            System.out.println("PASS: legacy thumbnail dimensions, disk reuse, private media and full image behavior");
        } finally {
            Files.deleteIfExists(thumbnail);
            Files.deleteIfExists(original);
            Files.deleteIfExists(directory);
        }
    }
}
