package io.causal.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.causal.core.event.CausalEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Singleton that asynchronously ships {@link CausalEvent} instances to the
 * Causal Collector service over HTTP.
 *
 * <p>Events are queued in a bounded {@link BlockingQueue} and drained by a
 * dedicated virtual-thread executor. This decouples event emission from the
 * application's request path, keeping instrumentation overhead minimal.
 *
 * <p>If the collector is unavailable, events are dropped with a warning
 * (no retry in v1.0 — retries would risk OOM if the collector is down for long).
 */
public final class CausalEventEmitter {

    private static final Logger log = LoggerFactory.getLogger(CausalEventEmitter.class);

    private static final int QUEUE_CAPACITY = 10_000;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(3);

    private static final CausalEventEmitter INSTANCE = new CausalEventEmitter();

    private final BlockingQueue<EmitTask> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final ExecutorService executor;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;

    private CausalEventEmitter() {
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .executor(Executors.newVirtualThreadPerTaskExecutor())
            .build();

        this.mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        // Use a single virtual thread to drain the queue in order
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "causal-event-emitter");
            t.setDaemon(true);
            return t;
        });

        this.executor.submit(this::drainLoop);
    }

    public static CausalEventEmitter getInstance() {
        return INSTANCE;
    }

    /**
     * Enqueue an event for async delivery to the collector.
     * Returns immediately; never blocks the calling thread.
     */
    public void emit(CausalEvent event, String collectorUrl) {
        boolean offered = queue.offer(new EmitTask(event, collectorUrl));
        if (!offered) {
            log.warn("[Emitter] Queue full ({} capacity) — dropping event {}",
                QUEUE_CAPACITY, event.eventId());
        }
    }

    /**
     * Block until the queue is empty or timeout expires.
     * Called by the shutdown hook.
     */
    public void flush() {
        long deadline = System.currentTimeMillis() + 5_000;
        while (!queue.isEmpty() && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        log.info("[Emitter] Flush complete. Remaining in queue: {}", queue.size());
    }

    private void drainLoop() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                EmitTask task = queue.poll(1, TimeUnit.SECONDS);
                if (task != null) {
                    doEmit(task);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private void doEmit(EmitTask task) {
        try {
            String body = mapper.writeValueAsString(task.event());
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(task.collectorUrl() + "/api/events"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .timeout(REQUEST_TIMEOUT)
                .build();

            HttpResponse<Void> response = httpClient.send(request,
                HttpResponse.BodyHandlers.discarding());

            if (response.statusCode() >= 400) {
                log.warn("[Emitter] Collector returned HTTP {} for event {}",
                    response.statusCode(), task.event().eventId());
            } else {
                log.debug("[Emitter] Event {} emitted successfully", task.event().eventId());
            }
        } catch (Exception e) {
            log.warn("[Emitter] Failed to emit event {}: {}", task.event().eventId(), e.getMessage());
        }
    }

    private record EmitTask(CausalEvent event, String collectorUrl) {}
}
