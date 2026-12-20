/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core

import com.fasterxml.jackson.databind.ObjectMapper
import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.asm.core.analysis.AsmAnalysisPipeline
import io.shamash.asm.core.config.ConfigLoader
import io.shamash.asm.core.config.ConfigValidation
import io.shamash.asm.core.config.ProjectLayout
import io.shamash.asm.core.config.SchemaValidator
import io.shamash.asm.core.config.ValidationError
import io.shamash.asm.core.config.ValidationSeverity
import io.shamash.asm.core.config.schema.v1.model.BaselineMode
import io.shamash.asm.core.config.schema.v1.model.ExportArtifactsConfig
import io.shamash.asm.core.config.schema.v1.model.ExportFactsFormat
import io.shamash.asm.core.config.schema.v1.model.ExportToggleArtifactConfig
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleScope
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.config.schema.v1.model.UnknownRulePolicy
import io.shamash.asm.core.engine.ShamashAsmEngine
import io.shamash.asm.core.engine.rules.Rule
import io.shamash.asm.core.engine.rules.RuleRegistry
import io.shamash.asm.core.engine.rules.arch.AllowedRoleDependenciesRule
import io.shamash.asm.core.export.facts.FactsReader
import io.shamash.asm.core.facts.model.ClassFact
import io.shamash.asm.core.facts.model.DependencyEdge
import io.shamash.asm.core.facts.model.DependencyKind
import io.shamash.asm.core.facts.model.OriginKind
import io.shamash.asm.core.facts.model.SourceLocation
import io.shamash.asm.core.facts.model.TypeRef
import io.shamash.asm.core.facts.query.FactIndex
import io.shamash.asm.core.scan.RunOverrides
import io.shamash.asm.core.scan.RunnerOverrides
import io.shamash.asm.core.scan.ScanOptions
import io.shamash.asm.core.scan.ScanOverrides
import io.shamash.asm.core.scan.ShamashAsmScanRunner
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AsmBoundaryMatrixTest {
    @Test
    fun primitiveAndArrayDescriptorsRetainIdentityWithoutInventingDependencies() {
        val primitives =
            mapOf(
                "Z" to "boolean",
                "C" to "char",
                "B" to "byte",
                "S" to "short",
                "I" to "int",
                "F" to "float",
                "J" to "long",
                "D" to "double",
            )
        for ((descriptor, name) in primitives) {
            val ref = assertNotNull(TypeRef.fromDescriptor(descriptor))
            assertEquals(name, ref.fqName)
            assertTrue(ref.isPrimitive)
            assertFalse(ref.isArray)
            assertEquals(ref.copy(isArray = true), TypeRef.fromDescriptor("[[" + descriptor))
            assertNull(TypeRef.dependencyTargetFromType(Type.getType(descriptor)))
            assertNull(TypeRef.dependencyTargetFromType(Type.getType("[" + descriptor)))
        }
        for (descriptor in listOf("V", "()V")) {
            assertNull(TypeRef.fromDescriptor(descriptor))
            assertNull(TypeRef.dependencyTargetFromType(Type.getType(descriptor)))
        }
        val owner = TypeRef.fromInternalName("demo/Owner")
        assertEquals(owner.copy(isArray = true), TypeRef.dependencyTargetFromType(Type.getType("[[Ldemo/Owner;")))
    }

    @Test
    fun registryAvailabilityAndExecutableRulePolicyAreIndependentOfSchemaBinding() {
        val starter = starterYaml()
        for ((policy, severity) in listOf("ERROR" to ValidationSeverity.ERROR, "WARN" to ValidationSeverity.WARNING)) {
            val yaml = starter.replace("unknownRule: ERROR", "unknownRule: $policy")
            val unavailable = ConfigValidation.loadAndValidateV1(yaml.reader(), engineRuleIdsProvider = { error("offline") })
            assertEquals(severity, unavailable.errors.single().severity)
            assertTrue(
                unavailable.errors
                    .single()
                    .message
                    .contains("offline"),
            )
            assertEquals(policy == "WARN", unavailable.ok)
            val missing = ConfigValidation.loadAndValidateV1(yaml.reader(), engineRuleIdsProvider = { setOf(" ") })
            assertEquals(severity, missing.errors.single().severity)
            assertTrue(
                missing.errors
                    .single()
                    .message
                    .contains("not implemented"),
            )
            val qualified =
                ConfigValidation.loadAndValidateV1(yaml.reader(), engineRuleIdsProvider = { setOf(" graph.noCycles.app ") })
            assertTrue(qualified.ok, qualified.errors.toString())
            assertTrue(qualified.errors.isEmpty())
        }
        val ignored =
            ConfigValidation.loadAndValidateV1(
                starter.replace("unknownRule: ERROR", "unknownRule: IGNORE").reader(),
                engineRuleIdsProvider = { error("must not consult registry") },
            )
        assertTrue(ignored.errors.isEmpty(), ignored.errors.toString())
        val thrown =
            object : SchemaValidator {
                override fun validate(raw: Any?): List<ValidationError> = error("schema unavailable")
            }
        val failure = ConfigValidation.loadAndValidateV1(starter.reader(), thrown)
        assertNull(failure.config)
        assertTrue(
            failure.errors
                .single()
                .message
                .contains("schema unavailable"),
        )
    }

    @Test
    fun directBindingRejectsMalformedNestedValuesWithPrecisePaths() {
        val raw = ConfigLoader.loadRaw(starterYaml().reader()) as Map<*, *>
        val project = raw["project"] as Map<*, *>
        val rule = (raw["rules"] as List<*>).single() as Map<*, *>
        val invalid =
            listOf(
                "roles.bad" to (raw + ("roles" to mapOf("bad" to 1))),
                "exceptions[0]" to (raw + ("exceptions" to listOf(1))),
                "rules[0].scope.includeRoles[0]" to
                    (raw + ("rules" to listOf(rule + ("scope" to mapOf("includeRoles" to listOf(1)))))),
                "project.bytecode.roots" to (raw + ("project" to (project + ("bytecode" to emptyMap<String, Any>())))),
            )
        for ((path, input) in invalid) {
            val exception = assertFailsWith<ConfigLoader.ConfigBindException> { ConfigLoader.bindV1(input) }
            assertEquals(path, exception.path)
        }
        val defaults = ConfigLoader.bindV1(raw + ("project" to (project - "validation")))
        assertEquals(UnknownRulePolicy.ERROR, defaults.project.validation.unknownRule)
        for (params in listOf(rule - "params", rule + ("params" to null))) {
            assertTrue(
                ConfigLoader
                    .bindV1(raw + ("rules" to listOf(params)))
                    .rules
                    .single()
                    .params
                    .isEmpty(),
            )
        }
    }

    @Test
    fun allowedRoleDependenciesRejectOnlyObservedUnauthorizedPairsAndBoundEvidence() {
        val sources = (0..12).map { owner("app/Source" + it.toString().padStart(2, '0')) }
        val allowed = owner("api/Allowed")
        val target = owner("data/Target")
        val unclassified = owner("other/Other")
        val missing = owner("missing/Source")
        val roles =
            sources.associate { it.fqName to "app" } +
                mapOf(allowed.fqName to "api", target.fqName to "data", missing.fqName to "app")
        val edges =
            sources.map { edge(it, target) } +
                listOf(
                    edge(sources.first(), target),
                    edge(sources.first(), allowed),
                    edge(sources.first(), sources.last()),
                    edge(unclassified, target),
                    edge(sources.first(), unclassified),
                    edge(missing, target),
                    edge(allowed, target),
                )
        val facts = FactIndex(sources + listOf(allowed, target, unclassified), emptyList(), emptyList(), edges, emptyMap(), roles)
        val evaluator = AllowedRoleDependenciesRule()
        val cfg = config()
        val definition =
            RuleDef(
                "arch",
                "allowedRoleDependencies",
                listOf("app"),
                true,
                FindingSeverity.ERROR,
                null,
                mapOf("allow" to listOf(" app -> api ", "app->api", "bad", "->data", "app->", " ")),
            )
        val violations = evaluator.evaluate(facts, definition, cfg)
        assertEquals(sources.map { it.fqName }, violations.map { it.classFqn })
        for (violation in violations) {
            assertEquals(mapOf("fromRole" to "app", "toRole" to "data", "dependency" to "data.Target"), violation.data)
            assertEquals(
                "Disallowed role dependency observed: 'app' -> 'data' (not in allow list). " +
                    "${violation.classFqn} depends on data.Target.",
                violation.message,
            )
            assertEquals("classes/${violation.classFqn?.replace('.', '/')}.class", violation.filePath)
        }
        assertEquals(violations, evaluator.evaluate(facts.copy(edges = edges.reversed()), definition, cfg))

        val targets = (0..11).map { owner("data/Extra" + it.toString().padStart(2, '0')) }
        val wide =
            facts.copy(
                classes = facts.classes + targets,
                edges = targets.reversed().map { edge(sources.first(), it) },
                classToRole = roles + targets.associate { it.fqName to "data" },
            )
        val perTarget = evaluator.evaluate(wide, definition, cfg)
        assertEquals(targets.map { "app.Source00" to it.fqName }, perTarget.map { it.classFqn to it.data["dependency"] })
        val permitted = definition.copy(params = mapOf("allow" to listOf("app->api", "app->data")))
        assertTrue(evaluator.evaluate(facts, permitted, cfg).isEmpty())
        val malformed =
            listOf(emptyMap(), mapOf("allow" to emptyList<String>()), mapOf("allow" to listOf("bad")), mapOf("allow" to 1))
        for (params in malformed) {
            assertTrue(evaluator.evaluate(facts, definition.copy(params = params), cfg).isEmpty())
        }
        val scope = RuleScope(null, null, null, listOf("^app$"), null, null)
        assertTrue(evaluator.evaluate(facts, definition.copy(scope = scope), cfg).isEmpty())
    }

    @Test
    fun emptyAndSparseAnalysisGraphsRetainOnlyMeasuredResults() {
        val base = config().analysis
        val cfg =
            base.copy(
                graphs = base.graphs.copy(enabled = true),
                hotspots = base.hotspots.copy(enabled = true, includeExternal = false),
                scoring =
                    base.scoring.copy(
                        enabled = true,
                        godClass = base.scoring.godClass.copy(enabled = true),
                        overall = base.scoring.overall.copy(enabled = true),
                    ),
            )
        val empty = AsmAnalysisPipeline.run(FactIndex.empty(), cfg)
        assertEquals(0, assertNotNull(empty.graphs).nodeCount)
        assertTrue(assertNotNull(empty.hotspots).classHotspots.isEmpty())
        assertTrue(assertNotNull(empty.scoring?.godClass).rows.isEmpty())
        assertTrue(assertNotNull(empty.scoring?.overall).rows.isEmpty())
        val a = owner("demo/A")
        val b = owner("demo/B")
        val external = owner("external/Library")
        val facts =
            FactIndex(listOf(a, b), emptyList(), emptyList(), listOf(edge(a, b), edge(a, external)), emptyMap(), emptyMap())
        val measured = AsmAnalysisPipeline.run(facts, cfg)
        assertEquals(2, assertNotNull(measured.scoring?.godClass).rows.size)
        assertEquals(
            0.0,
            measured.scoring
                ?.godClass
                ?.rows
                ?.single { it.classFqn == b.fqName }
                ?.raw
                ?.get("methods")
                ?.toDouble(),
        )
        assertEquals(1, assertNotNull(measured.scoring?.overall).rows.size)
        val reversed = facts.copy(classes = facts.classes.reversed(), edges = facts.edges.reversed())
        assertEquals(measured, AsmAnalysisPipeline.run(reversed, cfg))
        val off =
            cfg.copy(
                graphs = cfg.graphs.copy(enabled = false),
                hotspots = cfg.hotspots.copy(enabled = false),
                scoring = cfg.scoring.copy(enabled = false),
            )
        val disabled = AsmAnalysisPipeline.run(facts, off)
        assertNull(disabled.graphs)
        assertNull(disabled.hotspots)
        assertNull(disabled.scoring)
    }

    @Test
    fun independentOverridesAndFactsExportPreserveConfigurationAndReports() =
        withProject { project ->
            val cfg = project.resolve("custom.yml")
            val yaml = starterYaml()
            Files.writeString(cfg, yaml)
            val output = project.resolve("build/classes/java/main/App.class")
            Files.createDirectories(output.parent)
            val writer = ClassWriter(0)
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "App", null, "java/lang/Object", null)
            writer.visitEnd()
            Files.write(output, writer.toByteArray())
            val runner = ShamashAsmScanRunner()
            val options = ScanOptions(project, configPath = cfg, includeFactsInResult = true)
            val overrideCases =
                listOf(
                    RunOverrides(scan = ScanOverrides(maxClasses = 1)),
                    RunOverrides(scan = ScanOverrides(maxJarBytes = 1024)),
                    RunOverrides(scan = ScanOverrides(maxClassBytes = 1024)),
                    RunOverrides(runner = RunnerOverrides(exportEnabled = false)),
                    RunOverrides(runner = RunnerOverrides(baselineMode = BaselineMode.NONE)),
                )
            for (overrides in overrideCases) {
                val result = runner.run(options, overrides)
                assertTrue(result.isSuccess, result.toString())
                assertEquals(overrides, result.appliedOverrides)
                assertEquals(1, result.classUnits)
                assertEquals(yaml, Files.readString(cfg))
            }
            for (format in ExportFactsFormat.entries) {
                val result = runner.run(options.copy(exportFacts = true, factsFormatOverride = format))
                assertTrue(result.isSuccess, result.toString())
                val path = assertNotNull(result.engine?.export?.factsPath)
                assertEquals(format, FactsReader.detectFormat(path))
                assertEquals(1, FactsReader.read(path).classCount)
                assertEquals(yaml, Files.readString(cfg))
            }
        }

    @Test
    fun rulePlanRecordsDisabledExcludedEmptyAndUnknownDefinitions() =
        withProject { project ->
            val base = config()
            val rule =
                object : Rule {
                    override val id = "fixture.check"

                    override fun evaluate(
                        facts: FactIndex,
                        rule: RuleDef,
                        config: ShamashAsmConfigV1,
                    ): List<Finding> = listOf(Finding(id, "measured", "", FindingSeverity.ERROR, classFqn = "demo.Owner"))
                }
            val registry =
                object : RuleRegistry {
                    override fun all(): List<Rule> = listOf(rule)

                    override fun byId(ruleId: String): Rule? = rule.takeIf { it.id == ruleId }
                }
            val engine = ShamashAsmEngine(registry)
            val definition = RuleDef("fixture", "check", null, true, FindingSeverity.ERROR, null, emptyMap())
            val scope = RuleScope(null, listOf("excluded"), null, null, null, null)
            val definitions =
                listOf(
                    definition.copy(enabled = false),
                    definition.copy(name = "missing"),
                    definition.copy(roles = emptyList()),
                    definition.copy(roles = listOf("active", "excluded"), scope = scope),
                )
            val cfg =
                base.copy(
                    project = base.project.copy(validation = base.project.validation.copy(unknownRule = UnknownRulePolicy.WARN)),
                    rules = definitions,
                    export = base.export.copy(artifacts = ExportArtifactsConfig(rulePlan = ExportToggleArtifactConfig(true))),
                )
            val result = engine.analyze(project, "fixture", cfg, FactIndex.empty())
            assertTrue(result.isSuccess, result.errors.toString())
            assertEquals("fixture.check.active", result.findings.single().ruleId)
            val plan = assertNotNull(result.export?.rulePlanPath)
            val tree = ObjectMapper().readTree(plan.toFile())
            val statuses = tree.findValuesAsText("status").toSet()
            assertEquals(setOf("DISABLED", "NOT_FOUND", "NO_ROLES", "EXCLUDED", "EXECUTED"), statuses)
            assertEquals(1, result.summary.ruleStats.executedRuleInstances)
            assertEquals(1, result.summary.ruleStats.skippedRuleInstances)
        }

    @Test
    fun baselineUsesClassIdentityWhenNoFilePathExists() =
        withProject { project ->
            val base = config()
            val rule =
                object : Rule {
                    override val id = "fixture.check"

                    override fun evaluate(
                        facts: FactIndex,
                        rule: RuleDef,
                        config: ShamashAsmConfigV1,
                    ): List<Finding> =
                        listOf(
                            Finding(id, "named", "", FindingSeverity.ERROR, classFqn = "demo.Owner"),
                            Finding(id, "anonymous", "", FindingSeverity.WARNING),
                        )
                }
            val registry =
                object : RuleRegistry {
                    override fun all(): List<Rule> = listOf(rule)

                    override fun byId(ruleId: String): Rule? = rule.takeIf { it.id == ruleId }
                }
            val engine = ShamashAsmEngine(registry)
            val cfg =
                base.copy(
                    rules = listOf(RuleDef("fixture", "check", null, true, FindingSeverity.ERROR, null, emptyMap())),
                    export = base.export.copy(enabled = false),
                    baseline = base.baseline.copy(mode = BaselineMode.GENERATE),
                )
            val generated = engine.analyze(project, "fixture", cfg, FactIndex.empty())
            assertTrue(generated.isSuccess, generated.errors.toString())
            assertEquals(2, generated.findings.size)
            val verify = cfg.copy(baseline = cfg.baseline.copy(mode = BaselineMode.VERIFY))
            val verified = engine.analyze(project, "fixture", verify, FactIndex.empty())
            assertTrue(verified.isSuccess, verified.errors.toString())
            assertTrue(verified.findings.isEmpty())
        }

    private fun owner(name: String): ClassFact =
        ClassFact(
            TypeRef.fromInternalName(name),
            Opcodes.ACC_PUBLIC,
            null,
            emptySet(),
            emptySet(),
            false,
            SourceLocation(OriginKind.DIR_CLASS, "classes/" + name + ".class"),
        )

    private fun edge(
        from: ClassFact,
        to: ClassFact,
    ): DependencyEdge = DependencyEdge(from.type, to.type, DependencyKind.METHOD_CALL, from.location)

    private fun config(): ShamashAsmConfigV1 = assertNotNull(ConfigValidation.loadAndValidateV1(starterYaml().reader()).config)

    private fun starterYaml(): String =
        requireNotNull(ProjectLayout::class.java.getResourceAsStream(ProjectLayout.STARTER_YML)).reader().use { it.readText() }

    private fun withProject(action: (Path) -> Unit) {
        val project = Files.createTempDirectory("shamash-boundary-matrix")
        try {
            action(project)
        } finally {
            project.toFile().deleteRecursively()
        }
    }
}
