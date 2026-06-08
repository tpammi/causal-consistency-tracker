package io.causal.agent.interceptor;

import io.causal.core.clock.VectorClock;
import io.causal.core.event.CausalEvent;
import io.causal.agent.CausalEventEmitter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Runtime interceptor called by the ASM-instrumented bytecode.
 *
 * <p>All methods are {@code static} because they are invoked via
 * {@code INVOKESTATIC} from the transformed bytecode — there is no
 * interceptor instance in the call chain.
 *
 * <p>This class uses reflection to interact with OkHttp and Spring's
 * internal request builders, because the agent runs in a different
 * classloader context and cannot have compile-time dependencies on them.
 *
 * <p><b>Thread safety:</b> The {@link VectorClock} stored in {@link #THREAD_CLOCK}
 * is per-thread; merging and incrementing are atomic at the clock level.
 */
public final class VectorClockInterceptor {

    private static final Logger log = LoggerFactory.getLogger(VectorClockInterceptor.class);

    /**
     * Per-thread vector clock. Each thread maintains its own clock,
     * which gets merged with incoming clocks and incremented on outgoing calls.
     */
    private static final ThreadLocal<VectorClock> THREAD_CLOCK =
        ThreadLocal.withInitial(VectorClock::new);

    /**
     * Per-thread trace ID. Propagated across service boundaries via HTTP headers.
     */
    static final ThreadLocal<String> THREAD_TRACE_ID =
        ThreadLocal.withInitial(() -> UUID.randomUUID().toString());

    /**
     * Per-thread last sent event ID, used to link parent → child chains.
     */
    static final ThreadLocal<String> THREAD_LAST_EVENT_ID =
        ThreadLocal.withInitial(() -> null);

    /**
     * HTTP header name for trace ID propagation.
     */
    public static final String TRACE_ID_HEADER = "X-Causal-Trace-Id";

    private VectorClockInterceptor() {}

    /**
     * Called BEFORE an HTTP client method executes.
     * Increments the vector clock and injects it + the trace ID into the request.
     *
     * @param client       the HTTP client instance (OkHttp RealCall, RestTemplate, etc.)
     * @param serviceId    the current service's identifier
     * @param collectorUrl the collector URL for event emission
     * @param clientClass  the internal class name of the HTTP client
     */
    public static void beforeHttpCall(Object client, String serviceId,
                                       String collectorUrl, String clientClass) {
        try {
            VectorClock clock = THREAD_CLOCK.get();
            clock.increment(serviceId);

            String traceId = THREAD_TRACE_ID.get();
            String clockJson = clock.toJson();

            log.debug("[Interceptor] SEND serviceId={} traceId={} clock={}",
                serviceId, traceId, clockJson);

            // Inject headers into the request depending on client type
            if (clientClass.startsWith("okhttp3/")) {
                injectOkHttpHeaders(client, clockJson, traceId);
            } else if (clientClass.contains("RestTemplate")) {
                injectRestTemplateHeaders(client, clockJson, traceId);
            }
        } catch (Exception e) {
            log.warn("[Interceptor] Failed to inject vector clock headers: {}", e.getMessage());
            // Never let instrumentation break the application
        }
    }

    /**
     * Called AFTER a successful HTTP client method completes.
     * Emits a CausalEvent to the collector.
     */
    public static void afterHttpCall(Object client, String serviceId, String collectorUrl) {
        try {
            VectorClock clock = THREAD_CLOCK.get().copy();
            String traceId = THREAD_TRACE_ID.get();
            String parentId = THREAD_LAST_EVENT_ID.get();
            String endpoint = extractEndpoint(client);

            CausalEvent event = CausalEvent.send(traceId, serviceId, endpoint, clock, parentId);
            THREAD_LAST_EVENT_ID.set(event.eventId());

            CausalEventEmitter.getInstance().emit(event, collectorUrl);
        } catch (Exception e) {
            log.warn("[Interceptor] Failed to emit causal event: {}", e.getMessage());
        }
    }

    /**
     * Called by the server-side Spring interceptor when an HTTP request is received.
     * Extracts and merges the incoming vector clock.
     *
     * @param clockJson  the JSON value of the X-Vector-Clock header (may be null)
     * @param traceId    the X-Causal-Trace-Id header value (may be null)
     * @param serviceId  this service's identifier
     */
    public static void onRequestReceived(String clockJson, String traceId, String serviceId) {
        try {
            VectorClock local = THREAD_CLOCK.get();

            if (clockJson != null && !clockJson.isBlank()) {
                VectorClock incoming = VectorClock.fromJson(clockJson);
                local.merge(incoming);
                log.debug("[Interceptor] RECEIVE merged clock: {}", local);
            }

            local.increment(serviceId);

            if (traceId != null && !traceId.isBlank()) {
                THREAD_TRACE_ID.set(traceId);
            }
        } catch (Exception e) {
            log.warn("[Interceptor] Failed to process incoming vector clock: {}", e.getMessage());
        }
    }

    /**
     * Returns the current thread's vector clock (a copy, not the live reference).
     */
    public static VectorClock currentClock() {
        return THREAD_CLOCK.get().copy();
    }

    /**
     * Returns the current thread's trace ID.
     */
    public static String currentTraceId() {
        return THREAD_TRACE_ID.get();
    }

    /**
     * Reset the thread-local state. Call at the start of each incoming request
     * if not propagating an existing trace.
     */
    public static void reset() {
        THREAD_CLOCK.set(new VectorClock());
        THREAD_TRACE_ID.set(UUID.randomUUID().toString());
        THREAD_LAST_EVENT_ID.set(null);
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private static void injectOkHttpHeaders(Object client, String clockJson, String traceId) {
        try {
            // OkHttp's RealCall holds an originalRequest field
            Field requestField = client.getClass().getDeclaredField("originalRequest");
            requestField.setAccessible(true);
            Object request = requestField.get(client);

            // request.newBuilder().header(...).build()
            Method newBuilder = request.getClass().getMethod("newBuilder");
            Object builder = newBuilder.invoke(request);

            Method header = builder.getClass().getMethod("header", String.class, String.class);
            header.invoke(builder, VectorClock.HEADER_NAME, clockJson);
            header.invoke(builder, TRACE_ID_HEADER, traceId);

            Method build = builder.getClass().getMethod("build");
            Object newRequest = build.invoke(builder);

            requestField.set(client, newRequest);
        } catch (Exception e) {
            log.debug("[Interceptor] OkHttp header injection failed (may be expected): {}", e.getMessage());
        }
    }

    private static void injectRestTemplateHeaders(Object client, String clockJson, String traceId) {
        // RestTemplate header injection is handled via ClientHttpRequestInterceptor
        // registered in causal-collector's Spring auto-configuration.
        // This method is a no-op placeholder for the ASM call site.
        log.debug("[Interceptor] RestTemplate header injection delegated to ClientHttpRequestInterceptor");
    }

    private static String extractEndpoint(Object client) {
        try {
            Field requestField = client.getClass().getDeclaredField("originalRequest");
            requestField.setAccessible(true);
            Object request = requestField.get(client);
            Method urlMethod = request.getClass().getMethod("url");
            Object url = urlMethod.invoke(request);
            return url.toString();
        } catch (Exception e) {
            return "unknown-endpoint";
        }
    }
}
