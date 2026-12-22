/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.rules.arch

import io.shamash.artifacts.baseline.BaselineCoordinator
import io.shamash.artifacts.contract.Finding
import io.shamash.asm.core.config.ConfigValidation
import io.shamash.asm.core.config.SchemaResources
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleScope
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.engine.rules.arch.AllowedRoleDependenciesRule
import io.shamash.asm.core.engine.rules.arch.ForbiddenRoleDependenciesRule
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

class ForbiddenRoleDependenciesRuleTest {
    private val evaluator = ForbiddenRoleDependenciesRule()

    @Test
    fun `validated reference config enforces direct forbidden role dependency`() {
        val config = validatedReferenceConfig()
        val rule = forbiddenRoleRule(config)

        val facts =
            facts(
                edges = listOf(CONTROLLER to REPOSITORY),
            )

        val findings =
            evaluator.evaluate(
                facts = facts,
                rule = rule,
                config = config,
            )

        assertEquals(1, findings.size)

        val finding = findings.single()

        assertEquals("arch.forbiddenRoleDependencies", finding.ruleId)
        assertEquals("controller", finding.data["fromRole"])
        assertEquals("repository", finding.data["toRole"])
        assertEquals("direct", finding.data["mode"])
        assertEquals(
            "Forbidden role dependency observed: 'controller' -> 'repository'. $CONTROLLER depends on $REPOSITORY.",
            finding.message,
        )
        assertEquals(CONTROLLER, finding.classFqn)
        assertEquals(REPOSITORY, finding.data["dependency"])
    }

    @Test
    fun `transitive direction detects forbidden dependency through intermediate role`() {
        val config = validatedReferenceConfig()

        val rule =
            forbiddenRoleRule(config).copy(
                params =
                    mapOf(
                        "direction" to "transitive",
                        "forbidden" to
                            mapOf(
                                "controller" to listOf("repository"),
                            ),
                    ),
            )

        val facts =
            facts(
                edges =
                    listOf(
                        CONTROLLER to SERVICE,
                        SERVICE to REPOSITORY,
                    ),
            )

        val findings =
            evaluator.evaluate(
                facts = facts,
                rule = rule,
                config = config,
            )

        assertEquals(2, findings.size)
        val start = listOf("controller")
        val scope = RuleScope(start, null, null, null, null, null)
        assertEquals(findings, evaluator.evaluate(facts, rule.copy(roles = start, scope = scope), config))
        assertEquals(findings, evaluator.evaluate(facts, rule.copy(scope = scope), config))
        assertTrue(evaluator.evaluate(facts, rule.copy(roles = listOf("service")), config).isEmpty())
        val excluded = scope.copy(excludeRoles = listOf("service"))
        assertTrue(evaluator.evaluate(facts, rule.copy(scope = excluded), config).isEmpty())

        val (first, second) = findings

        for (finding in findings) {
            assertEquals("controller", finding.data["fromRole"])
            assertEquals("repository", finding.data["toRole"])
            assertEquals("transitive", finding.data["mode"])
        }
        assertEquals("controller" to "service", first.data["from"] to first.data["to"])
        assertEquals(
            "Forbidden transitive role dependency observed: 'controller' -> 'repository'. " +
                "'controller' depends on 'service' on the path controller -> service -> repository.",
            first.message,
        )
        assertEquals(CONTROLLER, first.classFqn)
        assertEquals("service" to "repository", second.data["from"] to second.data["to"])
        assertEquals(
            "Forbidden transitive role dependency observed: 'controller' -> 'repository'. " +
                "'service' depends on 'repository' on the path controller -> service -> repository.",
            second.message,
        )
        assertEquals(SERVICE, second.classFqn)
    }

    @Test
    fun `transitive direction reports every dependency between roles that leads to the forbidden role`() {
        val config = validatedReferenceConfig()
        val rule = transitiveRule(config)
        val facts =
            roleFacts(
                listOf(
                    "api.Orders" to "domain.Order",
                    "api.Accounts" to "domain.Order",
                    "domain.Order" to "storage.Jdbc",
                    "api.Orders" to "util.Text",
                    "util.Text" to "storage.Jdbc",
                    "api.Orders" to "storage.Jdbc",
                    "storage.Jdbc" to "audit.Log",
                    "audit.Log" to "storage.Jdbc",
                    "domain.Order" to "api.Orders",
                    "misc.Job" to "domain.Order",
                    "api.Orders" to "lonely.Leaf",
                ),
            )

        val (direct, links) = evaluator.evaluate(facts, rule, config).partition { it.data["mode"] == "direct" }

        assertEquals("api.Orders" to "storage.Jdbc", direct.single().let { it.classFqn to it.data["dependency"] })
        assertEquals(
            listOf(
                Triple("api", "domain", "api.Accounts"),
                Triple("api", "util", "api.Orders"),
                Triple("domain", "storage", "domain.Order"),
                Triple("util", "storage", "util.Text"),
            ),
            links.map { Triple(it.data["from"], it.data["to"], it.classFqn) },
        )
        assertEquals(
            listOf("api -> domain -> storage.", "api -> util -> storage.", "api -> domain -> storage.", "api -> util -> storage."),
            links.map { it.message.substringAfter("on the path ") },
        )
        for (link in links) {
            assertEquals(Triple("api", "storage", "transitive"), Triple(link.data["fromRole"], link.data["toRole"], link.data["mode"]))
            assertEquals(setOf("fromRole", "toRole", "mode", "from", "to"), link.data.keys)
            assertEquals("src/main/kotlin/${link.classFqn?.replace('.', '/')}.kt", link.filePath)
        }
    }

    @Test
    fun `an accepted transitive dependency reports a new route and nothing when one is removed`() {
        val config = validatedReferenceConfig()
        val rule = transitiveRule(config)
        val accepted = listOf("api.Orders" to "domain.Order", "domain.Order" to "storage.Jdbc", "api.Orders" to "storage.Jdbc")
        val original = evaluator.evaluate(roleFacts(accepted), rule, config)
        assertEquals(3, original.size)

        val moved = evaluator.evaluate(roleFacts(accepted + ("api.Accounts" to "domain.Order")), rule, config)
        assertEquals("api.Accounts", moved.single { it.data["to"] == "domain" }.classFqn)
        assertTrue(afterBaseline(original, moved).isEmpty())

        val rerouted =
            evaluator.evaluate(roleFacts(accepted + listOf("api.Orders" to "util.Text", "util.Text" to "storage.Jdbc")), rule, config)
        assertEquals(
            listOf("api" to "util", "util" to "storage"),
            afterBaseline(original, rerouted).map { it.data["from"] to it.data["to"] },
        )

        val withoutDirect = evaluator.evaluate(roleFacts(accepted - ("api.Orders" to "storage.Jdbc")), rule, config)
        assertEquals(listOf("transitive", "transitive"), withoutDirect.map { it.data["mode"] })
        assertTrue(afterBaseline(original, withoutDirect).isEmpty())
    }

    @Test
    fun `an accepted boundary reports only the dependencies that are new`() {
        val config = validatedReferenceConfig()
        val forbidden = forbiddenRoleRule(config).copy(params = mapOf("forbidden" to mapOf("domain" to listOf("storage"))))
        val allowed = forbidden.copy(name = "allowedRoleDependencies", params = mapOf("allow" to listOf("domain -> api")))
        val accepted = (1..12).map { "domain.Policy" + it.toString().padStart(2, '0') to "storage.Orders" }

        for ((rule, definition) in listOf(evaluator to forbidden, AllowedRoleDependenciesRule() to allowed)) {
            val original = rule.evaluate(roleFacts(accepted), definition, config)
            assertEquals(accepted.map { it.first }, original.map { it.classFqn })

            val another = rule.evaluate(roleFacts(accepted + ("domain.Policy13" to "storage.Orders")), definition, config)
            assertEquals(listOf("domain.Policy13"), afterBaseline(original, another).map { it.classFqn })

            val wider = rule.evaluate(roleFacts(accepted + ("domain.Policy01" to "storage.Customers")), definition, config)
            val added = afterBaseline(original, wider).single()
            assertEquals("domain.Policy01" to "storage.Customers", added.classFqn to added.data["dependency"])
            assertTrue(added.message.endsWith(" domain.Policy01 depends on storage.Customers."))

            val fewer = rule.evaluate(roleFacts(accepted.drop(1)), definition, config)
            assertEquals(11, fewer.size)
            assertTrue(afterBaseline(original, fewer).isEmpty())
        }

        val original = AllowedRoleDependenciesRule().evaluate(roleFacts(accepted), allowed, config)
        val longerList = allowed.copy(params = mapOf("allow" to listOf("domain -> api", "api -> storage", "storage -> api")))
        val unchanged = AllowedRoleDependenciesRule().evaluate(roleFacts(accepted), longerList, config)
        assertEquals(12, unchanged.size)
        assertTrue(afterBaseline(original, unchanged).isEmpty())
    }

    @Test
    fun `direct direction does not treat transitive path as direct dependency`() {
        val config = validatedReferenceConfig()
        val rule = forbiddenRoleRule(config)

        val facts =
            facts(
                edges =
                    listOf(
                        CONTROLLER to SERVICE,
                        SERVICE to REPOSITORY,
                    ),
            )

        val findings =
            evaluator.evaluate(
                facts = facts,
                rule = rule,
                config = config,
            )

        assertTrue(findings.isEmpty())
    }

    @Test
    fun malformedAndUnreachableForbiddenPairsDoNotProduceFindings() {
        val config = validatedReferenceConfig()
        val base = forbiddenRoleRule(config)
        val facts = facts(listOf(CONTROLLER to SERVICE, SERVICE to CONTROLLER))
        val malformed =
            listOf(
                emptyMap<String, Any?>(),
                mapOf("forbidden" to "bad"),
                mapOf("forbidden" to emptyMap<String, Any>()),
                mapOf("forbidden" to mapOf(" " to listOf("service"), "controller" to 1)),
                mapOf("forbidden" to mapOf("controller" to listOf(1, " "))),
                mapOf("forbidden" to mapOf("controller" to listOf("controller"))),
                mapOf("forbidden" to mapOf("controller" to listOf("repository")), "direction" to "bad"),
                mapOf("forbidden" to mapOf("controller" to listOf("repository")), "direction" to "transitive"),
                mapOf("forbidden" to mapOf("missing" to listOf("repository")), "direction" to "transitive"),
            )
        for (params in malformed) {
            assertTrue(evaluator.evaluate(facts, base.copy(params = params), config).isEmpty(), params.toString())
        }
    }

    @Test
    fun roleRulesReportEachOffendingClassAndIgnoreDuplicateOrUnclassifiedEdges() {
        val config = validatedReferenceConfig()
        val sources = (1..12).map { classFact("demo.Controller$it") }
        val target = classFact(REPOSITORY)
        val external = TypeRef.fromInternalName("external/Missing")
        val knownEdges = sources.map { dependency(it.type, target.type) }
        val allEdges = knownEdges + knownEdges.first() + dependency(sources.first().type, external)
        val roles = sources.associate { it.fqName to "controller" } + (target.fqName to "repository")
        val index =
            FactIndex(
                classes = sources + target,
                methods = emptyList(),
                fields = emptyList(),
                edges = allEdges,
                roles = mapOf("controller" to sources.map { it.fqName }.toSet(), "repository" to setOf(target.fqName)),
                classToRole = roles,
            )
        val forbidden = forbiddenRoleRule(config)
        val allowed = forbidden.copy(name = "allowedRoleDependencies", params = mapOf("allow" to listOf("controller -> service")))
        val byRule =
            listOf(
                evaluator.evaluate(index, forbidden, config),
                AllowedRoleDependenciesRule().evaluate(index, allowed, config),
            )
        for (findings in byRule) {
            assertEquals(sources.map { it.fqName }.sorted(), findings.map { it.classFqn })
            for (finding in findings) {
                assertEquals(REPOSITORY, finding.data["dependency"])
                assertTrue(finding.message.endsWith(" ${finding.classFqn} depends on $REPOSITORY."))
                assertEquals("src/main/kotlin/${finding.classFqn?.replace('.', '/')}.kt", finding.filePath)
                assertEquals("controller" to "repository", finding.data["fromRole"] to finding.data["toRole"])
            }
        }
        assertTrue(byRule[0].all { it.data["mode"] == "direct" })
        assertEquals(setOf("fromRole", "toRole", "dependency"), byRule[1].first().data.keys)
        val permitted = allowed.copy(params = mapOf("allow" to listOf("controller -> repository")))
        assertTrue(AllowedRoleDependenciesRule().evaluate(index, permitted, config).isEmpty())
    }

    private fun validatedReferenceConfig(): ShamashAsmConfigV1 {
        val yaml =
            SchemaResources
                .openReferenceYaml()
                .use { it.reader(Charsets.UTF_8).readText() }

        val result =
            ConfigValidation.loadAndValidateV1(
                StringReader(yaml),
            )

        assertTrue(
            result.ok,
            "reference config must validate before testing evaluator contract: ${result.errors}",
        )

        return assertNotNull(result.config)
    }

    private fun forbiddenRoleRule(config: ShamashAsmConfigV1): RuleDef =
        config.rules.single {
            it.type == "arch" &&
                it.name == "forbiddenRoleDependencies"
        }

    private fun transitiveRule(config: ShamashAsmConfigV1): RuleDef =
        forbiddenRoleRule(config).copy(params = mapOf("direction" to "transitive", "forbidden" to mapOf("api" to listOf("storage"))))

    private fun afterBaseline(
        accepted: List<Finding>,
        current: List<Finding>,
    ): List<Finding> {
        val project = Files.createTempDirectory("shamash-role-baseline")
        try {
            val baseline = BaselineCoordinator()
            val fingerprints = baseline.computeFingerprints(project, accepted)
            val suppression = assertNotNull(baseline.createSuppressionPreprocessor(fingerprints))
            return suppression.process(project, current)
        } finally {
            project.toFile().deleteRecursively()
        }
    }

    /** Classes are named `role.Name`; the first segment is the role. */
    private fun roleFacts(dependencies: List<Pair<String, String>>): FactIndex {
        val classes = dependencies.flatMap { listOf(it.first, it.second) }.distinct().map(::classFact)
        val byName = classes.associateBy { it.fqName }
        val roleOf = classes.associate { it.fqName to it.fqName.substringBefore('.') }

        return FactIndex(
            classes = classes,
            methods = emptyList(),
            fields = emptyList(),
            edges = dependencies.map { (from, to) -> dependency(byName.getValue(from).type, byName.getValue(to).type) },
            roles = roleOf.entries.groupBy({ it.value }, { it.key }).mapValues { it.value.toSet() },
            classToRole = roleOf,
        )
    }

    private fun facts(edges: List<Pair<String, String>>): FactIndex {
        val controller = classFact(CONTROLLER)
        val service = classFact(SERVICE)
        val repository = classFact(REPOSITORY)

        val classes =
            listOf(
                controller,
                service,
                repository,
            )

        val classesByFqn =
            classes.associateBy { it.fqName }

        return FactIndex(
            classes = classes,
            methods = emptyList(),
            fields = emptyList(),
            edges =
                edges.map { (from, to) ->
                    dependency(
                        from = classesByFqn.getValue(from).type,
                        to = classesByFqn.getValue(to).type,
                    )
                },
            roles =
                mapOf(
                    "controller" to setOf(CONTROLLER),
                    "service" to setOf(SERVICE),
                    "repository" to setOf(REPOSITORY),
                ),
            classToRole =
                mapOf(
                    CONTROLLER to "controller",
                    SERVICE to "service",
                    REPOSITORY to "repository",
                ),
        )
    }

    private fun classFact(fqName: String): ClassFact {
        val internalName = fqName.replace('.', '/')

        return ClassFact(
            type = TypeRef.fromInternalName(internalName),
            access = 0,
            superType = null,
            interfaces = emptySet(),
            annotationsFqns = emptySet(),
            hasMainMethod = false,
            location =
                SourceLocation(
                    originKind = OriginKind.DIR_CLASS,
                    originPath = "src/main/kotlin/$internalName.kt",
                    line = null,
                ),
        )
    }

    private fun dependency(
        from: TypeRef,
        to: TypeRef,
    ): DependencyEdge =
        DependencyEdge(
            from = from,
            to = to,
            kind = DependencyKind.METHOD_CALL,
            location =
                SourceLocation(
                    originKind = OriginKind.DIR_CLASS,
                    originPath = "",
                    line = null,
                ),
        )

    private companion object {
        const val CONTROLLER = "com.example.Controller"
        const val SERVICE = "com.example.Service"
        const val REPOSITORY = "com.example.Repository"
    }
}
