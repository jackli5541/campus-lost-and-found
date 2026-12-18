package edu.campus.lostfound.assistant;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import edu.campus.lostfound.common.ApiFailure;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class AssistantReliabilitySmoke {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void expect(String code, Runnable action) {
        try {
            action.run();
            throw new AssertionError("Expected " + code);
        } catch (ApiFailure failure) {
            check(code.equals(failure.code()), "Unexpected error: " + failure.code());
        }
    }

    public static void main(String[] args) throws Exception {
        var admission = new AssistantAdmission(1, 1, 10, 2,
                Clock.fixed(Instant.parse("2026-12-18T00:00:00Z"), ZoneOffset.UTC));
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        var active = new CountDownLatch(1);
        var queued = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> admission.execute(a, () -> {}, () -> {
                active.countDown();
                try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return 1;
            }));
            try {
                check(active.await(1, TimeUnit.SECONDS), "First request did not start");
                var second = executor.submit(() -> admission.execute(b, queued::countDown, () -> 2));
                check(queued.await(1, TimeUnit.SECONDS), "Second request not queued");
                expect("ASSISTANT_ACCOUNT_BUSY", () -> admission.execute(a, () -> {}, () -> 0));
                expect("ASSISTANT_BUSY", () -> admission.execute(c, () -> {}, () -> 0));
                release.countDown();
                check(first.get() == 1 && second.get() == 2, "Queue did not drain");
            } finally { release.countDown(); }
        }
        var rate = new AssistantAdmission(2, 0, 1, 0, Clock.systemUTC());
        rate.execute(a, () -> {}, () -> 1);
        expect("ASSISTANT_RATE_LIMITED", () -> rate.execute(a, () -> {}, () -> 1));

        var json = new ObjectMapper();
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                var request = json.readTree(exchange.getRequestBody());
                int count = requests.incrementAndGet();
                if (count == 1 || count == 3) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                boolean stream = request.path("stream").asBoolean();
                String body;
                if (count == 5) {
                    body = "data: {\"choices\":[{\"delta\":{\"content\":\"部分\"}}]}\n\n";
                } else if (stream) {
                    body = "data: {\"choices\":[{\"delta\":{\"content\":\"成功\"},\"finish_reason\":\"stop\"}]}\n\n";
                } else {
                    body = "{\"choices\":[{\"message\":{\"content\":\"成功\"}}]}";
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", stream ? "text/event-stream" : "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var provider = new AssistantProvider(json, "http://127.0.0.1:" + server.getAddress().getPort(), "", 1);
            check(provider.chat("stub", "system", "user", false).equals("成功"), "HTTP 503 retry failed");
            var messages = json.createArrayNode();
            var deltas = new java.util.ArrayList<String>();
            check(provider.completeStream("stub", messages, List.of(), "auto", deltas::add).path("content").asText().equals("成功"),
                    "Stream retry failed");
            check(deltas.equals(List.of("成功")), "Duplicate stream output");
            expect("ASSISTANT_PROVIDER_FAILED", () -> provider.completeStream("stub", messages, List.of(), "auto", deltas::add));
            check(requests.get() == 5 && deltas.equals(List.of("成功", "部分")), "Partial stream was retried");
        } finally {
            server.stop(0);
        }
        System.out.println("PASS: bounded queue, per-account concurrency/rate, HTTP and streaming retry, partial output safety");
    }
}
