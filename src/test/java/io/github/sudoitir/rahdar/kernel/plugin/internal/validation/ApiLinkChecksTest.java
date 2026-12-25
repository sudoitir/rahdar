package io.github.sudoitir.rahdar.kernel.plugin.internal.validation;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.plugin.support.PluginJarBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;

/** Plugins built for another release: their classes name what this one may not have. */
class ApiLinkChecksTest {

    private static final String PACKAGE = "com.acme.acme_link";
    private static final ClassDesc OWN = ClassDesc.of(PACKAGE, "Old");
    private static final ClassDesc SOURCE =
            ClassDesc.of("io.github.sudoitir.rahdar.platform.scrape.PluginMetricSource");
    private static final MethodTypeDesc TEXT = MethodTypeDesc.of(ConstantDescs.CD_String);

    @Test
    void aPluginThatFitsHasNothingToReport() throws Exception {
        assertThat(check(new PluginJarBuilder("acme-link").source(PACKAGE + ".Edits", """
                package com.acme.acme_link;
                import io.github.sudoitir.rahdar.platform.scrape.MetricTarget;
                import io.github.sudoitir.rahdar.platform.scrape.PluginMetricSource;
                import java.util.Map;
                import java.util.UUID;
                import java.util.function.Supplier;
                public class Edits implements PluginMetricSource {
                    interface Named { String name(); }
                    enum Kind implements Named { ONE }
                    @Override public String metric() { return Kind.ONE.name(); }
                    @Override public Map<String, Double> sample(MetricTarget target) {
                        Supplier<MetricTarget> same = () -> new MetricTarget.Installation();
                        return target.equals(same.get()) ? Map.of() : PluginMetricSource.super.sample(target);
                    }
                }
                """)))
                .isEmpty();
    }

    /** What the release before asked for and offered: one method per metric, sampled by cluster id. */
    @Test
    void aSourceWrittenForTheReleaseBeforeStillFits() throws Exception {
        assertThat(check(new PluginJarBuilder("acme-link").source(PACKAGE + ".Edits", """
                package com.acme.acme_link;
                import io.github.sudoitir.rahdar.platform.scrape.PluginMetricSource;
                import java.util.Map;
                import java.util.UUID;
                public class Edits implements PluginMetricSource {
                    @Override public String metric() { return "acme-link:edits"; }
                    @Override public Map<String, Double> sample(UUID clusterId) { return Map.of("a", 1.0); }
                }
                """)))
                .isEmpty();
    }

    @Test
    void aMethodThatIsGoneIsNamed() throws Exception {
        assertThat(check(old(code -> code.aconst_null()
                        .iconst_0()
                        .invokeinterface(
                                SOURCE, "unit", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_int))
                        .areturn())))
                .singleElement()
                .satisfies(v -> {
                    assertThat(v.code()).isEqualTo("api-missing");
                    assertThat(v.severity()).isEqualTo(Violation.Severity.ERROR);
                    assertThat(v.message()).contains("PluginMetricSource.unit(int)");
                });
    }

    @Test
    void aTypeThatIsGoneIsNamedOnce() throws Exception {
        ClassDesc gone = ClassDesc.of("io.github.sudoitir.rahdar.platform.scrape.Gone");
        assertThat(check(old(code -> code.invokestatic(gone, "name", TEXT).areturn())))
                .singleElement()
                .satisfies(v -> assertThat(v.message()).contains("lacks: Gone."));
    }

    @Test
    void aMethodThatHasToBeImplementedNowIsNamed() throws Exception {
        byte[] lacking =
                ClassFile.of().build(OWN, c -> c.withInterfaceSymbols(SOURCE).withFlags(ClassFile.ACC_PUBLIC));
        assertThat(check(entry(lacking)))
                .singleElement()
                .satisfies(v -> assertThat(v.message()).contains("Old implementing PluginMetricSource.metric()"));
    }

    @Test
    void aLambdaForAMethodThatChangedIsNamed() throws Exception {
        var bootstrap = MethodHandleDesc.ofMethod(
                DirectMethodHandleDesc.Kind.STATIC,
                ClassDesc.of("java.lang.invoke.LambdaMetafactory"),
                "metafactory",
                MethodTypeDesc.of(
                        ConstantDescs.CD_CallSite,
                        ConstantDescs.CD_MethodHandles_Lookup,
                        ConstantDescs.CD_String,
                        ConstantDescs.CD_MethodType,
                        ConstantDescs.CD_MethodType,
                        ConstantDescs.CD_MethodHandle,
                        ConstantDescs.CD_MethodType));
        // The method it implements takes an int, and the one here takes nothing.
        MethodTypeDesc before = MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_int);
        var body = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC, OWN, "call", before);
        assertThat(check(old(code -> code.invokedynamic(DynamicCallSiteDesc.of(
                                bootstrap, "metric", MethodTypeDesc.of(SOURCE), before, body, before))
                        .pop()
                        .aconst_null()
                        .areturn())))
                .singleElement()
                .satisfies(v -> assertThat(v.message()).contains("a lambda implementing PluginMetricSource.metric()"));
    }

    @Test
    void aClassThatIsAnInterfaceNowIsNamed() throws Exception {
        assertThat(check(old(code ->
                        code.aconst_null().invokevirtual(SOURCE, "metric", TEXT).areturn())))
                .singleElement()
                .satisfies(v -> assertThat(v.message()).contains("PluginMetricSource as a class"));
    }

    /** Java 16 and older wrote strictfp as a bit that has no name any more. */
    @Test
    void anOldModifierIsRead() throws Exception {
        assertThat(check(entry(ClassFile.of()
                        .build(
                                OWN,
                                c -> c.withVersion(ClassFile.JAVA_11_VERSION, 0)
                                        .withFlags(ClassFile.ACC_PUBLIC)
                                        .withMethodBody(
                                                "call",
                                                TEXT,
                                                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | 0x0800,
                                                code -> code.aconst_null().areturn())))))
                .isEmpty();
    }

    /** The compiler guards its table for a switch over an enum against a constant that is gone. */
    @Test
    void aSwitchOverAConstantThatIsGoneStillFits() throws Exception {
        ClassDesc unit = ClassDesc.of("io.github.sudoitir.rahdar.kernel.plugin.PermissionScope");
        assertThat(check(entry(ClassFile.of()
                        .build(
                                OWN,
                                c -> c.withFlags(ClassFile.ACC_SYNTHETIC)
                                        .withField(
                                                "$SwitchMap$scope",
                                                ConstantDescs.CD_int.arrayType(),
                                                ClassFile.ACC_STATIC)
                                        .withMethodBody(
                                                "call",
                                                MethodTypeDesc.of(ConstantDescs.CD_void),
                                                ClassFile.ACC_STATIC,
                                                code -> code.getstatic(unit, "GONE", unit)
                                                        .pop()
                                                        .return_())))))
                .extracting(Violation::code)
                .doesNotContain("api-missing");
    }

    @Test
    void aTypeOutsideTheApiIsAWarning() throws Exception {
        assertThat(check(new PluginJarBuilder("acme-link").source(PACKAGE + ".Reach", """
                package com.acme.acme_link;
                import io.github.sudoitir.rahdar.platform.scrape.MetricSampleWriter;
                public class Reach { Object writer(MetricSampleWriter writer) { return writer; } }
                """)))
                .singleElement()
                .satisfies(v -> {
                    assertThat(v.code()).isEqualTo("api-internal");
                    assertThat(v.severity()).isEqualTo(Violation.Severity.WARNING);
                    assertThat(v.message()).contains("MetricSampleWriter");
                });
    }

    private static PluginJarBuilder old(Consumer<CodeBuilder> body) {
        return entry(ClassFile.of()
                .build(
                        OWN,
                        c -> c.withFlags(ClassFile.ACC_PUBLIC)
                                .withMethodBody(
                                        "call", TEXT, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, body::accept)));
    }

    private static PluginJarBuilder entry(byte[] type) {
        return new PluginJarBuilder("acme-link").entry(PACKAGE.replace('.', '/') + "/Old.class", type);
    }

    private static List<Violation> check(PluginJarBuilder plugin) throws Exception {
        List<Violation> violations = new ArrayList<>();
        try (JarFile jar = new JarFile(plugin.build().toFile())) {
            ApiCompatibility.link(jar, jar.stream().map(JarEntry::getName).toList(), violations);
        }
        return violations;
    }
}
