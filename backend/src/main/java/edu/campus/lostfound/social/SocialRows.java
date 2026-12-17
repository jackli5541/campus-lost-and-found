package edu.campus.lostfound.social;

import edu.campus.lostfound.media.MediaService;
import edu.campus.lostfound.social.SocialModels.Person;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

final class SocialRows {
    private SocialRows() {}

    static Person person(ResultSet rs) throws SQLException {
        return new Person(rs.getObject("user_id", UUID.class), rs.getString("nickname"),
                imageUrl(rs.getObject("avatar_media_id", UUID.class)));
    }

    static String imageUrl(UUID id) {
        return id == null ? null : MediaService.contentUrl(id);
    }
}
