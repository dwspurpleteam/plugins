import java.io.*;
import java.lang.classfile.*;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.*;
import java.lang.instrument.*;
import java.lang.management.ManagementFactory;
import java.security.ProtectionDomain;
import java.time.Instant;
import java.util.concurrent.*;

// Observation only. Record normal returns from SDK callbacks, scheduled tasks and renderers.
public class Probe implements ClassFileTransformer {
    static final ConcurrentLinkedQueue<String> rows = new ConcurrentLinkedQueue<>();
    static final ThreadLocal<Long> start = new ThreadLocal<>();
    public static void enter() { start.set(System.nanoTime()); }
    public static void exit(String op, Object event) {
        Instant now = Instant.now();
        long end = System.nanoTime();
        long elapsed = end - start.get();
        rows.add(now + "\t" + op + "\t" + elapsed + "\t" + event + "\t" + end);
    }
    public static void premain(String dir, Instrumentation inst) throws Exception {
        var file = new PrintWriter(new BufferedWriter(new FileWriter(dir + "/probe.tsv")));
        var heap = ManagementFactory.getMemoryMXBean();
        var collectors = ManagementFactory.getGarbageCollectorMXBeans();
        var timer = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
        Runnable dump = () -> {
            for (String line; (line = rows.poll()) != null;) file.println(line);
            file.println(Instant.now() + "\theap\t" + heap.getHeapMemoryUsage().getUsed() + "\t"
                    + collectors.stream().mapToLong(c -> c.getCollectionCount()).sum() + "\t"
                    + collectors.stream().mapToLong(c -> c.getCollectionTime()).sum());
            file.flush();
        };
        timer.scheduleAtFixedRate(dump, 0, 1, TimeUnit.SECONDS);
        Runtime.getRuntime().addShutdownHook(new Thread(dump));
        inst.addTransformer(new Probe());
    }
    @Override public byte[] transform(ClassLoader loader, String name, Class<?> type,
                                     ProtectionDomain domain, byte[] bytes) {
        if (name == null || !name.startsWith("ru/itmo/plugins/attendance/service/")) return null;
        String methods = switch (name.substring(name.lastIndexOf('/') + 1)) {
            case "CallTracker" -> "onEvent";
            case "AttendanceReportRenderer" -> "pdf|csv";
            case "CallRegistry" -> "evictStale";
            default -> null;
        };
        if (methods == null) return null;
        var cf = ClassFile.of();
        var probe = ClassDesc.of("Probe");
        return cf.transformClass(cf.parse(bytes), ClassTransform.transformingMethods(
            m -> m.methodName().stringValue().matches(methods),
            (mb, me) -> {
                if (!(me instanceof CodeModel code)) {
                    mb.with(me);
                    return;
                }
                String op = code.parent().orElseThrow().methodName().stringValue();
                mb.transformCode(code, new CodeTransform() {
                    public void atStart(CodeBuilder b) {
                        b.invokestatic(probe, "enter", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    public void accept(CodeBuilder b, CodeElement e) {
                        if (e instanceof ReturnInstruction) {
                            b.ldc(op);
                            if (op.equals("onEvent")) b.aload(1);
                            else b.aconst_null();
                            b.invokestatic(probe, "exit", MethodTypeDesc.of(ConstantDescs.CD_void,
                                    ConstantDescs.CD_String, ConstantDescs.CD_Object));
                        }
                        b.with(e);
                    }
                });
            }));
    }
}
