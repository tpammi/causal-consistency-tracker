package io.causal.agent;

/**
 * Immutable configuration for the Causal Agent, parsed from the -javaagent argument string.
 *
 * @param collectorUrl URL of the Causal Collector service
 * @param serviceId    unique name for this service instance
 * @param enabled      whether instrumentation is active
 * @param debug        whether to emit verbose ASM debug logs
 */
public record AgentConfig(
    String collectorUrl,
    String serviceId,
    boolean enabled,
    boolean debug
) {}
