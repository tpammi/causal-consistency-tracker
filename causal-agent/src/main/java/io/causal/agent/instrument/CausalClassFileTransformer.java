package io.causal.agent.instrument;

import io.causal.agent.AgentConfig;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.AdviceAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.Set;

/**
 * ASM-based {@link ClassFileTransformer} that instruments HTTP client classes
 * to inject and extract vector clock headers without any application code changes.
 *
 * <p>Instrumented classes and methods:
 * <table>
 *   <tr><th>Class</th><th>Method</th><th>Action</th></tr>
 *   <tr><td>okhttp3/RealCall</td><td>execute()</td><td>Inject X-Vector-Clock into request</td></tr>
 *   <tr><td>okhttp3/RealCall</td><td>enqueue(Callback)</td><td>Inject X-Vector-Clock into request</td></tr>
 *   <tr><td>org/springframework/web/client/RestTemplate</td>
 *       <td>doExecute(...)</td><td>Inject X-Vector-Clock into request</td></tr>
 * </table>
 *
 * <p>On the server side, a Spring {@code HandlerInterceptor} (in causal-collector)
 * extracts the clock from incoming requests. The agent handles the outbound side.
 *
 * <p>The instrumentation uses {@link AdviceAdapter} to insert calls to
 * {@link io.causal.agent.interceptor.VectorClockInterceptor} before/after
 * the method body — similar to AspectJ's @Before/@After but at the bytecode level.
 */
public class CausalClassFileTransformer implements ClassFileTransformer {

    private static final Logger log = LoggerFactory.getLogger(CausalClassFileTransformer.class);

    /**
     * Internal class names (slash-separated) that we want to instrument.
     * Using internal names avoids Class.forName loading overhead during transform.
     */
    private static final Set<String> TARGET_CLASSES = Set.of(
        "okhttp3/RealCall",
        "org/springframework/web/client/RestTemplate",
        "org/springframework/web/reactive/function/client/ExchangeFunctions$DefaultExchangeFunction"
    );

    private final AgentConfig config;

    public CausalClassFileTransformer(AgentConfig config) {
        this.config = config;
    }

    @Override
    public byte[] transform(ClassLoader loader,
                            String className,
                            Class<?> classBeingRedefined,
                            ProtectionDomain protectionDomain,
                            byte[] classfileBuffer) {
        if (className == null || !TARGET_CLASSES.contains(className)) {
            return null; // No transformation
        }

        try {
            log.debug("[CausalAgent] Instrumenting: {}", className);
            return instrument(classfileBuffer, className);
        } catch (Exception e) {
            log.error("[CausalAgent] Failed to instrument class {}: {}", className, e.getMessage(), e);
            return null; // Return null to use original bytecode
        }
    }

    private byte[] instrument(byte[] classfileBuffer, String className) {
        ClassReader reader = new ClassReader(classfileBuffer);
        // COMPUTE_FRAMES: ASM recalculates stack map frames (required for Java 7+)
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES);

        ClassVisitor visitor = new CausalClassVisitor(writer, className, config);
        reader.accept(visitor, ClassReader.EXPAND_FRAMES);

        return writer.toByteArray();
    }

    /**
     * Visits each method and decides whether to instrument it.
     */
    private static class CausalClassVisitor extends ClassVisitor {

        private final String className;
        private final AgentConfig config;

        CausalClassVisitor(ClassWriter writer, String className, AgentConfig config) {
            super(Opcodes.ASM9, writer);
            this.className = className;
            this.config = config;
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor,
                                         String signature, String[] exceptions) {
            MethodVisitor base = super.visitMethod(access, name, descriptor, signature, exceptions);

            if (shouldInstrument(className, name, descriptor)) {
                log.debug("[CausalAgent] Instrumenting method: {}.{}{}", className, name, descriptor);
                return new VectorClockAdviceAdapter(base, access, name, descriptor, className, config);
            }
            return base;
        }

        private boolean shouldInstrument(String clazz, String method, String desc) {
            return switch (clazz) {
                case "okhttp3/RealCall" ->
                    (method.equals("execute") && desc.equals("()Lokhttp3/Response;")) ||
                    (method.equals("enqueue") && desc.equals("(Lokhttp3/Callback;)V"));
                case "org/springframework/web/client/RestTemplate" ->
                    method.equals("doExecute");
                case "org/springframework/web/reactive/function/client/ExchangeFunctions$DefaultExchangeFunction" ->
                    method.equals("exchange");
                default -> false;
            };
        }
    }

    /**
     * Inserts vector clock injection before method execution using {@link AdviceAdapter}.
     *
     * <p>At the bytecode level, this effectively prepends:
     * <pre>
     *   VectorClockInterceptor.beforeHttpCall(this, serviceId, collectorUrl);
     * </pre>
     * to the method body, where {@code this} is the HTTP client instance
     * that holds the request being executed.
     */
    private static class VectorClockAdviceAdapter extends AdviceAdapter {

        private static final String INTERCEPTOR =
            "io/causal/agent/interceptor/VectorClockInterceptor";

        private final String className;
        private final AgentConfig config;

        protected VectorClockAdviceAdapter(MethodVisitor mv, int access,
                                            String name, String descriptor,
                                            String className, AgentConfig config) {
            super(Opcodes.ASM9, mv, access, name, descriptor);
            this.className = className;
            this.config = config;
        }

        @Override
        protected void onMethodEnter() {
            // Push the HTTP client instance (this) onto the stack
            loadThis();

            // Push serviceId constant
            mv.visitLdcInsn(config.serviceId());

            // Push collectorUrl constant
            mv.visitLdcInsn(config.collectorUrl());

            // Push class name for routing logic
            mv.visitLdcInsn(className);

            // Call: VectorClockInterceptor.beforeHttpCall(Object client, String serviceId,
            //                                             String collectorUrl, String clientClass)
            mv.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                INTERCEPTOR,
                "beforeHttpCall",
                "(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V",
                false
            );
        }

        @Override
        protected void onMethodExit(int opcode) {
            if (opcode != ATHROW) {
                // After successful call: emit CausalEvent to collector
                loadThis();
                mv.visitLdcInsn(config.serviceId());
                mv.visitLdcInsn(config.collectorUrl());
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    INTERCEPTOR,
                    "afterHttpCall",
                    "(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;)V",
                    false
                );
            }
        }
    }
}
