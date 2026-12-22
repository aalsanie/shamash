/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.rules

import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.artifacts.params.ParamError
import io.shamash.asm.core.config.ConfigValidation
import io.shamash.asm.core.config.SchemaResources
import io.shamash.asm.core.config.schema.v1.model.Granularity
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleScope
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.config.validation.v1.specs.ApiMaxPublicTypesSpec
import io.shamash.asm.core.engine.rules.api.MaxPublicTypesRule
import io.shamash.asm.core.engine.rules.graph.MaxCyclesRule
import io.shamash.asm.core.engine.rules.graph.MaxDependencyDensityRule
import io.shamash.asm.core.engine.rules.graph.MaxEdgeCountRule
import io.shamash.asm.core.engine.rules.graph.NoCyclesRule
import io.shamash.asm.core.engine.rules.metrics.MaxFanInRule
import io.shamash.asm.core.engine.rules.metrics.MaxFanOutRule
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
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GraphAndTypeScopeTest {
    @Test
    fun `graph rules use configured granularity even when summaries are disabled`() {
        val facts = graph(listOf("a.A" to "a.B", "a.B" to "a.A"))
        val classConfig = configWithGraphs(Granularity.CLASS)
        val packageConfig = configWithGraphs(Granularity.PACKAGE)
        val rules =
            listOf(
                NoCyclesRule() to rule("graph", "noCycles", emptyMap()),
                MaxCyclesRule() to rule("graph", "maxCycles", mapOf("maxCycles" to 0)),
                MaxEdgeCountRule() to rule("graph", "maxEdgeCount", mapOf("maxEdges" to 0)),
                MaxDependencyDensityRule() to rule("graph", "maxDependencyDensity", mapOf("maxDensity" to 0.0)),
            )
        for ((evaluator, definition) in rules) {
            assertTrue(evaluator.evaluate(facts, definition, classConfig).isNotEmpty(), evaluator.id)
            assertTrue(evaluator.evaluate(facts, definition, packageConfig).isEmpty(), evaluator.id)
        }
    }

    @Test
    fun `external buckets are governed by graph settings`() {
        val facts = graph(listOf("a.A" to "external.B"))
        val off = configWithGraphs(Granularity.CLASS, includeExternalBuckets = false)
        val on = configWithGraphs(Granularity.CLASS, includeExternalBuckets = true)
        val rules =
            listOf(
                MaxEdgeCountRule() to rule("graph", "maxEdgeCount", mapOf("maxEdges" to 0)),
                MaxDependencyDensityRule() to rule("graph", "maxDependencyDensity", mapOf("maxDensity" to 0.0)),
            )
        for ((evaluator, definition) in rules) {
            assertTrue(evaluator.evaluate(facts, definition, off).isEmpty(), evaluator.id)
            assertEquals(1, evaluator.evaluate(facts, definition, on).size, evaluator.id)
        }
    }

    @Test
    fun `maximum cycles counts cyclic components and is order invariant`() {
        val facts = graph(listOf("a.A" to "b.B", "b.B" to "a.A", "c.C" to "d.D", "d.D" to "c.C"))
        val config = configWithGraphs(Granularity.CLASS)
        val definition = rule("graph", "maxCycles", mapOf("maxCycles" to 1))
        val actual = MaxCyclesRule().evaluate(facts, definition, config).single()
        assertEquals("2", actual.data["count"])
        assertEquals(
            actual,
            MaxCyclesRule()
                .evaluate(
                    facts.copy(classes = facts.classes.reversed(), edges = facts.edges.reversed()),
                    definition,
                    config,
                ).single(),
        )
        assertTrue(MaxCyclesRule().evaluate(facts, definition.copy(params = mapOf("maxCycles" to 2)), config).isEmpty())
    }

    @Test
    fun `public type switches use JVM metadata and preserve legal dollar names`() {
        val outer = "sample/Outer"
        val nested = outer + "$" + "Nested"
        val local = outer + "$" + "1Local"
        val dollar = "sample/Top" + "$" + "Dollar"
        val units =
            listOf(
                bytecode(outer, Opcodes.ACC_PUBLIC),
                bytecode(nested, Opcodes.ACC_PUBLIC, outer, "Nested"),
                bytecode(local, Opcodes.ACC_PUBLIC, outer, "Local", localClass = true),
                bytecode(dollar, Opcodes.ACC_PUBLIC),
                bytecode("sample/Contract", Opcodes.ACC_PUBLIC or Opcodes.ACC_INTERFACE or Opcodes.ACC_ABSTRACT),
                bytecode("sample/Kind", Opcodes.ACC_PUBLIC or Opcodes.ACC_ENUM),
                bytecode(
                    "sample/Tagged",
                    Opcodes.ACC_PUBLIC or Opcodes.ACC_ANNOTATION or Opcodes.ACC_INTERFACE or Opcodes.ACC_ABSTRACT,
                ),
            )
        val extraction = FactExtractor.extractAll(units.asSequence())
        assertTrue(extraction.errors.isEmpty(), extraction.errors.toString())
        val facts = extraction.facts
        assertEquals(7, facts.classes.size)
        assertTrue(facts.classes.single { it.type.internalName == nested }.isNestedType)
        assertTrue(facts.classes.single { it.type.internalName == local }.isNestedType)
        assertFalse(facts.classes.single { it.type.internalName == dollar }.isNestedType)

        val orphan =
            FactExtractor.extractResult(
                bytecode("sample/Orphan" + "$" + "Nested", Opcodes.ACC_PUBLIC, inner = "Nested"),
            )
        assertTrue(orphan.errors.isEmpty(), orphan.errors.toString())
        assertTrue(
            orphan.facts.classes
                .single()
                .isNestedType,
        )

        val spec = ApiMaxPublicTypesSpec()
        val checks =
            listOf(
                emptyMap<String, Any?>() to 7,
                mapOf("includeNested" to false) to 5,
                mapOf("includeInterfaces" to false) to 6,
                mapOf("includeEnums" to false) to 6,
                mapOf("includeAnnotations" to false) to 6,
                mapOf(
                    "includeNested" to false,
                    "includeInterfaces" to false,
                    "includeEnums" to false,
                    "includeAnnotations" to false,
                ) to 2,
            )
        for ((options, count) in checks) {
            val definition = rule("api", "maxPublicTypes", options + ("max" to 0))
            assertTrue(spec.validate("rules[0]", definition, config()).isEmpty(), options.toString())
            val finding = MaxPublicTypesRule().evaluate(facts, definition, config()).single()
            assertEquals(count.toString(), finding.data["count"], options.toString())
            assertTrue(
                MaxPublicTypesRule()
                    .evaluate(
                        facts,
                        definition.copy(params = options + ("max" to count)),
                        config(),
                    ).isEmpty(),
                options.toString(),
            )
        }

        val invalidOptions =
            listOf(
                mapOf("max" to 0, "includeNested" to "maybe"),
                mapOf("max" to 0, "includeInterfaces" to "maybe"),
                mapOf("max" to 0, "includeEnums" to "maybe"),
                mapOf("max" to 0, "includeAnnotations" to "maybe"),
                mapOf("max" to 0, "extra" to true),
                mapOf("max" to -1),
                mapOf("max" to "not-a-number"),
                emptyMap(),
            )
        for (invalid in invalidOptions) {
            val definition = rule("api", "maxPublicTypes", invalid)
            assertTrue(spec.validate("rules[0]", definition, config()).isNotEmpty())
            assertFailsWith<ParamError> {
                MaxPublicTypesRule().evaluate(facts, definition, config())
            }
        }
    }

    @Test
    fun couplingMetricsRespectGranularityLimitsAndExternalBuckets() {
        val facts = graph(listOf("a.A" to "b.B", "a.A" to "a.C", "a.A" to "outside.X", "b.B" to "a.A", "a.C" to "a.A"))
        val cfg = config()
        for (evaluator in listOf(MaxFanInRule(), MaxFanOutRule())) {
            val base = rule("metrics", evaluator.id.substringAfter('.'), mapOf("max" to 0))
            val metric = if (evaluator is MaxFanOutRule) "Fan-out" else "Fan-in"
            val defaults = evaluator.evaluate(facts, base, cfg)
            assertEquals(
                listOf("$metric (1) exceeds max (0) for package 'a'.", "$metric (1) exceeds max (0) for package 'b'."),
                defaults.map { it.message },
            )
            assertEquals(listOf("a.A", "b.B"), defaults.map { it.classFqn })
            assertEquals(listOf("classes/a/A.class", "classes/b/B.class"), defaults.map { it.filePath })
            if (evaluator is MaxFanOutRule) assertEquals(listOf("b", "a"), defaults.map { it.data["examples"] })
            for (finding in defaults) {
                assertEquals(
                    mapOf("granularity" to "package", "includeExternal" to "false", "count" to "1", "max" to "0"),
                    finding.data - "node" - "examples",
                )
            }
            for (value in listOf("package", "", "unknown", 5, null)) {
                val definition = base.copy(params = base.params + ("granularity" to value))
                assertEquals(defaults, evaluator.evaluate(facts, definition, cfg))
            }
            val module = evaluator.evaluate(facts, base.copy(params = base.params + ("granularity" to " MODULE ")), cfg)
            assertEquals(listOf("module" to "a", "module" to "b"), module.map { it.data["granularity"] to it.data["node"] })
            assertEquals("$metric (1) exceeds max (0) for module 'a'.", module.first().message)
            val perClass = base.copy(params = mapOf("max" to 0, "granularity" to "class", "includeExternal" to true))
            val findings = evaluator.evaluate(facts, perClass, cfg)
            assertTrue(findings.all { it.data["includeExternal"] == "true" && it.data["granularity"] == "class" })
            if (evaluator is MaxFanOutRule) {
                assertEquals(listOf("a.A" to "3", "a.C" to "1", "b.B" to "1"), findings.map { it.data["node"] to it.data["count"] })
                assertEquals(listOf("a.A", "a.C", "b.B"), findings.map { it.classFqn })
                assertEquals("Fan-out (3) exceeds max (0) for class 'a.A'.", findings.first().message)
            } else {
                assertEquals(
                    listOf("a.A" to "2", "__external__:outside" to "1", "a.C" to "1", "b.B" to "1"),
                    findings.map { it.data["node"] to it.data["count"] },
                )
                assertEquals(listOf("a.A", "a.A", "a.C", "b.B"), findings.map { it.classFqn })
                assertEquals("Fan-in (1) exceeds max (0) for package 'outside' outside the scanned classes.", findings[1].message)
            }
            assertTrue(evaluator.evaluate(facts, base.copy(params = mapOf("max" to 10)), cfg).isEmpty())
            for (bad in listOf(emptyMap(), mapOf("max" to -1), mapOf("max" to "bad"))) {
                assertTrue(evaluator.evaluate(facts, base.copy(params = bad), cfg).isEmpty())
            }
        }
    }

    @Test
    fun couplingFindingsAreAttachedToAClassOfTheirOwnPackage() {
        val facts =
            graph(listOf("app.web.Zeta" to "app.core.Service", "app.web.Alpha" to "app.core.Service", "Main" to "app.web.Alpha"))
                .let { it.copy(classes = it.classes + clazz("app.core.Service")) }
        val cfg = config()
        val fanOut = rule("metrics", "maxFanOut", mapOf("max" to 0))
        val fanIn = rule("metrics", "maxFanIn", mapOf("max" to 0))

        val outgoing = MaxFanOutRule().evaluate(facts, fanOut, cfg)
        assertEquals(listOf("" to "Main", "app.web" to "app.web.Alpha"), outgoing.map { it.data["node"] to it.classFqn })
        assertEquals("Fan-out (1) exceeds max (0) for package '<default>'.", outgoing.first().message)
        assertEquals("classes/app/web/Alpha.class", outgoing.last().filePath)
        val incoming = MaxFanInRule().evaluate(facts, fanIn, cfg)
        assertEquals(
            listOf("app.core" to "app.core.Service", "app.web" to "app.web.Alpha"),
            incoming.map { it.data["node"] to it.classFqn },
        )

        val onlyZeta = RuleScope(null, null, null, null, listOf("**/Zeta.class"), null)
        assertTrue(MaxFanOutRule().evaluate(facts, fanOut.copy(scope = onlyZeta), cfg).isEmpty())
        val external = mapOf("max" to 0, "includeExternal" to true)
        val scopedOut = MaxFanOutRule().evaluate(facts, fanOut.copy(scope = onlyZeta, params = external), cfg).single()
        assertEquals("app.web" to "app.web.Zeta", scopedOut.data["node"] to scopedOut.classFqn)
        val scopedIn = MaxFanInRule().evaluate(facts, fanIn.copy(scope = onlyZeta, params = external), cfg).single()
        assertEquals("__external__:app.core" to "app.web.Zeta", scopedIn.data["node"] to scopedIn.classFqn)
        assertEquals("Fan-in (1) exceeds max (0) for package 'app.core' outside the scanned classes.", scopedIn.message)
    }

    @Test
    fun fanInOfUnscannedCodeIsAttachedToTheFirstClassThatUsesIt() {
        val facts =
            graph(
                listOf(
                    "com.acme.shop.orders.Order" to "Legacy",
                    "com.acme.shop.billing.Invoice" to "Legacy",
                    "com.acme.shop.orders.Order" to "org.lib.util.Strings",
                    "com.acme.shop.billing.Invoice" to "org.lib.text.Words",
                ),
            )
        val cfg = config()
        val perPackage = rule("metrics", "maxFanIn", mapOf("max" to 1, "includeExternal" to true))

        val finding = MaxFanInRule().evaluate(facts, perPackage, cfg).single()
        assertEquals("__external__", finding.data["node"])
        assertEquals("2", finding.data["count"])
        assertEquals("com.acme.shop.billing.Invoice", finding.classFqn)
        assertEquals("Fan-in (2) exceeds max (1) for package '<default>' outside the scanned classes.", finding.message)

        val perModule = perPackage.copy(params = perPackage.params + ("granularity" to "module"))
        val findings = MaxFanInRule().evaluate(facts, perModule, cfg)
        assertEquals(listOf("__external__", "__external__:org"), findings.map { it.data["node"] })
        assertEquals(
            listOf(
                "Fan-in (2) exceeds max (1) for module '<default>' outside the scanned classes.",
                "Fan-in (2) exceeds max (1) for module 'org' outside the scanned classes.",
            ),
            findings.map { it.message },
        )
        assertTrue(findings.all { it.classFqn == "com.acme.shop.billing.Invoice" })

        val perClass = perPackage.copy(params = mapOf("max" to 0, "includeExternal" to true, "granularity" to "class"))
        val mixed = graph(listOf("app.A" to "lib.Scanned", "app.Z" to "lib.Missing", "lib.Scanned" to "app.Z"))
        val owners = MaxFanInRule().evaluate(mixed, perClass, cfg).map { it.data["node"] to it.classFqn }
        assertEquals(listOf("__external__:lib" to "app.Z", "app.Z" to "app.Z", "lib.Scanned" to "lib.Scanned"), owners)
    }

    @Test
    fun packageSpreadCountsDistinctPackagesAndOptionalSelfEdges() {
        val facts =
            graph(
                listOf(
                    "a.A" to "b.B",
                    "a.A" to "b.B",
                    "a.A" to "a.C",
                    "a.A" to "outside.X",
                    "b.B" to "a.A",
                    "a.C" to "a.A",
                ),
            )
        val cfg = config()
        val evaluator = MaxPackageSpreadRule()
        val base = rule("metrics", "maxPackageSpread", mapOf("max" to 0))
        val defaults = evaluator.evaluate(facts, base, cfg)
        assertEquals(listOf("a" to "1", "b" to "1"), defaults.map { it.data["node"] to it.data["count"] })
        assertEquals(listOf("a.A", "b.B"), defaults.map { it.classFqn })
        val all = base.copy(params = mapOf("max" to 0, "includeSelf" to true, "includeExternal" to true))
        val expanded = evaluator.evaluate(facts, all, cfg)
        assertEquals(listOf("a" to "3", "b" to "1"), expanded.map { it.data["node"] to it.data["count"] })
        assertEquals("Package spread (3) exceeds max (0) for package 'a'.", expanded.first().message)
        assertTrue(expanded.all { it.data["includeSelf"] == "true" && it.data["includeExternal"] == "true" })
        val stricter = evaluator.evaluate(facts, all.copy(params = all.params + ("max" to 1)), cfg).single()
        assertEquals("Package spread (3) exceeds max (1) for package 'a'.", stricter.message)
        assertTrue(evaluator.evaluate(facts, base.copy(params = mapOf("max" to 1)), cfg).isEmpty())
        assertTrue(evaluator.evaluate(facts.copy(classes = emptyList()), base, cfg).isEmpty())
        assertTrue(evaluator.evaluate(facts.copy(edges = emptyList()), base, cfg).isEmpty())
        for (bad in listOf(emptyMap(), mapOf("max" to -1), mapOf("max" to "bad"))) {
            assertTrue(evaluator.evaluate(facts, base.copy(params = bad), cfg).isEmpty())
        }
    }

    private fun bytecode(
        internal: String,
        access: Int,
        outer: String? = null,
        inner: String? = null,
        localClass: Boolean = false,
    ): BytecodeUnit {
        val writer = ClassWriter(0)
        writer.visit(Opcodes.V17, access, internal, null, "java/lang/Object", null)
        if (outer != null || inner != null) writer.visitInnerClass(internal, outer, inner, access)
        if (internal.contains("Top" + "$" + "Dollar")) {
            writer.visitInnerClass("sample/Outer" + "$" + "Nested", "sample/Outer", "Nested", access)
        }
        if (localClass) writer.visitOuterClass(outer, "create", "()V")
        writer.visitEnd()
        val location = SourceLocation(OriginKind.DIR_CLASS, "classes/" + internal + ".class")
        return BytecodeUnit(writer.toByteArray(), location, location.originPath)
    }

    private fun graph(edges: List<Pair<String, String>>): FactIndex {
        val sourceNames = edges.map { it.first }.distinct()
        val classes =
            sourceNames.map { name ->
                ClassFact(
                    type(name),
                    Opcodes.ACC_PUBLIC,
                    null,
                    emptySet(),
                    emptySet(),
                    false,
                    SourceLocation(OriginKind.DIR_CLASS, "classes/" + name.replace('.', '/') + ".class"),
                )
            }
        val dependencies =
            edges.map { (from, to) ->
                DependencyEdge(
                    type(from),
                    type(to),
                    DependencyKind.METHOD_CALL,
                    classes.first { it.fqName == from }.location,
                )
            }
        return FactIndex(classes, emptyList(), emptyList(), dependencies, emptyMap(), emptyMap())
    }

    private fun type(name: String): TypeRef = TypeRef.fromInternalName(name.replace('.', '/'))

    private fun clazz(name: String): ClassFact =
        ClassFact(
            type(name),
            Opcodes.ACC_PUBLIC,
            null,
            emptySet(),
            emptySet(),
            false,
            SourceLocation(OriginKind.DIR_CLASS, "classes/" + name.replace('.', '/') + ".class"),
        )

    private fun rule(
        type: String,
        name: String,
        params: Map<String, Any?>,
    ): RuleDef = RuleDef(type, name, null, true, FindingSeverity.ERROR, null, params)

    private fun configWithGraphs(
        granularity: Granularity,
        includeExternalBuckets: Boolean = false,
    ): ShamashAsmConfigV1 {
        val config = config()
        return config.copy(
            analysis =
                config.analysis.copy(
                    graphs =
                        config.analysis.graphs.copy(
                            enabled = false,
                            granularity = granularity,
                            includeExternalBuckets = includeExternalBuckets,
                        ),
                ),
        )
    }

    private fun config(): ShamashAsmConfigV1 {
        val yaml = SchemaResources.openReferenceYaml().reader().use { it.readText() }
        return assertNotNull(ConfigValidation.loadAndValidateV1(StringReader(yaml)).config)
    }
}
