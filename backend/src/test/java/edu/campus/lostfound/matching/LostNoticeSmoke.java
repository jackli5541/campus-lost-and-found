package edu.campus.lostfound.matching;

import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.media.MediaService;
import edu.campus.lostfound.media.LostNoticeMediaFixture;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/** Run only against a new, empty, disposable local PostgreSQL database. */
public class LostNoticeSmoke {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void failure(int status, Runnable action) {
        try { action.run(); throw new AssertionError("Expected " + status); }
        catch (ApiFailure error) { check(error.status() == status, "Unexpected error " + error.status()); }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !args[0].startsWith("jdbc:postgresql://127.0.0.1:"))
            throw new IllegalArgumentException("Provide an empty disposable local database URL");
        var ds = new DriverManagerDataSource(args[0], "postgres", "");
        var jdbc = JdbcClient.create(ds);
        check(jdbc.sql("SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'")
                .query(Long.class).single() == 0, "Database must be empty");
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        var service = new LostNoticeService(jdbc, new LostReportRepository(jdbc));
        UUID owner = UUID.randomUUID(), stranger = UUID.randomUUID();
        for (UUID user : new UUID[]{owner, stranger}) jdbc.sql("""
                INSERT INTO app_user(id,email,password_hash,nickname)
                VALUES (:id,:email,'test-only','测试同学')
                """).param("id", user).param("email", user + "@example.test").update();
        int category = jdbc.sql("SELECT id FROM campus_category WHERE active ORDER BY id LIMIT 1").query(Integer.class).single();
        int area = jdbc.sql("SELECT id FROM campus_area WHERE active ORDER BY id LIMIT 1").query(Integer.class).single();
        UUID report = UUID.randomUUID(), second = UUID.randomUUID();
        for (UUID id : new UUID[]{report, second}) jdbc.sql("""
                INSERT INTO lost_report(id,owner_id,category_id,area_id,lost_start_at,lost_end_at,public_tags,private_proof_cipher)
                VALUES (:id,:owner,:category,:area,'2026-12-16T22:00:00Z','2026-12-17T00:00:00Z',
                        ARRAY['黑色','折叠式'],decode('deadbeef','hex'))
                """).param("id", id).param("owner", owner).param("category", category).param("area", area).update();
        var repository = new LostReportRepository(jdbc);
        var coordinates = new MatchModels.ReportFields(category, area, null, null,
                java.util.List.of("black"), null, 27.924321, 120.704567);
        tx.execute(status -> repository.update(report, coordinates, null, null));
        var saved = repository.owned(owner, report, false).report();
        check(saved.latitude().equals(27.924321) && saved.longitude().equals(120.704567), "Coordinates not persisted");
        jdbc.sql("UPDATE lost_report SET lost_start_at='2026-12-16T22:00:00Z', lost_end_at='2026-12-17T00:00:00Z', public_tags=ARRAY['黑色','折叠式'] WHERE id=:id").param("id", report).update();
        check(service.list(null, null, null, null, 20).items().isEmpty(), "Private registrations exposed");
        try (var photo = new LostNoticeMediaFixture(jdbc, tx, owner, report)) {
            photo.assertReadable(owner);
            failure(404, () -> photo.assertReadable(null));
            failure(404, () -> photo.assertReadable(stranger));
            check(service.manage(owner, report).notice() == null, "Unexpected notice");
            failure(404, () -> service.manage(stranger, report));
            var input = new LostNoticeService.Input("寻找黑色折叠伞", "在图书馆附近遗失，知道下落请站内留言。");
            failure(404, () -> tx.execute(status -> service.publish(stranger, report, input)));
            failure(422, () -> tx.execute(status -> service.publish(owner, report,
                    new LostNoticeService.Input("找伞", "请联系 13812345678"))));
            var published = tx.execute(status -> service.publish(owner, report, input)).notice();
            check(published.visible() && published.active(), "Published notice not visible");
            var item = service.detail(published.id());
            check(MediaService.contentUrl(photo.id()).equals(item.photoUrl()), "Published photo omitted");
            photo.assertReadable(null);
            photo.assertReadable(stranger);
            check(item.publisher().id().equals(owner) && item.publicTags().contains("黑色"), "Wrong public projection");
            check(item.latitude().equals(27.924321) && item.longitude().equals(120.704567), "Wrong public map point");
            check(item.lostFromDate().toString().equals("2026-12-17"), "Date not in campus timezone");
            check(service.list("折叠", category, area, null, 20).items().size() == 1, "Search failed");
            check(service.list("不存在", category, area, null, 20).items().isEmpty(), "Search ignored filter");
            check(service.list(null, category + 100, area, null, 20).items().isEmpty(), "Category ignored");
            check(tx.execute(status -> service.publish(owner, report, input)).notice().id().equals(published.id()), "Retry created duplicate");
            tx.execute(status -> service.publish(owner, second, new LostNoticeService.Input("另一个启事", "在校内遗失一件物品。")));
            var firstPage = service.list(null, null, null, null, 1);
            check(firstPage.items().size() == 1 && firstPage.nextCursor() != null, "Pagination failed");
            check(!service.list(null, null, null, firstPage.nextCursor(), 1).items().getFirst().id()
                    .equals(firstPage.items().getFirst().id()), "Pagination repeated first item");
            failure(400, () -> service.list("changed", null, null, firstPage.nextCursor(), 1));
            failure(404, () -> tx.execute(status -> service.withdraw(stranger, report)));
            tx.execute(status -> service.withdraw(owner, report));
            failure(404, () -> service.detail(published.id()));
            failure(404, () -> photo.assertReadable(null));
            photo.assertReadable(owner);
            check(service.manage(owner, report).notice().active() == false, "Withdraw did not persist");
            check(tx.execute(status -> service.publish(owner, report, input)).notice().id().equals(published.id()), "Republish changed identity");
            jdbc.sql("UPDATE lost_report SET status='VERIFYING' WHERE id=:id").param("id", report).update();
            failure(404, () -> service.detail(published.id()));
            failure(404, () -> photo.assertReadable(stranger));
            failure(409, () -> tx.execute(status -> service.publish(owner, report, input)));
            jdbc.sql("UPDATE lost_report SET status='OPEN' WHERE id=:id").param("id", report).update();
            check(service.detail(published.id()).id().equals(published.id()), "Open report did not restore notice");
            photo.assertReadable(null);
            jdbc.sql("UPDATE lost_report SET status='FOUND' WHERE id=:id").param("id", report).update();
            failure(404, () -> service.detail(published.id()));
            failure(404, () -> photo.assertReadable(null));
            jdbc.sql("UPDATE lost_report SET status='CLOSED' WHERE id=:id").param("id", second).update();
            check(service.list(null, null, null, null, 20).items().isEmpty(), "Closed reports remain visible");
        }
        System.out.println("PASS: real PostgreSQL migrations, private-by-default, owner permission, validation, search, pagination, retry, withdrawal and status visibility");
    }
}
