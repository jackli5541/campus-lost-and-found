package edu.campus.lostfound.assistant;

import edu.campus.lostfound.common.ApiFailure;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Component
class AssistantAdmission {
    private final Semaphore capacity;
    private final Semaphore running;
    private final int perMinute;
    private final long waitSeconds;
    private final Clock clock;
    private final Map<UUID, Window> windows = new HashMap<>();
    private final Set<UUID> inFlight = new HashSet<>();

    private record Window(long minute, int count) {}

    @Autowired
    AssistantAdmission(@Value("${app.assistant.concurrency:4}") int concurrency,
                       @Value("${app.assistant.queue-size:12}") int queueSize,
                       @Value("${app.assistant.requests-per-minute:10}") int perMinute,
                       @Value("${app.assistant.queue-wait-seconds:8}") long waitSeconds) {
        this(concurrency, queueSize, perMinute, waitSeconds, Clock.systemUTC());
    }

    AssistantAdmission(int concurrency, int queueSize, int perMinute, long waitSeconds, Clock clock) {
        if (concurrency < 1 || queueSize < 0 || perMinute < 1 || waitSeconds < 0)
            throw new IllegalArgumentException("Invalid assistant admission configuration");
        this.capacity = new Semaphore(Math.addExact(concurrency, queueSize), true);
        this.running = new Semaphore(concurrency, true);
        this.perMinute = perMinute;
        this.waitSeconds = waitSeconds;
        this.clock = clock;
    }

    <T> T execute(UUID actor, Runnable queued, Supplier<T> work) {
        reserve(actor);
        boolean started = false;
        try {
            if (!capacity.tryAcquire()) throw busy();
            try {
                // Timed acquisition honors the semaphore's FIFO order.
                if (!running.tryAcquire(0, TimeUnit.SECONDS)) {
                    queued.run();
                    if (!running.tryAcquire(waitSeconds, TimeUnit.SECONDS)) throw busy();
                }
                started = true;
                return work.get();
            } finally {
                if (started) running.release();
                capacity.release();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw busy();
        } finally {
            synchronized (this) { inFlight.remove(actor); }
        }
    }

    private synchronized void reserve(UUID actor) {
        if (inFlight.contains(actor)) {
            throw new ApiFailure(429, "ASSISTANT_ACCOUNT_BUSY", "已有一条助手请求正在处理，请等待完成", 3L);
        }
        long seconds = clock.instant().getEpochSecond();
        long minute = seconds / 60;
        windows.entrySet().removeIf(entry -> entry.getValue().minute() != minute);
        var window = windows.getOrDefault(actor, new Window(minute, 0));
        if (window.count() >= perMinute) {
            long retryAfter = 60 - Math.floorMod(seconds, 60);
            throw new ApiFailure(429, "ASSISTANT_RATE_LIMITED", "请求过于频繁，请在 " + retryAfter + " 秒后重试", retryAfter);
        }
        windows.put(actor, new Window(minute, window.count() + 1));
        inFlight.add(actor);
    }

    private static ApiFailure busy() {
        return new ApiFailure(429, "ASSISTANT_BUSY", "助手当前请求较多，请稍后重试", 3L);
    }
}
