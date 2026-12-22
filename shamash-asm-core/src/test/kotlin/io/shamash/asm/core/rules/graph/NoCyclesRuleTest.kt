/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.rules.graph

import io.shamash.artifacts.baseline.BaselineCoordinator
import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.asm.core.config.ConfigValidation
import io.shamash.asm.core.config.SchemaResources
import io.shamash.asm.core.config.schema.v1.model.Granularity
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.engine.rules.RuleUtil
import io.shamash.asm.core.engine.rules.graph.NoCyclesRule
import io.shamash.asm.core.facts.model.ClassFact
import io.shamash.asm.core.facts.model.DependencyEdge
import io.shamash.asm.core.facts.model.DependencyKind
import io.shamash.asm.core.facts.model.OriginKind
import io.shamash.asm.core.facts.model.SourceLocation
import io.shamash.asm.core.facts.model.TypeRef
import io.shamash.asm.core.facts.query.FactIndex
import java.io.StringReader
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NoCyclesRuleTest {
    @Test
    fun `unrelated cycle does not invalidate an existing baseline`() {
        val config = config(Granularity.CLASS)
        val evaluator = NoCyclesRule()
        val original = evaluator.evaluate(facts(listOf("z.A" to "z.B", "z.B" to "z.A")), rule(), config)
        val expanded =
            evaluator.evaluate(
                facts(listOf("z.A" to "z.B", "z.B" to "z.A", "a.A" to "a.B", "a.B" to "a.A")),
                rule(),
                config,
            )

        assertEquals(listOf("z.A" to "z.B", "z.B" to "z.A"), original.map(::dependency))
        assertEquals(listOf("a.A" to "a.B", "a.B" to "a.A", "z.A" to "z.B", "z.B" to "z.A"), expanded.map(::dependency))

        val remaining = afterBaseline(original, expanded)
        assertEquals(listOf("a.A" to "a.B", "a.B" to "a.A"), remaining.map(::dependency))
    }

    @Test
    fun `baselined cycle stays accepted when another class starts creating the same dependency`() {
        val config = config(Granularity.PACKAGE)
        val evaluator = NoCyclesRule()
        val original = evaluator.evaluate(facts(listOf("y.B" to "z.A", "z.A" to "y.B")), rule(), config)
        val moved = evaluator.evaluate(facts(listOf("y.B" to "z.A", "z.A" to "y.B", "y.A" to "z.A")), rule(), config)

        assertEquals(listOf("y -> z -> y", "z -> y -> z"), original.map(::cycle))
        assertEquals(original.map(::cycle), moved.map(::cycle))
        assertEquals(listOf("y.B", "z.A"), original.map { it.classFqn })
        assertEquals(listOf("y.A", "z.A"), moved.map { it.classFqn })
        assertTrue(original.first().filePath != moved.first().filePath)
        assertTrue(afterBaseline(original, moved).isEmpty())
    }

    @Test
    fun `a new dependency inside an accepted cycle group is the only new finding`() {
        val config = config(Granularity.PACKAGE)
        val evaluator = NoCyclesRule()
        val accepted = listOf("a.A" to "b.B", "b.B" to "a.A", "a.A" to "c.C", "c.C" to "a.A")
        val original = evaluator.evaluate(facts(accepted), rule(), config)
        assertEquals(listOf("a" to "b", "a" to "c", "b" to "a", "c" to "a"), original.map(::dependency))

        val grown = evaluator.evaluate(facts(accepted + ("c.C" to "b.B")), rule(), config)
        val added = afterBaseline(original, grown).single()
        assertEquals("c" to "b", dependency(added))
        assertEquals("c -> b -> a -> c", cycle(added))
        assertEquals("c.C", added.classFqn)

        val reduced = evaluator.evaluate(facts(accepted - ("c.C" to "a.A")), rule(), config)
        assertEquals(listOf("a" to "b", "b" to "a"), reduced.map(::dependency))
        assertTrue(afterBaseline(original, reduced).isEmpty())
    }

    @Test
    fun `every cycle group is reported however many there are`() {
        val config = config(Granularity.PACKAGE)
        val evaluator = NoCyclesRule()
        val groups = (1..12).map { "g%02d".format(it) }
        val accepted = groups.flatMap { listOf("$it.left.A" to "$it.right.B", "$it.right.B" to "$it.left.A") }
        val original = evaluator.evaluate(facts(accepted), rule(), config)
        assertEquals(24, original.size)
        assertEquals(groups.map { "$it.left" to "$it.right" }, original.map(::dependency).filterIndexed { i, _ -> i % 2 == 0 })

        val grown = evaluator.evaluate(facts(accepted + listOf("zz.left.A" to "zz.right.B", "zz.right.B" to "zz.left.A")), rule(), config)
        assertEquals(listOf("zz.left" to "zz.right", "zz.right" to "zz.left"), afterBaseline(original, grown).map(::dependency))
    }

    @Test
    fun `package cycle is reported on the classes that create its dependencies`() {
        val facts =
            facts(
                listOf(
                    "orders.api.OrderController" to "orders.domain.Order",
                    "orders.domain.OrderPolicy" to "orders.domain.Order",
                    "orders.domain.OrderPolicy" to "orders.storage.JdbcOrders",
                    "orders.storage.JdbcOrders" to "orders.domain.Order",
                ),
            )

        val (outward, back) = NoCyclesRule().evaluate(facts, rule(), config(Granularity.PACKAGE))

        assertEquals("Cycle detected at granularity 'package': orders.domain -> orders.storage -> orders.domain", outward.message)
        assertEquals("orders.domain.OrderPolicy", outward.classFqn)
        assertEquals("classes/orders/domain/OrderPolicy.class", outward.filePath)
        assertEquals(
            mapOf("granularity" to "package", "includeExternal" to "false", "from" to "orders.domain", "to" to "orders.storage"),
            outward.data,
        )
        assertEquals("Cycle detected at granularity 'package': orders.storage -> orders.domain -> orders.storage", back.message)
        assertEquals("orders.storage.JdbcOrders", back.classFqn)
        assertEquals("classes/orders/storage/JdbcOrders.class", back.filePath)
        assertEquals("graph.noCycles", back.ruleId)
        assertEquals(FindingSeverity.ERROR, back.severity)
    }

    @Test
    fun `each dependency shows the shortest cycle that starts with it`() {
        val facts = facts(listOf("a.A" to "b.B", "b.B" to "c.C", "c.C" to "a.A", "b.B" to "a.A", "d.D" to "a.A"))

        val findings = NoCyclesRule().evaluate(facts, rule(), config(Granularity.PACKAGE))

        assertEquals(listOf("a -> b -> a", "b -> a -> b", "b -> c -> a -> b", "c -> a -> b -> c"), findings.map(::cycle))
        assertEquals(listOf("a.A", "b.B", "b.B", "c.C"), findings.map { it.classFqn })
    }

    @Test
    fun `class and module cycles are reported inside the cycle`() {
        val classLevel =
            NoCyclesRule().evaluate(
                facts(listOf("a.Outside" to "z.A", "z.A" to "z.B", "z.B" to "z.A")),
                rule(),
                config(Granularity.CLASS),
            )
        assertEquals(listOf("z.A", "z.B"), classLevel.map { it.classFqn })
        assertEquals(listOf("classes/z/A.class", "classes/z/B.class"), classLevel.map { it.filePath })
        assertTrue(classLevel.all { it.data["granularity"] == "class" })

        val moduleLevel =
            NoCyclesRule().evaluate(
                facts(
                    listOf(
                        "billing.Alpha" to "billing.api.Invoice",
                        "billing.api.Invoice" to "orders.domain.Order",
                        "orders.domain.OrderPolicy" to "billing.api.Invoice",
                    ),
                ),
                rule(),
                config(Granularity.MODULE),
            )
        assertEquals(listOf("billing -> orders -> billing", "orders -> billing -> orders"), moduleLevel.map(::cycle))
        assertEquals(listOf("billing.api.Invoice", "orders.domain.OrderPolicy"), moduleLevel.map { it.classFqn })
        assertEquals("classes/billing/api/Invoice.class", moduleLevel.first().filePath)
    }

    @Test
    fun explicitRootKeepsCyclesStableWithUnrelatedPackages() {
        val cfg = config(Granularity.MODULE)
        val fixed = cfg.copy(analysis = cfg.analysis.copy(graphs = cfg.analysis.graphs.copy(moduleRoot = "com.acme")))
        val edges = listOf("com.acme.orders.A" to "com.acme.billing.B", "com.acme.billing.B" to "com.acme.orders.A")
        val before = NoCyclesRule().evaluate(facts(edges), rule(), fixed)
        val after = NoCyclesRule().evaluate(facts(edges + ("org.example.Utility" to "com.acme.orders.A")), rule(), fixed)
        assertEquals(2, before.size)
        assertEquals(before, after)
    }

    @Test
    fun `module cycle spans packages that form no package cycle`() {
        val facts =
            facts(
                listOf(
                    "com.acme.shop.orders.domain.OrderPolicy" to "com.acme.shop.billing.api.Invoice",
                    "com.acme.shop.billing.internal.Ledger" to "com.acme.shop.orders.api.Orders",
                    "com.acme.shop.orders.api.Orders" to "com.acme.shop.orders.domain.OrderPolicy",
                ),
            )

        val findings = NoCyclesRule().evaluate(facts, rule(), config(Granularity.MODULE))

        assertEquals(
            listOf(
                "com.acme.shop.billing -> com.acme.shop.orders -> com.acme.shop.billing",
                "com.acme.shop.orders -> com.acme.shop.billing -> com.acme.shop.orders",
            ),
            findings.map(::cycle),
        )
        assertEquals(
            listOf("com.acme.shop.billing.internal.Ledger", "com.acme.shop.orders.domain.OrderPolicy"),
            findings.map { it.classFqn },
        )
        assertTrue(NoCyclesRule().evaluate(facts, rule(), config(Granularity.PACKAGE)).isEmpty())
    }

    @Test
    fun `cycle is not reported on a class outside the rule roles`() {
        val facts =
            facts(
                dependencies =
                    listOf(
                        "orders.domain.Audit" to "orders.storage.JdbcOrders",
                        "orders.domain.OrderPolicy" to "orders.storage.JdbcOrders",
                        "orders.storage.JdbcOrders" to "orders.domain.OrderPolicy",
                    ),
                roles =
                    mapOf(
                        "orders.domain.OrderPolicy" to "domain",
                        "orders.storage.JdbcOrders" to "storage",
                    ),
            )

        val findings = NoCyclesRule().evaluate(facts, rule(roles = listOf("domain", "storage")), config(Granularity.PACKAGE))

        assertEquals(listOf("orders.domain.OrderPolicy", "orders.storage.JdbcOrders"), findings.map { it.classFqn })
        assertEquals("classes/orders/domain/OrderPolicy.class", findings.first().filePath)
    }

    @Test
    fun `a long cycle is printed in part and every dependency on it is reported`() {
        val ring = (0 until 130).map { "ring.N" + it.toString().padStart(3, '0') }
        val facts = facts(listOf("a.Outside" to ring.first()) + ring.zipWithNext() + (ring.last() to ring.first()))

        val findings = NoCyclesRule().evaluate(facts, rule(), config(Granularity.CLASS))

        assertEquals(ring, findings.map { it.classFqn })
        assertEquals(ring.zipWithNext() + (ring.last() to ring.first()), findings.map(::dependency))
        assertEquals(ring.take(12).joinToString(" -> ") + " -> ... -> ring.N000 (130 nodes)", cycle(findings.first()))
        assertEquals("classes/ring/N000.class", findings.first().filePath)
        assertEquals(
            "ring.N129 -> ring.N000 -> " + ring.subList(1, 11).joinToString(" -> ") + " -> ... -> ring.N129 (130 nodes)",
            cycle(findings.last()),
        )

        val twelve = ring.take(12)
        val closed = facts(twelve.zipWithNext() + (twelve.last() to twelve.first()))
        val short = NoCyclesRule().evaluate(closed, rule(), config(Granularity.CLASS))
        assertEquals(twelve.joinToString(" -> ") + " -> ring.N000", cycle(short.first()))
    }

    @Test
    fun `cyclic dependencies cover self references and separate groups`() {
        val graph =
            RuleUtil.DirectedGraph(
                nodes = setOf("self", "x", "y", "lonely", "sink"),
                outgoing = mapOf("self" to setOf("self", "sink"), "x" to setOf("y", "sink"), "y" to setOf("x"), "lonely" to setOf("sink")),
                edgeCount = 6,
            )

        val dependencies = RuleUtil.cyclicDependencies(graph, maxPathNodes = 12)

        assertEquals(
            listOf(
                RuleUtil.CyclicDependency("self", "self", listOf("self"), 1),
                RuleUtil.CyclicDependency("x", "y", listOf("x", "y"), 2),
                RuleUtil.CyclicDependency("y", "x", listOf("y", "x"), 2),
            ),
            dependencies,
        )
        assertEquals(listOf("x"), RuleUtil.cyclicDependencies(graph, maxPathNodes = 1).single { it.from == "x" }.path)
        assertTrue(RuleUtil.cyclicDependencies(RuleUtil.DirectedGraph(emptySet(), emptyMap(), 0), 12).isEmpty())
    }

    @Test
    fun `a component above the search budget keeps its dependencies without their cycles`() {
        val graph =
            RuleUtil.DirectedGraph(
                nodes = setOf("self", "x", "y", "z"),
                outgoing = mapOf("self" to setOf("self"), "x" to setOf("y"), "y" to setOf("z"), "z" to setOf("x")),
                edgeCount = 4,
            )
        val self = RuleUtil.CyclicDependency("self", "self", listOf("self"), 1)
        val untraced =
            listOf(
                RuleUtil.CyclicDependency("x", "y", listOf("x", "y"), null),
                RuleUtil.CyclicDependency("y", "z", listOf("y", "z"), null),
                RuleUtil.CyclicDependency("z", "x", listOf("z", "x"), null),
            )
        val traced =
            listOf(
                RuleUtil.CyclicDependency("x", "y", listOf("x", "y", "z"), 3),
                RuleUtil.CyclicDependency("y", "z", listOf("y", "z", "x"), 3),
                RuleUtil.CyclicDependency("z", "x", listOf("z", "x", "y"), 3),
            )

        assertEquals(listOf(self) + untraced, RuleUtil.cyclicDependencies(graph, maxPathNodes = 12, searchBudget = 1))
        assertEquals(listOf(self) + untraced, RuleUtil.cyclicDependencies(graph, maxPathNodes = 12, searchBudget = 17))
        assertEquals(listOf(self) + traced, RuleUtil.cyclicDependencies(graph, maxPathNodes = 12, searchBudget = 18))
        assertEquals(listOf(self) + traced, RuleUtil.cyclicDependencies(graph, maxPathNodes = 12))
    }

    private fun dependency(finding: Finding): Pair<String, String> = finding.data.getValue("from") to finding.data.getValue("to")

    private fun cycle(finding: Finding): String = finding.message.substringAfter("': ")

    private fun afterBaseline(
        accepted: List<Finding>,
        current: List<Finding>,
    ): List<Finding> {
        val project = Files.createTempDirectory("shamash-cycle-baseline")
        try {
            val baseline = BaselineCoordinator()
            val fingerprints = baseline.computeFingerprints(project, accepted)
            val suppression = assertNotNull(baseline.createSuppressionPreprocessor(fingerprints))
            return suppression.process(project, current)
        } finally {
            project.toFile().deleteRecursively()
        }
    }

    private fun config(granularity: Granularity): ShamashAsmConfigV1 {
        val yaml = SchemaResources.openReferenceYaml().use { it.reader(Charsets.UTF_8).readText() }
        val reference = assertNotNull(ConfigValidation.loadAndValidateV1(StringReader(yaml)).config)
        val graphConfig = reference.analysis.graphs.copy(granularity = granularity)
        return reference.copy(analysis = reference.analysis.copy(graphs = graphConfig))
    }

    private fun rule(roles: List<String>? = null): RuleDef =
        RuleDef(
            type = "graph",
            name = "noCycles",
            roles = roles,
            enabled = true,
            severity = FindingSeverity.ERROR,
            scope = null,
            params = emptyMap(),
        )

    private fun facts(
        dependencies: List<Pair<String, String>>,
        roles: Map<String, String> = emptyMap(),
    ): FactIndex {
        val classes =
            dependencies
                .flatMap { listOf(it.first, it.second) }
                .distinct()
                .map { fqName ->
                    ClassFact(
                        type = type(fqName),
                        access = 0,
                        superType = null,
                        interfaces = emptySet(),
                        annotationsFqns = emptySet(),
                        hasMainMethod = false,
                        location =
                            SourceLocation(
                                originKind = OriginKind.DIR_CLASS,
                                originPath = "classes/${fqName.replace('.', '/')}.class",
                            ),
                    )
                }
        val edges =
            dependencies.map { (from, to) ->
                DependencyEdge(
                    from = type(from),
                    to = type(to),
                    kind = DependencyKind.METHOD_CALL,
                    location = classes.first { it.fqName == from }.location,
                )
            }
        return FactIndex(
            classes = classes,
            methods = emptyList(),
            fields = emptyList(),
            edges = edges,
            roles = roles.entries.groupBy({ it.value }, { it.key }).mapValues { it.value.toSet() },
            classToRole = roles,
        )
    }

    private fun type(fqName: String): TypeRef = TypeRef.fromInternalName(fqName.replace('.', '/'))
}
