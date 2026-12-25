package io.github.sudoitir.rahdar.platform.mcp.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.platform.mcp.script.ScriptEngine.Ending;
import io.github.sudoitir.rahdar.platform.mcp.script.ScriptEngine.Limits;
import io.github.sudoitir.rahdar.platform.mcp.script.ScriptEngine.Result;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class QuickJsScriptEngineTest {

    /** Long enough for the first start of the engine on a busy machine. */
    private static final Limits LIMITS = new Limits(Duration.ofSeconds(30), 64, 5, 1_000);

    private static final Limits SHORT = new Limits(Duration.ofSeconds(2), 64, 5, 1_000);
    private static final String PRELUDE = """
            globalThis.ask = (() => { const {call} = globalThis.rahdar_host; return (...a) => {
              const r = call('ask', JSON.stringify(a)); if (r[0] === '-') throw new Error(r.slice(1)); return JSON.parse(r.slice(1)); }; })();
            """;

    private final QuickJsScriptEngine engine = new QuickJsScriptEngine();

    private Result run(String script) {
        return run(script, LIMITS);
    }

    private Result run(String script, Limits limits) {
        return engine.run(PRELUDE, script, (_, arguments) -> "{\"got\":" + arguments + "}", limits);
    }

    @Test
    void aScriptReturnsItsValueAndWhatItPrinted() {
        Result result =
                run("const r = await ask('a', 2);\nconsole.log('hello');\nreturn {n: r.got.length, first: r.got[0]};");

        assertThat(result.problem()).isNull();
        assertThat(result.ending()).isEqualTo(Ending.COMPLETED);
        assertThat(result.value()).isEqualTo("{\"n\":2,\"first\":\"a\"}");
        assertThat(result.log()).contains("hello");
        assertThat(result.calls()).isEqualTo(1);
    }

    @Test
    void aScriptThatReturnsNothingCompletes() {
        assertThat(run("ask()").value()).isEqualTo("null");
    }

    @Test
    void aMistakeIsToldWithItsLineAndWithoutTheScript() {
        assertThat(run("const a = 1;\nconst secret = 'x';\nnull.foo;").problem())
                .startsWith("TypeError")
                .contains("line 3")
                .doesNotContain("secret");
        assertThat(run("const a = 1;\nconst = 2;").problem())
                .startsWith("SyntaxError")
                .contains("line 2");
        assertThat(run("throw {code: 7}").problem()).contains("{\"code\":7}");
    }

    @Test
    void aFailedCallCanBeCaughtAndAnUnexpectedFailureIsTheCallers() {
        ScriptEngine.Host refusing = (_, _) -> {
            throw new ScriptCallException("no such queue");
        };
        assertThat(engine.run(PRELUDE, "try { ask() } catch (e) { return e.message }", refusing, LIMITS)
                        .value())
                .isEqualTo("\"no such queue\"");
        ScriptEngine.Host broken = (_, _) -> {
            throw new IllegalStateException("internal detail");
        };
        assertThatThrownBy(() -> engine.run(PRELUDE, "try { ask() } catch (e) {} while (true) {}", broken, LIMITS))
                .isInstanceOf(IllegalStateException.class);
        assertThat(Thread.getAllStackTraces().keySet())
                .noneMatch(t -> t.getName().equals("agent-script"));
    }

    @Test
    void theHostIsCalledOnTheCallersThreadAndTheScriptHasNoIdentity() {
        ThreadLocal<String> identity = new ThreadLocal<>();
        identity.set("alice");
        Result result = engine.run(PRELUDE, "return ask()", (_, _) -> "\"" + identity.get() + "\"", LIMITS);

        assertThat(result.value()).isEqualTo("\"alice\"");
    }

    @Test
    void aRunIsHeldToItsCallsAndItsOutput() {
        Result calls = run("while (true) ask()");
        assertThat(calls.ending()).isEqualTo(Ending.LIMIT);
        assertThat(calls.problem()).contains("5 calls");
        Result output = run("return 'x'.repeat(2000)");
        assertThat(output.ending()).isEqualTo(Ending.LIMIT);
        assertThat(output.value()).isNull();
        assertThat(run("while (true) console.log('x'.repeat(1000))", SHORT).log())
                .hasSizeLessThanOrEqualTo(4_000);
    }

    @Test
    void theScriptFindsNoWayOut() {
        assertThat(
                        run("return [typeof rahdar_host, typeof require, typeof process, typeof fetch, typeof Java, typeof std, typeof os]")
                                .value())
                .isEqualTo(
                        "[\"undefined\",\"undefined\",\"undefined\",\"undefined\",\"undefined\",\"undefined\",\"undefined\"]");
        assertThat(
                        run("const r = []; for (const fd of [3, 4, 5]) { try { r.push(Javy.IO.readSync(fd, new Uint8Array(9))) } "
                                        + "catch (e) { r.push('refused') } } return r")
                                .value())
                .doesNotContain("9");
    }

    /** Every one of these would run for ever or fill the heap. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "while (true) {}",
                "while (true) { try { for (;;) {} } catch (e) {} }",
                "/^(a+)+$/.test('a'.repeat(40) + 'b'); while (true) {}",
                "while (true) { /(x+x+)+y/.test('x'.repeat(28)) }",
                "function f() { return f() + 1 }; f()",
                "function f() { try { return f() + 1 } catch (e) { return f() } }; f()",
                "let s = 'x'; while (true) s += s",
                "const x = []; while (true) x.push(new Array(1000).fill(1))",
                "const x = []; while (true) { try { x.push(new Array(10000).fill(1)) } catch (e) {} }",
                "const x = []; while (true) x.push(new Uint8Array(1e7))",
                "const x = Array.from({length: 2e5}, () => Math.random()); while (true) x.sort((a, b) => a - b)",
                "function t() { Promise.resolve().then(t) }; t(); await new Promise(() => {})",
                "let b = 3n; while (true) b = b * b",
                "const o = {}; for (let i = 0; i < 2e5; i++) o['k' + i] = i; while (true) JSON.parse(JSON.stringify(o))",
                "await new Promise(() => {})"
            })
    void aHostileScriptIsStopped(String script) {
        long started = System.nanoTime();

        Result result = run(script, SHORT);

        assertThat(result.ending()).isIn(Ending.LIMIT, Ending.FAILED);
        assertThat(result.value()).isNull();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(15));
        assertThat(engine.runaways()).isZero();
    }

    @Test
    void anHonestScriptFinishesBesideHostileOnes() throws Exception {
        List<Callable<Result>> runs = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            runs.add(() -> run("while (true) {}", SHORT));
        }
        runs.add(() -> engine.run(PRELUDE, "return ask('me')", (_, a) -> a, LIMITS));
        try (var pool = Executors.newFixedThreadPool(4)) {
            var results = pool.invokeAll(runs);
            assertThat(results.get(3).get().value()).isEqualTo("[\"me\"]");
        }
        assertThat(engine.runaways()).isZero();
    }
}
