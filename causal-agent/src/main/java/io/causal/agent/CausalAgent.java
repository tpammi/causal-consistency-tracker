package io.causal.agent;

import io.causal.agent.instrument.CausalClassFileTransformer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.instrument.Instrumentation;
import java.util.HashMap;
import java.util.Map;

/**
 * Java agent entry point for the Causal Consistency Tracker.
 *
 * <p>Attach at JVM startup with:
 * <pre>
 *   -javaagent:/path/to/causal-agent.jar=collectorUrl=http://localhost:8081,serviceId=order-svc
 * </pre>
 *
 * <p>Supported arguments (key=value, comma-separated):
 * <ul>
 *   <li>{@code collectorUrl} — URL of the Causal Collector service (default: http://localhost:8081)</li>
 *   <li>{@code serviceId}    — unique name of this service (default: derived from jar name)</li>
 *   <li>{@code enabled}      — set to {@code false} to disable instrumentation (default: true)</li>
 *   <li>{@code debug}        — set to {@code true} for verbose ASM logging (default: false)</li>
 * </ul>
 *
 * <p>The agent installs a {@link CausalClassFileTransformer} which intercepts:
 * <ul>
 *   <li>{@code okhttp3.OkHttpClient} — OkHttp call execution</li>
 *   <li>{@code org.springframework.web.client.RestTemplate} — Spring RestTemplate</li>
 *   <li>{@code org.springframework.web.reactive.function.client.WebClient} — Spring WebFlux WebClient</li>
 * </ul>
 */
public class CausalAgent {

    private static final Logger log = LoggerFactory.getLogger(CausalAgent.class);

    // Shared agent config, accessible by the transformer and interceptors
    static AgentConfig config;

    /**
     * Called when the agent is loaded at JVM startup (-javaagent).
     */
    public static void premain(String agentArgs, Instrumentation instrumentation) {
        initialize(agentArgs, instrumentation);
    }

    /**
     * Called when the agent is attached to a running JVM (dynamic attach).
     */
    public static void agentmain(String agentArgs, Instrumentation instrumentation) {
        initialize(agentArgs, instrumentation);
    }

    private static void initialize(String agentArgs, Instrumentation instrumentation) {
        config = parseArgs(agentArgs);

        log.info("[CausalAgent] Starting — serviceId={}, collectorUrl={}, enabled={}",
            config.serviceId(), config.collectorUrl(), config.enabled());

        if (!config.enabled()) {
            log.info("[CausalAgent] Instrumentation disabled via config. Skipping.");
            return;
        }

        // Register shutdown hook to flush any pending events
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("[CausalAgent] Shutting down, flushing event buffer...");
            CausalEventEmitter.getInstance().flush();
        }, "causal-agent-shutdown"));

        // Install the bytecode transformer
        CausalClassFileTransformer transformer = new CausalClassFileTransformer(config);
        instrumentation.addTransformer(transformer, true);

        // Attempt to retransform already-loaded HTTP client classes
        retransformIfLoaded(instrumentation, "okhttp3.RealCall");
        retransformIfLoaded(instrumentation, "org.springframework.web.client.RestTemplate");

        log.info("[CausalAgent] Instrumentation installed successfully.");
    }

    private static void retransformIfLoaded(Instrumentation inst, String className) {
        try {
            Class<?> clazz = Class.forName(className, false,
                ClassLoader.getSystemClassLoader());
            if (inst.isModifiableClass(clazz)) {
                inst.retransformClasses(clazz);
                log.debug("[CausalAgent] Retransformed: {}", className);
            }
        } catch (ClassNotFoundException ignored) {
            // Class not on classpath — that's fine, it'll be instrumented when loaded
        } catch (Exception e) {
            log.warn("[CausalAgent] Could not retransform {}: {}", className, e.getMessage());
        }
    }

    static AgentConfig parseArgs(String agentArgs) {
        Map<String, String> args = new HashMap<>();
        if (agentArgs != null && !agentArgs.isBlank()) {
            for (String part : agentArgs.split(",")) {
                String[] kv = part.strip().split("=", 2);
                if (kv.length == 2) {
                    args.put(kv[0].strip(), kv[1].strip());
                }
            }
        }
        return new AgentConfig(
            args.getOrDefault("collectorUrl", "http://localhost:8081"),
            args.getOrDefault("serviceId", detectServiceId()),
            Boolean.parseBoolean(args.getOrDefault("enabled", "true")),
            Boolean.parseBoolean(args.getOrDefault("debug", "false"))
        );
    }

    private static String detectServiceId() {
        // Fall back to hostname + PID as a reasonable default
        try {
            String host = java.net.InetAddress.getLocalHost().getHostName();
            long pid = ProcessHandle.current().pid();
            return host + "-" + pid;
        } catch (Exception e) {
            return "unknown-service";
        }
    }
}
