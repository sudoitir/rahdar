package io.github.sudoitir.rahdar.platform.mcp.script;

import io.roastedroot.quickjs4j.core.Builtins;
import io.roastedroot.quickjs4j.core.Engine;
import io.roastedroot.quickjs4j.core.HostFunction;
import io.roastedroot.quickjs4j.core.ScriptCache;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import run.endive.runtime.ByteArrayMemory;
import run.endive.wasm.types.MemoryLimits;
import tools.jackson.databind.json.JsonMapper;

/**
 * QuickJS compiled to Java bytecode, so there is no native code and no process to manage. Each run gets an engine of its
 * own with a memory that cannot grow past its limit. The engine checks for an interrupt while it runs, which is how a
 * script without an end is stopped.
 */
@Component
class QuickJsScriptEngine implements ScriptEngine {

    private static final int PAGES_PER_MEGABYTE = 16;
    private static final int LOG_CHARACTERS = 4_000;
    private static final int STACK_BYTES = 1 << 20;
    private static final long STOP_WITHIN_MILLIS = 5_000;
    private static final long LOOK_EVERY_MILLIS = 5;

    /** The library can keep compiled scripts; an agent's are neither kept nor shared between callers. */
    private static final ScriptCache NOTHING_KEPT = new ScriptCache() {
        @Override
        public boolean exists(byte[] key) {
            return false;
        }

        @Override
        public void set(byte[] key, byte[] value) {
            // Nothing is kept.
        }

        @Override
        public byte[] get(byte[] key) {
            throw new IllegalStateException("nothing is kept");
        }
    };

    /**
     * Runs the script and reports through {@code finish}. The script is parsed here rather than with this code, so that
     * a mistake in it is an error with a line of its own. Of the wrapper's own names the script sees none.
     */
    private static final String RUN = """
            ;(() => {
              const {finish} = globalThis.rahdar_host;
              const text = JSON.stringify;
              const told = (e) => {
                if (!(e instanceof Error)) return 'The script threw ' + (text(e) ?? String(e));
                const at = /<evalScript>:(\\d+)/.exec(e.stack ?? '') ?? /<input>:(\\d+)/.exec(e.stack ?? '');
                return e.name + ': ' + e.message + (at ? ' (line ' + at[1] + ')' : '');
              };
              const fail = (e) => finish('failed', String(told(e)));
              let script;
              try { script = (0, eval)('(async () => {' + SCRIPT + '\\n})'); } catch (e) { fail(e); return; }
              delete globalThis.rahdar_host;
              script().then((v) => finish('completed', text(v) ?? 'null')).catch(fail);
            })();
            """;

    private final JsonMapper json = JsonMapper.builder().build();
    private final Set<Thread> stopping = ConcurrentHashMap.newKeySet();

    /** One call on its way from the script's thread to the caller's. */
    private record Call(String function, String arguments, CompletableFuture<String> answer) {}

    /** What the script reported, or how the engine failed. */
    private record End(boolean completed, String text) {}

    @Override
    public Result run(String prelude, String script, Host host, Limits limits) {
        long deadline = System.nanoTime() + limits.time().toNanos();
        var calls = new SynchronousQueue<Call>();
        var ended = new CompletableFuture<End>();
        var log = new Bounded();
        String source = prelude + RUN.replace("SCRIPT", json.writeValueAsString(script));
        Thread thread = new Thread(
                null, () -> evaluate(source, calls, ended, log, limits.memoryMegabytes()), "agent-script", STACK_BYTES);
        thread.setDaemon(true);
        thread.start();

        int made = 0;
        String over = null;
        try {
            while (!ended.isDone() && over == null) {
                Call call = calls.poll(LOOK_EVERY_MILLIS, TimeUnit.MILLISECONDS);
                if (System.nanoTime() > deadline) {
                    over = "The script ran for more than " + limits.time().toSeconds()
                            + " seconds and was stopped. Read less, or split the work into several runs.";
                } else if (call != null && made == limits.calls()) {
                    over = "The script made more than " + limits.calls()
                            + " calls and was stopped. Ask for a sorted or filtered page instead of one resource at a time.";
                } else if (call != null) {
                    made++;
                    answer(host, call);
                }
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            over = "The run was cancelled.";
        } catch (RuntimeException | Error e) {
            stop(thread);
            throw e;
        }
        if (over != null) {
            return new Result(stop(thread) ? Ending.LIMIT : Ending.RUNAWAY, null, over, log.text(), made);
        }
        End end = ended.join();
        if (end.completed() && end.text().length() > limits.outputCharacters()) {
            return new Result(
                    Ending.LIMIT,
                    null,
                    "The result has " + end.text().length() + " characters, over the limit of "
                            + limits.outputCharacters() + ". Return only the fields and rows you need.",
                    log.text(),
                    made);
        }
        return end.completed()
                ? new Result(Ending.COMPLETED, end.text(), null, log.text(), made)
                : new Result(Ending.FAILED, null, end.text(), log.text(), made);
    }

    @Override
    public int runaways() {
        stopping.removeIf(t -> !t.isAlive());
        return stopping.size();
    }

    private static void answer(Host host, Call call) {
        try {
            call.answer().complete("+" + host.call(call.function(), call.arguments()));
        } catch (ScriptCallException e) {
            call.answer().complete("-" + e.getMessage());
        } catch (RuntimeException | Error e) {
            // Not the script's to see: the run ends, and the caller gets the failure as from any other call.
            call.answer().complete("-The call failed.");
            throw e;
        }
    }

    /** Whether the thread ended. One that does not is remembered, because it holds its memory and a processor. */
    private boolean stop(Thread thread) {
        thread.interrupt();
        try {
            thread.join(STOP_WITHIN_MILLIS);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
        if (thread.isAlive()) {
            stopping.add(thread);
        }
        return !thread.isAlive();
    }

    private static void evaluate(
            String source, SynchronousQueue<Call> calls, CompletableFuture<End> ended, Bounded log, int megabytes) {
        End[] reported = new End[1];
        Builtins host = Builtins.builder("rahdar_host")
                .add(new HostFunction(
                        "call",
                        List.of(String.class, String.class),
                        String.class,
                        a -> pass(calls, (String) a.get(0), (String) a.get(1))))
                .add(new HostFunction("finish", List.of(String.class, String.class), String.class, a -> {
                    if (reported[0] == null) {
                        reported[0] = new End("completed".equals(a.get(0)), (String) a.get(1));
                    }
                    return "";
                }))
                .build();
        try (Engine engine = Engine.builder()
                .addBuiltins(host)
                .withCache(NOTHING_KEPT)
                .withStdout(log)
                .withStderr(log)
                .withMemoryFactory(
                        l -> new ByteArrayMemory(new MemoryLimits(l.initialPages(), megabytes * PAGES_PER_MEGABYTE)))
                .build()) {
            engine.exec(engine.compile(source));
            ended.complete(
                    reported[0] != null
                            ? reported[0]
                            : new End(
                                    false,
                                    "The script ended without a result: it waits for something that never comes."));
        } catch (RuntimeException | StackOverflowError | OutOfMemoryError _) {
            // The engine's own message holds the whole script, so it is not passed on, and never logged.
            ended.complete(
                    reported[0] != null
                            ? reported[0]
                            : new End(
                                    false, "The script ran out of memory or stack and was stopped. Keep fewer rows."));
        }
    }

    private static String pass(SynchronousQueue<Call> calls, @Nullable String function, @Nullable String arguments) {
        var call = new Call(String.valueOf(function), String.valueOf(arguments), new CompletableFuture<>());
        try {
            calls.put(call);
            return call.answer().get();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("stopped");
        } catch (ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What the script prints, up to a length; the rest is dropped rather than failing the script. */
    private static final class Bounded extends ByteArrayOutputStream {

        @Override
        public synchronized void write(int b) {
            if (count < LOG_CHARACTERS) {
                super.write(b);
            }
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            super.write(b, off, Math.clamp((long) LOG_CHARACTERS - count, 0, len));
        }

        @Override
        public void write(byte[] b) throws IOException {
            write(b, 0, b.length);
        }

        String text() {
            return toString(StandardCharsets.UTF_8);
        }
    }
}
