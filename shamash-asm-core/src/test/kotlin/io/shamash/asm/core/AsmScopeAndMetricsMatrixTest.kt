/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core

import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.asm.core.config.ConfigValidation
import io.shamash.asm.core.config.ProjectLayout
import io.shamash.asm.core.config.ValidationError
import io.shamash.asm.core.config.ValidationSeverity
import io.shamash.asm.core.config.schema.v1.model.BytecodeConfig
import io.shamash.asm.core.config.schema.v1.model.GlobSet
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleKey
import io.shamash.asm.core.config.schema.v1.model.RuleScope
import io.shamash.asm.core.config.schema.v1.model.ScanScope
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.engine.EngineError
import io.shamash.asm.core.engine.rules.DefaultRuleRegistry
import io.shamash.asm.core.engine.rules.Rule
import io.shamash.asm.core.engine.rules.arch.AllowedRoleDependenciesRule
import io.shamash.asm.core.engine.rules.arch.ForbiddenPackagesRule
import io.shamash.asm.core.engine.rules.arch.ForbiddenRoleDependenciesRule
import io.shamash.asm.core.engine.rules.metrics.MaxFanInRule
import io.shamash.asm.core.engine.rules.metrics.MaxFanOutRule
import io.shamash.asm.core.engine.rules.metrics.MaxFieldsPerClassRule
import io.shamash.asm.core.engine.rules.metrics.MaxMethodsPerClassRule
import io.shamash.asm.core.engine.rules.metrics.MaxPackageSpreadRule
import io.shamash.asm.core.facts.FactExtractor
import io.shamash.asm.core.facts.bytecode.BytecodeUnit
import io.shamash.asm.core.facts.model.ClassFact
import io.shamash.asm.core.facts.model.DependencyEdge
import io.shamash.asm.core.facts.model.DependencyKind
import io.shamash.asm.core.facts.model.OriginKind
import io.shamash.asm.core.facts.model.SourceLocation
import io.shamash.asm.core.facts.model.TypeRef
import io.shamash.asm.core.facts.query.FactIndex
import io.shamash.asm.core.scan.RunOverrides
import io.shamash.asm.core.scan.ScanError
import io.shamash.asm.core.scan.ScanOptions
import io.shamash.asm.core.scan.ScanOverrides
import io.shamash.asm.core.scan.ScanResult
import io.shamash.asm.core.scan.ShamashAsmScanRunner
import io.shamash.asm.core.scan.bytecode.BytecodeScanner
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AsmScopeAndMetricsMatrixTest {
    @Test
    fun memberLimitsDistinguishNoMembersFromUnclassifiedAndScopedOwners() {
        val facts = FactExtractor.extractAll(sequenceOf(unit("demo/Owner", true), unit("demo/Empty"))).facts
        assertEquals(2, facts.methods.size)
        assertEquals(2, facts.fields.size)
        for ((evaluator, key) in listOf(MaxFieldsPerClassRule() to "maxFields", MaxMethodsPerClassRule() to "maxMethods")) {
            val base = rule(evaluator, mapOf(key to 0))
            for (examples in listOf<Any?>(0, 1, 2, -1, "bad", null)) {
                val definition = base.copy(params = mapOf(key to 0, "examples" to examples))
                val finding = evaluator.evaluate(facts, definition, config()).single()
                assertEquals("demo.Owner", finding.classFqn)
                assertEquals("2", finding.data["count"])
                assertEquals("", finding.data["roleId"])
                assertEquals(examples == 1, finding.data["examplesTruncated"] == "true")
                assertEquals(examples != 0 && examples != -1, finding.data.containsKey("examples"))
            }
            assertTrue(evaluator.evaluate(facts.copy(methods = emptyList(), fields = emptyList()), base, config()).isEmpty())
            assertTrue(evaluator.evaluate(facts.copy(classes = emptyList()), base, config()).isEmpty())
            assertTrue(evaluator.evaluate(facts, base.copy(roles = listOf("missing")), config()).isEmpty())
            assertTrue(evaluator.evaluate(facts, base.copy(params = emptyMap()), config()).isEmpty())
        }
    }

    @Test
    fun fanMetricsUseDocumentedGranularityAndMalformedOptionalFallbacks() {
        val facts = graph(listOf("a/A", "b/B"), listOf("a/A" to "b/B", "b/B" to "a/A"))
        for (evaluator in listOf(MaxFanInRule(), MaxFanOutRule())) {
            val base = rule(evaluator, mapOf("max" to 0))
            for ((input, expected) in listOf("class" to "class", "module" to "module", "unknown" to "package", " " to "package")) {
                val params = mapOf("max" to 0, "granularity" to input, "includeExternal" to "bad")
                val findings = evaluator.evaluate(facts, base.copy(params = params), config())
                assertEquals(if (expected == "class") listOf("a.A", "b.B") else listOf("a", "b"), findings.map { it.data["node"] })
                assertEquals(listOf("a.A", "b.B"), findings.map { it.classFqn })
                for (finding in findings) {
                    assertEquals(expected, finding.data["granularity"])
                    assertEquals("false", finding.data["includeExternal"])
                    assertEquals("1", finding.data["count"])
                    assertEquals("0", finding.data["max"])
                    assertTrue(finding.message.endsWith("for $expected '${finding.data["node"]}'."), finding.message)
                }
            }
        }
    }

    @Test
    fun packageSpreadReportsEachPackageAndHandlesOptionalParameters() {
        val facts = graph(listOf("a/A", "b/B"), listOf("a/A" to "b/B", "b/B" to "a/A"))
        val evaluator = MaxPackageSpreadRule()
        val cfg = config()
        val base = rule(evaluator, mapOf("max" to 0))
        val findings = evaluator.evaluate(facts, base, cfg)
        assertEquals(
            listOf("Package spread (1) exceeds max (0) for package 'a'.", "Package spread (1) exceeds max (0) for package 'b'."),
            findings.map { it.message },
        )
        assertEquals(listOf("a.A", "b.B"), findings.map { it.classFqn })
        assertEquals(listOf("a/A.class", "b/B.class"), findings.map { it.filePath })
        for (finding in findings) {
            assertEquals(
                mapOf("includeExternal" to "false", "includeSelf" to "false", "count" to "1", "max" to "0"),
                finding.data - "node",
            )
        }
        val malformed = base.copy(params = base.params + mapOf("includeSelf" to "bad", "includeExternal" to "bad"))
        assertEquals(findings, evaluator.evaluate(facts, malformed, cfg))
        assertTrue(evaluator.evaluate(facts, base.copy(params = mapOf("max" to 1)), cfg).isEmpty())
        assertTrue(evaluator.evaluate(facts, base.copy(params = mapOf("max" to 2)), cfg).isEmpty())
        assertTrue(evaluator.evaluate(facts, base.copy(params = emptyMap()), cfg).isEmpty())
        assertTrue(evaluator.evaluate(facts, base.copy(params = mapOf("max" to -1)), cfg).isEmpty())
        assertTrue(evaluator.evaluate(facts.copy(edges = emptyList()), base, cfg).isEmpty())
    }

    @Test
    fun packageSpreadCountsExternalAndSamePackageTargetsOnlyWhenRequested() {
        val facts =
            graph(
                listOf("a/A", "a/B", "b/C"),
                listOf("a/A" to "a/B", "a/A" to "b/C", "a/A" to "outside/D", "outside/E" to "b/C"),
            )
        val evaluator = MaxPackageSpreadRule()
        for (self in listOf(false, true)) {
            for (external in listOf(false, true)) {
                val params = mapOf("max" to 0, "includeSelf" to self, "includeExternal" to external)
                val finding = evaluator.evaluate(facts, rule(evaluator, params), config()).single()
                assertEquals("a", finding.data["node"])
                assertEquals((1 + (if (self) 1 else 0) + (if (external) 1 else 0)).toString(), finding.data["count"])
                assertEquals(self.toString(), finding.data["includeSelf"])
                assertEquals(external.toString(), finding.data["includeExternal"])
                assertEquals("a.A", finding.classFqn)
            }
        }
        val empty = facts.copy(classes = emptyList())
        assertTrue(evaluator.evaluate(empty, rule(evaluator, mapOf("max" to 0)), config()).isEmpty())
    }

    @Test
    fun roleRestrictionsIgnoreMissingEndpointsAndCapUniqueEvidence() {
        val names = (0..12).map { "client/C" + it.toString().padStart(2, '0') }
        val pairs = names.map { it to "store/Repository" }
        val facts =
            graph(
                names + listOf("store/Repository", "other/Unclassified"),
                pairs + pairs +
                    listOf(
                        "absent/Client" to "store/Repository",
                        "other/Unclassified" to "store/Repository",
                        "client/C00" to "other/Unclassified",
                        "client/C00" to "client/C01",
                    ),
            ).copy(
                classToRole =
                    names.associate { it.replace('/', '.') to "client" } +
                        mapOf(
                            "store.Repository" to "store",
                            "absent.Client" to "client",
                        ),
            )
        val forbidden = ForbiddenRoleDependenciesRule()
        val allowed = AllowedRoleDependenciesRule()
        for ((evaluator, params) in listOf(
            forbidden to mapOf("forbidden" to mapOf("client" to listOf("store"))),
            allowed to mapOf("allow" to listOf("client -> another")),
        )) {
            val base = rule(evaluator, params)
            val results = evaluator.evaluate(facts, base, config())
            assertEquals(names.map { it.replace('/', '.') }, results.map { it.classFqn })
            for (result in results) {
                assertEquals("store.Repository", result.data["dependency"])
                assertNull(result.data["examples"])
                assertEquals("${result.classFqn?.replace('.', '/')}.class", result.filePath)
            }
            val restricted = base.copy(scope = RuleScope(null, null, null, null, listOf("**/C12.class"), null))
            val onlyLast = evaluator.evaluate(facts, restricted, config()).single()
            assertEquals("client.C12" to "store.Repository", onlyLast.classFqn to onlyLast.data["dependency"])
            assertTrue(evaluator.evaluate(facts, base.copy(roles = listOf("store")), config()).isEmpty())
            assertEquals(results, evaluator.evaluate(facts.copy(edges = facts.edges.reversed()), base, config()))

            val stores = (0..12).map { "store/S" + it.toString().padStart(2, '0') }
            val calls = stores.reversed().map { "client/C00" to it }
            val wide =
                graph(listOf("client/C00") + stores, calls + calls)
                    .copy(classToRole = mapOf("client.C00" to "client") + stores.associate { it.replace('/', '.') to "store" })
            val perStore = evaluator.evaluate(wide, base, config())
            assertEquals(stores.map { "client.C00" to it.replace('/', '.') }, perStore.map { it.classFqn to it.data["dependency"] })
        }
        assertTrue(allowed.evaluate(facts, rule(allowed, mapOf("allow" to listOf("->store", "client->"))), config()).isEmpty())
        assertTrue(allowed.evaluate(facts, rule(allowed, mapOf("allow" to listOf("client->store"))), config()).isEmpty())
    }

    @Test
    fun defaultPackageFindingAndCanonicalRuleIdsRetainMeaning() {
        val evaluator = ForbiddenPackagesRule()
        val facts = graph(listOf("Owner", "demo/Peer"), emptyList())
        val base = rule(evaluator, mapOf("forbidPackages" to listOf("^$")))
        val finding = evaluator.evaluate(facts, base, config()).single()
        assertEquals("Owner", finding.classFqn)
        assertTrue(finding.message.contains("<default>"))
        assertEquals("", finding.data["roleId"])
        assertTrue(evaluator.evaluate(facts, base.copy(params = emptyMap()), config()).isEmpty())
        assertTrue(evaluator.evaluate(facts, base.copy(params = mapOf("forbidPackages" to listOf(" "))), config()).isEmpty())
        assertEquals("arch.rule", RuleKey(" arch ", " rule ", " ").canonicalId())
        assertEquals("arch.rule.owner", RuleKey("arch", "rule", " owner ").canonicalId())
    }

    @Test
    fun errorFactoriesRetainCauseAndDetailsWithoutInventingExceptions() {
        val details = mapOf("path" to "fixture")
        val cause = IllegalStateException("unavailable")
        val factories =
            listOf<(Throwable?) -> EngineError>(
                { EngineError.factsExtractionFailed("failure", details, it) },
                { EngineError.ruleExecutionFailed("fixture.rule", "failure", details, it) },
                { EngineError.internal("failure", details, it) },
                { EngineError.configInvalid("failure", details, it) },
                { EngineError.exportFailed("failure", details, it) },
                { EngineError.baselineFailed("failure", details, it) },
            )
        for (factory in factories) {
            val absent = factory(null)
            val present = factory(cause)
            assertNull(absent.cause)
            assertEquals(absent, present.copy(cause = null))
            assertEquals("fixture", present.details["path"])
            val actual = assertNotNull(present.cause)
            assertEquals("java.lang.IllegalStateException", actual.type)
            assertEquals("unavailable", actual.message)
            assertTrue(actual.stack.orEmpty().contains("unavailable"))
        }
        assertEquals("java.lang.IllegalStateException", ScanError.of(ScanError.Phase.ENGINE, "failure", t = cause).throwableClass)
        assertNull(ScanError.of(ScanError.Phase.ENGINE, "failure").throwableClass)
    }

    @Test
    fun registryDoesNotPublishBlankIdsEvenWhenOverridesAreEnabled() {
        val extra =
            object : Rule {
                override val id = " "

                override fun evaluate(
                    facts: FactIndex,
                    rule: RuleDef,
                    config: ShamashAsmConfigV1,
                ): List<Finding> = emptyList()
            }
        for (override in listOf(false, true)) {
            val registry = DefaultRuleRegistry.create(listOf(extra), overrideBuiltins = override)
            assertEquals(DefaultRuleRegistry.builtins().map { it.id }.sorted(), registry.all().map { it.id })
            assertNull(registry.byId(" "))
        }
        assertEquals(DefaultRuleRegistry.builtins().size, DefaultRuleRegistry.create(overrideBuiltins = true).all().size)
    }

    @Test
    fun scanResultFlagsDistinguishWarningsErrorsAndMissingEngine() {
        val result = ScanResult(ScanOptions(Path.of(".")))
        val warning = ValidationError("fixture", "warning", ValidationSeverity.WARNING)
        val error = warning.copy(severity = ValidationSeverity.ERROR)
        assertFalse(result.hasEngineResult)
        assertFalse(result.isSuccess)
        assertFalse(result.hasConfigWarnings)
        assertTrue(result.copy(configErrors = listOf(error, warning)).hasConfigWarnings)
        assertFalse(result.copy(configErrors = listOf(error)).hasConfigWarnings)
        assertFalse(result.copy(configErrors = listOf(warning)).hasConfigErrors)
        assertTrue(result.copy(configErrors = listOf(warning, error)).hasConfigErrors)
        assertEquals("project", ScanOptions(Path.of(".").toAbsolutePath().root).projectName)
    }

    @Test
    fun externalJarScopeNeverReadsExcludedOrMetadataOnlyArchives() =
        withProject { root ->
            val project = Files.createDirectories(root.resolve("project"))
            val external = Files.createDirectories(root.resolve("external"))
            val output = Files.createDirectories(project.resolve("classes"))
            Files.write(output.resolve("Local.class"), unit("local/Local").bytes)
            val jar = external.resolve("dependency.jar")
            JarOutputStream(Files.newOutputStream(jar)).use {
                it.putNextEntry(JarEntry("external/Peer.class"))
                it.write(unit("external/Peer").bytes)
                it.closeEntry()
            }
            Files.write(external.resolve("ignored.data"), byteArrayOf(1))
            val layout =
                BytecodeConfig(
                    listOf(".", external.toString()),
                    GlobSet(listOf("**/classes"), emptyList()),
                    GlobSet(listOf("**/*.jar"), emptyList()),
                )
            val scan = config().project.scan
            for (scope in ScanScope.entries) {
                val result = BytecodeScanner().scan(project, layout, scan.copy(scope = scope))
                assertTrue(result.errors.isEmpty(), result.errors.toString())
                assertEquals(if (scope == ScanScope.ALL_SOURCES) 2 else 1, result.units.size)
                assertEquals(if (scope == ScanScope.PROJECT_ONLY) 1 else 2, result.origins.size)
            }
        }

    @Test
    fun scanOverridesReportIndividualChangesWithoutRewritingConfiguration() =
        withProject { root ->
            val cfg = Files.writeString(root.resolve("config.yml"), yaml())
            val output = Files.createDirectories(root.resolve("build/classes/java/main"))
            Files.write(output.resolve("Owner.class"), unit("demo/Owner").bytes)
            val scan = config().project.scan
            val cases =
                listOf(
                    ScanOverrides(scope = ScanScope.entries.first { it != scan.scope }),
                    ScanOverrides(followSymlinks = !scan.followSymlinks),
                    ScanOverrides(maxClasses = 100),
                    ScanOverrides(maxJarBytes = 100000),
                    ScanOverrides(maxClassBytes = 100000),
                )
            for (override in cases) {
                val result = ShamashAsmScanRunner().run(ScanOptions(root, configPath = cfg), RunOverrides(scan = override))
                assertTrue(result.isSuccess, result.toString())
                assertEquals(override, result.appliedOverrides?.scan)
                assertEquals(yaml(), Files.readString(cfg))
            }
        }

    private fun rule(
        evaluator: Rule,
        params: Map<String, Any?>,
    ): RuleDef =
        RuleDef(
            evaluator.id.substringBefore('.'),
            evaluator.id.substringAfter('.'),
            null,
            true,
            FindingSeverity.ERROR,
            null,
            params,
        )

    private fun graph(
        names: List<String>,
        pairs: List<Pair<String, String>>,
    ): FactIndex {
        val classes =
            names.map {
                ClassFact(TypeRef.fromInternalName(it), Opcodes.ACC_PUBLIC, null, emptySet(), emptySet(), false, loc(it))
            }
        val edges =
            pairs.map { (a, b) ->
                DependencyEdge(TypeRef.fromInternalName(a), TypeRef.fromInternalName(b), DependencyKind.METHOD_CALL, loc(a))
            }
        return FactIndex.empty().copy(classes = classes, edges = edges)
    }

    private fun loc(name: String) = SourceLocation(OriginKind.DIR_CLASS, "$name.class")

    private fun unit(
        name: String,
        members: Boolean = false,
    ): BytecodeUnit {
        val writer = ClassWriter(0)
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC or Opcodes.ACC_ABSTRACT, name, null, "java/lang/Object", null)
        if (members) {
            for (member in listOf("first", "second")) {
                writer.visitField(Opcodes.ACC_PUBLIC, member, "I", null, null).visitEnd()
                writer.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_ABSTRACT, member, "()V", null, null).visitEnd()
            }
        }
        writer.visitEnd()
        return BytecodeUnit(writer.toByteArray(), loc(name), "$name.class")
    }

    private fun yaml(): String =
        requireNotNull(ProjectLayout::class.java.getResourceAsStream(ProjectLayout.STARTER_YML))
            .reader()
            .use { it.readText() }

    private fun config() = requireNotNull(ConfigValidation.loadAndValidateV1(yaml().reader()).config)

    private fun withProject(action: (Path) -> Unit) {
        val root = Files.createTempDirectory("shamash-boundaries")
        try {
            action(root)
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
