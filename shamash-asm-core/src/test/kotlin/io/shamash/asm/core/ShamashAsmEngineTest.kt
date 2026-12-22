/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import io.shamash.artifacts.baseline.OutdatedBaselineException
import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.artifacts.report.layout.ExportOutputLayout
import io.shamash.asm.core.config.schema.v1.model.AnalysisConfig
import io.shamash.asm.core.config.schema.v1.model.BaselineConfig
import io.shamash.asm.core.config.schema.v1.model.BaselineMode
import io.shamash.asm.core.config.schema.v1.model.BytecodeConfig
import io.shamash.asm.core.config.schema.v1.model.ExportAnalysisArtifactsConfig
import io.shamash.asm.core.config.schema.v1.model.ExportArtifactsConfig
import io.shamash.asm.core.config.schema.v1.model.ExportConfig
import io.shamash.asm.core.config.schema.v1.model.ExportFactsArtifactConfig
import io.shamash.asm.core.config.schema.v1.model.ExportFactsFormat
import io.shamash.asm.core.config.schema.v1.model.ExportFormat
import io.shamash.asm.core.config.schema.v1.model.ExportToggleArtifactConfig
import io.shamash.asm.core.config.schema.v1.model.GlobSet
import io.shamash.asm.core.config.schema.v1.model.GodClassScoringConfig
import io.shamash.asm.core.config.schema.v1.model.Granularity
import io.shamash.asm.core.config.schema.v1.model.GraphsConfig
import io.shamash.asm.core.config.schema.v1.model.HotspotsConfig
import io.shamash.asm.core.config.schema.v1.model.OverallScoringConfig
import io.shamash.asm.core.config.schema.v1.model.ProjectConfig
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.ScanConfig
import io.shamash.asm.core.config.schema.v1.model.ScanScope
import io.shamash.asm.core.config.schema.v1.model.ScoreModel
import io.shamash.asm.core.config.schema.v1.model.ScoringConfig
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.config.schema.v1.model.UnknownRulePolicy
import io.shamash.asm.core.config.schema.v1.model.ValidationConfig
import io.shamash.asm.core.engine.EngineError
import io.shamash.asm.core.engine.ShamashAsmEngine
import io.shamash.asm.core.engine.rules.Rule
import io.shamash.asm.core.engine.rules.RuleRegistry
import io.shamash.asm.core.facts.query.FactIndex
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ShamashAsmEngineTest {
    private class AlwaysFindingRule(
        private val findingPath: String = "",
    ) : Rule {
        override val id: String = "test.alwaysFinding"

        override fun evaluate(
            facts: FactIndex,
            rule: RuleDef,
            config: ShamashAsmConfigV1,
        ): List<Finding> =
            listOf(
                Finding(
                    ruleId = id,
                    message = "boom",
                    filePath = findingPath,
                    severity = FindingSeverity.ERROR,
                    classFqn = "com.example.Foo",
                ),
            )
    }

    private class SingleRuleRegistry(
        private val rule: Rule,
    ) : RuleRegistry {
        override fun all(): List<Rule> = listOf(rule)

        override fun byId(ruleId: String): Rule? = if (ruleId.trim() == rule.id) rule else null
    }

    @Test
    fun `engine runs configured rules, normalizes findings and reports stats`() {
        val project = Files.createTempDirectory("shamash-asm-engine")
        try {
            val rule = AlwaysFindingRule()
            val engine = ShamashAsmEngine(registry = SingleRuleRegistry(rule))

            val config =
                minimalConfig(
                    projectName = "demo",
                    rules =
                        listOf(
                            RuleDef(
                                type = "test",
                                name = "alwaysFinding",
                                roles = null,
                                enabled = true,
                                severity = FindingSeverity.ERROR,
                                scope = null,
                                params = emptyMap(),
                            ),
                        ),
                    baselineMode = BaselineMode.NONE,
                    exportEnabled = false,
                )

            val res = engine.analyze(projectBasePath = project, projectName = "demo", config = config, facts = FactIndex.empty())

            assertTrue(res.isSuccess, "engine should succeed; errors: ${res.errors}")
            assertEquals(1, res.findings.size)

            val f = res.findings.single()
            assertEquals("test.alwaysFinding", f.ruleId)
            assertTrue(f.filePath.contains("com.example.Foo"))

            val stats = res.summary.ruleStats
            assertEquals(1, stats.configuredRules)
            assertEquals(1, stats.executedRules)
            assertEquals(0, stats.skippedRules)
            assertEquals(1, stats.executedRuleInstances)
            assertEquals(0, stats.notFoundRuleInstances)
            assertEquals(0, stats.failedRuleInstances)
        } finally {
            project.toFile().deleteRecursively()
        }
    }

    @Test
    fun `engine export result carries sidecar artifact paths when export artifacts are enabled`() {
        val project = Files.createTempDirectory("shamash-asm-engine-export")
        try {
            val rule = AlwaysFindingRule()
            val engine = ShamashAsmEngine(registry = SingleRuleRegistry(rule))

            val config =
                minimalConfig(
                    projectName = "demo",
                    rules =
                        listOf(
                            RuleDef(
                                type = "test",
                                name = "alwaysFinding",
                                roles = null,
                                enabled = true,
                                severity = FindingSeverity.ERROR,
                                scope = null,
                                params = emptyMap(),
                            ),
                        ),
                    baselineMode = BaselineMode.NONE,
                    exportEnabled = true,
                    exportArtifacts =
                        ExportArtifactsConfig(
                            facts = ExportFactsArtifactConfig(enabled = true, format = ExportFactsFormat.JSONL_GZ),
                            roles = ExportToggleArtifactConfig(enabled = true),
                            rulePlan = ExportToggleArtifactConfig(enabled = true),
                            analysis =
                                ExportAnalysisArtifactsConfig(
                                    enabled = true,
                                    graphs = true,
                                    hotspots = true,
                                    scoring = true,
                                ),
                        ),
                )

            val res = engine.analyze(projectBasePath = project, projectName = "demo", config = config, facts = FactIndex.empty())

            assertTrue(res.isSuccess, "engine should succeed; errors: ${res.errors}")
            val exp = assertNotNull(res.export, "export must be present when export.enabled=true")

            assertTrue(Files.exists(exp.outputDir.resolve(ExportOutputLayout.JSON_FILE_NAME)))

            assertEquals(exp.outputDir.resolve(ExportOutputLayout.FACTS_JSONL_GZ_FILE_NAME), exp.factsPath)
            assertNotNull(exp.factsPath)
            assertTrue(Files.exists(exp.factsPath))
            assertTrue(Files.size(exp.factsPath) > 0L)
            assertEquals(exp.outputDir.resolve(ExportOutputLayout.ROLES_JSON_FILE_NAME), exp.rolesPath)
            assertEquals(exp.outputDir.resolve(ExportOutputLayout.RULE_PLAN_JSON_FILE_NAME), exp.rulePlanPath)
            val rulePlan = assertNotNull(exp.rulePlanPath)
            assertTrue(Files.exists(rulePlan))
            val rules = jacksonObjectMapper().readTree(rulePlan.toFile())
            assertEquals("shamash.rules.plan", rules["schemaId"].asText())
            assertEquals(1, rules["schemaVersion"].asInt())
            assertEquals("test.alwaysFinding", rules["rules"][0]["ruleId"].asText())
            assertEquals("EXECUTED", rules["rules"][0]["status"].asText())
            assertEquals(1, rules["rules"][0]["findingsProduced"].asInt())
            assertEquals(exp.outputDir.resolve(ExportOutputLayout.ANALYSIS_GRAPHS_JSON_FILE_NAME), exp.analysisGraphsPath)
            assertEquals(exp.outputDir.resolve(ExportOutputLayout.ANALYSIS_HOTSPOTS_JSON_FILE_NAME), exp.analysisHotspotsPath)
            assertEquals(exp.outputDir.resolve(ExportOutputLayout.ANALYSIS_SCORES_JSON_FILE_NAME), exp.analysisScoresPath)

            assertNotNull(exp.analysisGraphsPath)
            assertNotNull(exp.analysisHotspotsPath)
            assertNotNull(exp.analysisScoresPath)
            assertTrue(Files.exists(exp.analysisGraphsPath))
            assertTrue(Files.exists(exp.analysisHotspotsPath))
            assertTrue(Files.exists(exp.analysisScoresPath))
            assertTrue(Files.size(exp.analysisGraphsPath) > 0L)
            assertTrue(Files.size(exp.analysisHotspotsPath) > 0L)
            assertTrue(Files.size(exp.analysisScoresPath) > 0L)
        } finally {
            project.toFile().deleteRecursively()
        }
    }

    @Test
    fun `rule plan records disabled and unknown rules without claiming execution`() {
        withBaselineProject { project ->
            val disabled = RuleDef("test", "alwaysFinding", null, false, FindingSeverity.ERROR, null, emptyMap())
            val missing = RuleDef("test", "missing", null, true, FindingSeverity.ERROR, null, emptyMap())
            val config =
                minimalConfig(
                    projectName = "demo",
                    rules = listOf(disabled, missing),
                    baselineMode = BaselineMode.NONE,
                    exportEnabled = true,
                    exportArtifacts = ExportArtifactsConfig(rulePlan = ExportToggleArtifactConfig(enabled = true)),
                )
            val result =
                ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule()))
                    .analyze(project, "demo", config, FactIndex.empty())
            assertTrue(result.isSuccess, result.errors.toString())
            val path = assertNotNull(assertNotNull(result.export).rulePlanPath)
            val rules = jacksonObjectMapper().readTree(path.toFile())["rules"]
            assertEquals(2, rules.size())
            assertEquals("DISABLED", rules[0]["status"].asText())
            assertEquals("NOT_FOUND", rules[1]["status"].asText())
        }
    }

    @Test
    fun `rule failure cannot create or replace a baseline`() {
        for (existing in listOf(false, true)) {
            withBaselineProject { project ->
                val baseline = project.resolve(".shamash/baseline.json")
                val previous = "{\"version\":1,\"fingerprints\":[\"existing\"]}\n".toByteArray()
                if (existing) {
                    Files.createDirectories(baseline.parent)
                    Files.write(baseline, previous)
                }
                val broken =
                    object : Rule {
                        override val id = "test.alwaysFinding"

                        override fun evaluate(
                            facts: FactIndex,
                            rule: RuleDef,
                            config: ShamashAsmConfigV1,
                        ): List<Finding> = error("rule failed")
                    }
                val result =
                    ShamashAsmEngine(SingleRuleRegistry(broken)).analyze(
                        project,
                        "demo",
                        baselineConfig(exportEnabled = false),
                        FactIndex.empty(),
                    )

                assertFalse(result.isSuccess)
                assertTrue(result.errors.any { it.code == EngineError.Code.RULE_EXECUTION_FAILED })
                assertTrue(result.errors.any { it.code == EngineError.Code.BASELINE_FAILED })
                if (existing) {
                    assertContentEquals(previous, Files.readAllBytes(baseline))
                } else {
                    assertFalse(Files.exists(baseline))
                }
            }
        }
    }

    @Test
    fun `export failure preserves the previous baseline`() {
        withBaselineProject { project ->
            val baseline = project.resolve(".shamash/baseline.json")
            Files.createDirectories(baseline.parent)
            val previous = "previous baseline".toByteArray()
            Files.write(baseline, previous)
            Files.writeString(project.resolve(".shamash/reports"), "blocks the output directory")

            val result =
                ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule())).analyze(
                    project,
                    "demo",
                    baselineConfig(exportEnabled = true),
                    FactIndex.empty(),
                )

            assertFalse(result.isSuccess)
            assertTrue(result.errors.any { it.code == EngineError.Code.EXPORT_FAILED })
            assertTrue(result.errors.any { it.code == EngineError.Code.BASELINE_FAILED })
            assertContentEquals(previous, Files.readAllBytes(baseline))
        }
    }

    @Test
    fun `failed baseline activation restores previously completed reports and user files`() {
        withBaselineProject { project ->
            val output = Files.createDirectories(project.resolve(".shamash/reports/asm"))
            val oldJson = output.resolve(ExportOutputLayout.JSON_FILE_NAME)
            val oldXml = output.resolve(ExportOutputLayout.XML_FILE_NAME)
            Files.writeString(oldJson, "last-complete-json")
            Files.writeString(oldXml, "last-complete-xml")
            Files.writeString(output.resolve("notes.txt"), "personal-notes")
            val baseline = Files.createDirectories(project.resolve(".shamash/baseline.json"))
            Files.writeString(baseline.resolve("keep"), "existing-baseline-directory")

            val result =
                ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule())).analyze(
                    project,
                    "demo",
                    baselineConfig(exportEnabled = true),
                    FactIndex.empty(),
                )

            assertFalse(result.isSuccess)
            assertEquals(null, result.export)
            assertTrue(result.errors.any { it.code == EngineError.Code.BASELINE_FAILED }, result.errors.toString())
            assertEquals("false", result.errors.single { it.code == EngineError.Code.BASELINE_FAILED }.details["reportRollbackFailed"])
            assertFalse(result.errors.any { it.code == EngineError.Code.EXPORT_FAILED }, result.errors.toString())
            assertEquals("last-complete-json", Files.readString(oldJson))
            assertEquals("last-complete-xml", Files.readString(oldXml))
            assertEquals("personal-notes", Files.readString(output.resolve("notes.txt")))
            assertEquals("existing-baseline-directory", Files.readString(baseline.resolve("keep")))
            assertNoBaselineTemps(project)
            assertNoPublisherTemps(project)
        }
    }

    @Test
    fun `failed baseline activation without old reports leaves no new published reports`() {
        withBaselineProject { project ->
            val baseline = Files.createDirectories(project.resolve(".shamash/baseline.json"))
            Files.writeString(baseline.resolve("keep"), "sentinel")
            val output = project.resolve(".shamash/reports/asm")

            val result =
                ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule())).analyze(
                    project,
                    "demo",
                    baselineConfig(exportEnabled = true),
                    FactIndex.empty(),
                )

            assertFalse(result.isSuccess)
            assertEquals(null, result.export)
            assertTrue(result.errors.any { it.code == EngineError.Code.BASELINE_FAILED }, result.errors.toString())
            assertFalse(Files.exists(output))
            assertEquals("sentinel", Files.readString(baseline.resolve("keep")))
            assertNoBaselineTemps(project)
            assertNoPublisherTemps(project)
        }
    }

    @Test
    fun `baseline inside report directory is committed with the generation`() {
        withBaselineProject { project ->
            val output = Files.createDirectories(project.resolve(".shamash/reports/asm"))
            Files.writeString(output.resolve("notes.txt"), "unrelated")
            val config =
                baselineConfig(exportEnabled = true)
                    .copy(baseline = BaselineConfig(BaselineMode.GENERATE, ".shamash/reports/asm/baseline.json"))

            val result =
                ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule())).analyze(
                    project,
                    "demo",
                    config,
                    FactIndex.empty(),
                )

            assertTrue(result.isSuccess, result.errors.toString())
            assertTrue(assertNotNull(result.export).baselineWritten)
            assertTrue(Files.readString(output.resolve("baseline.json")).contains("\"fingerprints\""))
            assertEquals("unrelated", Files.readString(output.resolve("notes.txt")))
            assertNoPublisherTemps(project)
        }
    }

    @Test
    fun `baseline path cannot overwrite a managed report`() {
        withBaselineProject { project ->
            val output = Files.createDirectories(project.resolve(".shamash/reports/asm"))
            val existing = output.resolve(ExportOutputLayout.JSON_FILE_NAME)
            Files.writeString(existing, "existing-report")
            val config =
                baselineConfig(exportEnabled = true).copy(
                    baseline =
                        BaselineConfig(
                            BaselineMode.GENERATE,
                            ".shamash/reports/asm/${ExportOutputLayout.JSON_FILE_NAME}",
                        ),
                )

            val result =
                ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule())).analyze(
                    project,
                    "demo",
                    config,
                    FactIndex.empty(),
                )

            assertFalse(result.isSuccess)
            assertEquals(null, result.export)
            assertTrue(result.errors.any { it.code == EngineError.Code.EXPORT_FAILED }, result.errors.toString())
            assertTrue(result.errors.any { it.code == EngineError.Code.BASELINE_FAILED }, result.errors.toString())
            assertEquals("existing-report", Files.readString(existing))
            assertNoPublisherTemps(project)
        }
    }

    @Test
    fun `baseline destination cannot be an ancestor of report output`() {
        withBaselineProject { project ->
            val config =
                baselineConfig(exportEnabled = true).let { original ->
                    original.copy(
                        baseline = BaselineConfig(BaselineMode.GENERATE, ".shamash/reports.json"),
                        export = original.export.copy(outputDir = ".shamash/reports.json/asm"),
                    )
                }
            val result =
                ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule())).analyze(
                    project,
                    "demo",
                    config,
                    FactIndex.empty(),
                )
            assertFalse(result.isSuccess)
            assertTrue(result.errors.any { it.code == EngineError.Code.EXPORT_FAILED }, result.errors.toString())
            assertTrue(result.errors.any { it.code == EngineError.Code.BASELINE_FAILED }, result.errors.toString())
            assertFalse(Files.exists(project.resolve(".shamash/reports.json")))
        }
    }

    @Test
    fun `successful generation records findings and verify leaves the baseline unchanged`() {
        withBaselineProject { project ->
            val baseline = project.resolve(".shamash/baseline.json")
            Files.createDirectories(baseline.parent)
            Files.writeString(baseline, "old baseline")
            val existingTemp = baseline.resolveSibling("baseline.json.tmp")
            Files.writeString(existingTemp, "unrelated file")
            val engine = ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule()))
            val config = baselineConfig(exportEnabled = true)

            val generated = engine.analyze(project, "demo", config, FactIndex.empty())

            assertTrue(generated.isSuccess, generated.errors.toString())
            assertEquals(1, generated.findings.size)
            assertEquals(0, generated.summary.findingStats.acceptedByBaseline)
            assertTrue(assertNotNull(generated.export).baselineWritten)
            val written = Files.readAllBytes(baseline)
            assertEquals("unrelated file", Files.readString(existingTemp))
            Files.delete(existingTemp)
            assertNoBaselineTemps(project)

            val verified =
                engine.analyze(
                    project,
                    "demo",
                    config.copy(baseline = config.baseline.copy(mode = BaselineMode.VERIFY)),
                    FactIndex.empty(),
                )

            assertTrue(verified.isSuccess, verified.errors.toString())
            assertTrue(verified.findings.isEmpty())
            assertEquals(1, verified.summary.findingStats.acceptedByBaseline)
            assertFalse(assertNotNull(verified.export).baselineWritten)
            assertContentEquals(written, Files.readAllBytes(baseline))
        }
    }

    @Test
    fun `verification counts each accepted finding once and keeps the new ones`() {
        withBaselineProject { project ->
            val config = baselineConfig(exportEnabled = false)
            val generated =
                ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule())).analyze(project, "demo", config, FactIndex.empty())
            assertTrue(generated.isSuccess, generated.errors.toString())

            val accepted = generated.findings.single()
            val repeating =
                object : Rule {
                    override val id: String = "test.alwaysFinding"

                    override fun evaluate(
                        facts: FactIndex,
                        rule: RuleDef,
                        config: ShamashAsmConfigV1,
                    ): List<Finding> = listOf(accepted, accepted, accepted.copy(filePath = "", classFqn = "com.example.Added"))
                }
            val verify = config.copy(baseline = config.baseline.copy(mode = BaselineMode.VERIFY))

            val verified = ShamashAsmEngine(SingleRuleRegistry(repeating)).analyze(project, "demo", verify, FactIndex.empty())

            assertTrue(verified.isSuccess, verified.errors.toString())
            assertEquals(listOf("com.example.Added"), verified.findings.map { it.classFqn })
            assertEquals(1, verified.summary.findingStats.acceptedByBaseline)

            val unbaselined =
                ShamashAsmEngine(SingleRuleRegistry(repeating))
                    .analyze(project, "demo", config.copy(baseline = config.baseline.copy(mode = BaselineMode.NONE)), FactIndex.empty())
            assertEquals(2, unbaselined.findings.size)
            assertEquals(0, unbaselined.summary.findingStats.acceptedByBaseline)
        }
    }

    @Test
    fun `malformed baseline fails verification without suppressing findings or changing the file`() {
        val fingerprint = "a".repeat(64)
        val malformed =
            listOf(
                "{\"version\":2,\"fingerprints\":[\"$fingerprint\" \"$fingerprint\"]}",
                "{\"version\":2,\"fingerprints\":[\"$fingerprint\",]}",
                "{\"version\":2,\"fingerprints\":[\"$fingerprint\"],\"version\":2}",
                "{\"version\":2,\"fingerprints\":[\"$fingerprint\"]} extra",
                "{\"version\":2,\"fingerprints\":[\"invalid\"]}",
                "{\"version\":2,\"fingerprints\":[\"$fingerprint:61\",\"$fingerprint:62\"]}",
            )
        for (raw in malformed) {
            withBaselineProject { project ->
                val baseline = project.resolve(".shamash/baseline.json")
                Files.createDirectories(baseline.parent)
                Files.writeString(baseline, raw)
                val config = baselineConfig(exportEnabled = false)
                val verify = config.copy(baseline = config.baseline.copy(mode = BaselineMode.VERIFY))

                val result =
                    ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule()))
                        .analyze(project, "demo", verify, FactIndex.empty())

                assertFalse(result.isSuccess, "Invalid baseline unexpectedly passed: $raw")
                val failure = result.errors.single { it.code == EngineError.Code.BASELINE_FAILED }
                assertTrue(failure.message.startsWith("Baseline handling failed: Invalid baseline JSON: "), failure.message)
                assertEquals(1, result.findings.size, "Malformed baseline suppressed findings: $raw")
                assertEquals(0, result.summary.findingStats.acceptedByBaseline)
                assertEquals(raw, Files.readString(baseline))
            }
        }
    }

    @Test
    fun `baseline of an earlier format fails verification with the reason and hides nothing`() {
        withBaselineProject { project ->
            val config = baselineConfig(exportEnabled = false)
            val engine = ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule()))
            assertTrue(engine.analyze(project, "demo", config, FactIndex.empty()).isSuccess)
            val baseline = project.resolve(".shamash/baseline.json")
            val earlier = Files.readString(baseline).replace("\"version\": 2", "\"version\": 1")
            assertTrue(earlier.contains("\"version\": 1"), earlier)
            Files.writeString(baseline, earlier)

            val result =
                engine.analyze(project, "demo", config.copy(baseline = config.baseline.copy(mode = BaselineMode.VERIFY)), FactIndex.empty())

            assertFalse(result.isSuccess)
            val failure = result.errors.single()
            assertEquals(EngineError.Code.BASELINE_FAILED, failure.code)
            assertEquals(
                "Baseline handling failed: Baseline $baseline was written by an earlier Shamash version, " +
                    "so its entries no longer match. Review the current findings, then replace the baseline.",
                failure.message,
            )
            assertEquals(OutdatedBaselineException::class.qualifiedName, failure.cause?.type)
            assertEquals(1, result.findings.size)
            assertEquals(0, result.summary.findingStats.acceptedByBaseline)
            assertEquals(earlier, Files.readString(baseline))
        }
    }

    @Test
    fun `accepted limit finding stays accepted until its value rises`() {
        class MethodCount(
            private val count: Int,
            private val max: Int = 20,
        ) : Rule {
            override val id: String = "metrics.maxMethodsPerClass"

            override fun evaluate(
                facts: FactIndex,
                rule: RuleDef,
                config: ShamashAsmConfigV1,
            ): List<Finding> =
                listOf(
                    Finding(
                        ruleId = id,
                        message = "Method count ($count) exceeds max ($max) for class 'com.example.Foo'.",
                        filePath = "build/classes/java/main/com/example/Foo.class",
                        severity = FindingSeverity.ERROR,
                        classFqn = "com.example.Foo",
                        data = mapOf("count" to count.toString(), "max" to max.toString()),
                    ),
                )
        }
        withBaselineProject { project ->
            val limit = baselineConfig(exportEnabled = false).rules.single().copy(type = "metrics", name = "maxMethodsPerClass")
            val config = baselineConfig(exportEnabled = false).copy(rules = listOf(limit))
            val verify = config.copy(baseline = config.baseline.copy(mode = BaselineMode.VERIFY))

            fun scan(rule: Rule) = ShamashAsmEngine(SingleRuleRegistry(rule)).analyze(project, "demo", verify, FactIndex.empty())

            val generated = ShamashAsmEngine(SingleRuleRegistry(MethodCount(61))).analyze(project, "demo", config, FactIndex.empty())
            assertTrue(generated.isSuccess, generated.errors.toString())
            val baseline = project.resolve(".shamash/baseline.json")
            val written = Files.readString(baseline)
            assertTrue(Regex("\"[0-9a-f]{64}:61\"").containsMatchIn(written), written)

            for (accepted in listOf(MethodCount(61), MethodCount(60), MethodCount(21, max = 10), MethodCount(61, max = 30))) {
                val result = scan(accepted)
                assertTrue(result.isSuccess, result.errors.toString())
                assertTrue(result.findings.isEmpty(), result.findings.toString())
                assertEquals(1, result.summary.findingStats.acceptedByBaseline)
            }
            val grown = scan(MethodCount(62))
            assertTrue(grown.isSuccess, grown.errors.toString())
            assertEquals(listOf("62"), grown.findings.map { it.data["count"] })
            assertEquals(0, grown.summary.findingStats.acceptedByBaseline)
            assertEquals(written, Files.readString(baseline))
        }
    }

    @Test
    fun `baseline generated with relative or absolute finding path verifies against the other form`() {
        for (generateWithRelativePath in listOf(true, false)) {
            withBaselineProject { project ->
                val relativePath = "build/classes/java/main/com/example/Foo.class"
                val absolutePath = project.resolve(relativePath).toString()
                val generatePath = if (generateWithRelativePath) relativePath else absolutePath
                val verifyPath = if (generateWithRelativePath) absolutePath else relativePath
                val config = baselineConfig(exportEnabled = false)

                val generated =
                    ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule(generatePath)))
                        .analyze(project, "demo", config, FactIndex.empty())

                assertTrue(generated.isSuccess, generated.errors.toString())
                assertEquals(1, generated.findings.size)

                val verified =
                    ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule(verifyPath)))
                        .analyze(
                            project,
                            "demo",
                            config.copy(baseline = config.baseline.copy(mode = BaselineMode.VERIFY)),
                            FactIndex.empty(),
                        )

                assertTrue(verified.isSuccess, verified.errors.toString())
                assertTrue(verified.findings.isEmpty())
            }
        }
    }

    @Test
    fun `failed baseline replacement cleans up its temporary file`() {
        withBaselineProject { project ->
            val baseline = Files.createDirectories(project.resolve(".shamash/baseline.json"))
            val sentinel = baseline.resolve("keep")
            Files.writeString(sentinel, "must remain")

            val result =
                ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule())).analyze(
                    project,
                    "demo",
                    baselineConfig(exportEnabled = false),
                    FactIndex.empty(),
                )

            assertFalse(result.isSuccess)
            assertTrue(result.errors.any { it.code == EngineError.Code.BASELINE_FAILED })
            assertEquals("must remain", Files.readString(sentinel))
            assertNoBaselineTemps(project)
        }
    }

    @Test
    fun `incomplete extraction keeps partial findings but never exports or replaces baseline`() {
        withBaselineProject { project ->
            val exportDir = Files.createDirectories(project.resolve(".shamash/reports/asm"))
            val report = exportDir.resolve(ExportOutputLayout.JSON_FILE_NAME)
            val sarif = exportDir.resolve(ExportOutputLayout.SARIF_FILE_NAME)
            Files.writeString(report, "previous-json")
            Files.writeString(sarif, "previous-sarif")
            Files.writeString(exportDir.resolve("notes.txt"), "user-data")
            val baseline = project.resolve(".shamash/baseline.json")
            Files.writeString(baseline, "previous-baseline")
            val result =
                ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule())).analyzeWithInputErrors(
                    projectBasePath = project,
                    projectName = "demo",
                    config = baselineConfig(exportEnabled = true),
                    facts = FactIndex.empty(),
                    inputErrors = listOf(EngineError.factsExtractionFailed("invalid class in input")),
                )

            assertFalse(result.isSuccess)
            assertEquals(1, result.findings.size)
            assertTrue(result.errors.any { it.code == EngineError.Code.FACTS_EXTRACTION_FAILED })
            assertTrue(result.errors.any { it.code == EngineError.Code.BASELINE_FAILED })
            assertEquals(null, result.export)
            assertEquals("previous-json", Files.readString(report))
            assertEquals("previous-sarif", Files.readString(sarif))
            assertEquals("user-data", Files.readString(exportDir.resolve("notes.txt")))
            assertEquals("previous-baseline", Files.readString(baseline))
        }
    }

    @Test
    fun `rule failure cannot replace previously completed reports`() {
        withBaselineProject { project ->
            val output = Files.createDirectories(project.resolve(".shamash/reports/asm"))
            val report = output.resolve(ExportOutputLayout.JSON_FILE_NAME)
            Files.writeString(report, "old-report")
            val broken =
                object : Rule {
                    override val id: String = "test.alwaysFinding"

                    override fun evaluate(
                        facts: FactIndex,
                        rule: RuleDef,
                        config: ShamashAsmConfigV1,
                    ): List<Finding> = error("custom rule failure")
                }
            val result =
                ShamashAsmEngine(SingleRuleRegistry(broken)).analyze(
                    projectBasePath = project,
                    projectName = "demo",
                    config = baselineConfig(exportEnabled = true),
                    facts = FactIndex.empty(),
                )
            assertFalse(result.isSuccess)
            assertEquals(null, result.export)
            assertTrue(result.errors.any { it.code == EngineError.Code.RULE_EXECUTION_FAILED })
            assertEquals("old-report", Files.readString(report))
            assertFalse(Files.exists(project.resolve(".shamash/baseline.json")))
        }
    }

    @Test
    fun `no-overwrite skips complete report publication but blocks baseline generation`() {
        withBaselineProject { project ->
            val dir = Files.createDirectories(project.resolve(".shamash/reports/asm"))
            val old = dir.resolve(ExportOutputLayout.JSON_FILE_NAME)
            Files.writeString(old, "previous")
            val config = minimalConfig("demo", emptyList(), BaselineMode.NONE, true)
            val noOverwrite = config.copy(export = config.export.copy(overwrite = false))
            val engine = ShamashAsmEngine()
            val complete = engine.analyze(project, "demo", noOverwrite, FactIndex.empty())
            assertTrue(complete.isSuccess, complete.errors.toString())
            assertEquals(null, complete.export)
            assertEquals("previous", Files.readString(old))

            val creating = noOverwrite.copy(baseline = noOverwrite.baseline.copy(mode = BaselineMode.GENERATE))
            val rejected = engine.analyze(project, "demo", creating, FactIndex.empty())
            assertFalse(rejected.isSuccess)
            assertTrue(rejected.errors.any { it.code == EngineError.Code.EXPORT_FAILED })
            assertTrue(rejected.errors.any { it.code == EngineError.Code.BASELINE_FAILED })
            assertEquals("previous", Files.readString(old))
            assertFalse(Files.exists(project.resolve(".shamash/baseline.json")))
        }
    }

    @Test
    fun `missing required analysis sidecar rolls back report publication`() {
        withBaselineProject { project ->
            val config =
                baselineConfig(exportEnabled = true).let { base ->
                    base.copy(
                        analysis =
                            base.analysis.copy(
                                graphs = base.analysis.graphs.copy(enabled = false),
                                hotspots = base.analysis.hotspots.copy(enabled = false),
                                scoring = base.analysis.scoring.copy(enabled = false),
                            ),
                        export =
                            base.export.copy(
                                artifacts =
                                    ExportArtifactsConfig(
                                        analysis =
                                            ExportAnalysisArtifactsConfig(
                                                enabled = true,
                                                graphs = true,
                                                hotspots = false,
                                                scoring = false,
                                            ),
                                    ),
                            ),
                    )
                }
            val destination = Files.createDirectories(project.resolve(".shamash/reports/asm"))
            Files.writeString(destination.resolve(ExportOutputLayout.JSON_FILE_NAME), "old")
            Files.writeString(destination.resolve("notes.txt"), "unrelated")
            val baseline = project.resolve(".shamash/baseline.json")
            Files.writeString(baseline, "baseline")
            val result =
                ShamashAsmEngine(SingleRuleRegistry(AlwaysFindingRule())).analyze(
                    projectBasePath = project,
                    projectName = "demo",
                    config = config,
                    facts = FactIndex.empty(),
                )
            assertFalse(result.isSuccess)
            assertEquals(1, result.findings.size)
            assertEquals(null, result.export)
            assertTrue(result.errors.any { it.code == EngineError.Code.EXPORT_FAILED })
            assertEquals("old", Files.readString(destination.resolve(ExportOutputLayout.JSON_FILE_NAME)))
            assertEquals("unrelated", Files.readString(destination.resolve("notes.txt")))
            assertEquals("baseline", Files.readString(baseline))
            assertFalse(Files.exists(destination.resolve(ExportOutputLayout.ANALYSIS_GRAPHS_JSON_FILE_NAME)))
        }
    }

    @Test
    fun `returned facts include the same classified roles used in exports`() {
        withBaselineProject { project ->
            val cls =
                io.shamash.asm.core.facts.model.ClassFact(
                    type =
                        io.shamash.asm.core.facts.model.TypeRef
                            .fromInternalName("example/Foo"),
                    access = org.objectweb.asm.Opcodes.ACC_PUBLIC,
                    superType = null,
                    interfaces = emptySet(),
                    annotationsFqns = emptySet(),
                    hasMainMethod = false,
                    location =
                        io.shamash.asm.core.facts.model.SourceLocation(
                            io.shamash.asm.core.facts.model.OriginKind.DIR_CLASS,
                            project.resolve("Foo.class").toString(),
                        ),
                )
            val config =
                minimalConfig("demo", emptyList(), BaselineMode.NONE, true).copy(
                    roles =
                        mapOf(
                            "service" to
                                io.shamash.asm.core.config.schema.v1.model.RoleDef(
                                    priority = 1,
                                    description = null,
                                    match =
                                        io.shamash.asm.core.config.schema.v1.model.Matcher
                                            .ClassNameEndsWith("Foo"),
                                ),
                        ),
                    export =
                        minimalConfig("demo", emptyList(), BaselineMode.NONE, true).export.copy(
                            artifacts = ExportArtifactsConfig(roles = ExportToggleArtifactConfig(enabled = true)),
                        ),
                )
            val result =
                ShamashAsmEngine().analyze(
                    projectBasePath = project,
                    projectName = "demo",
                    config = config,
                    facts = FactIndex.empty().copy(classes = listOf(cls)),
                    includeFactsInResult = true,
                )
            assertTrue(result.isSuccess, result.errors.toString())
            assertEquals("service", assertNotNull(result.facts).classToRole["example.Foo"])
            val roles = Files.readString(assertNotNull(assertNotNull(result.export).rolesPath))
            assertTrue(roles.contains("service"), roles)
            assertTrue(roles.contains("example.Foo"), roles)
        }
    }

    private fun baselineConfig(exportEnabled: Boolean): ShamashAsmConfigV1 =
        minimalConfig(
            projectName = "demo",
            rules =
                listOf(
                    RuleDef(
                        type = "test",
                        name = "alwaysFinding",
                        roles = null,
                        enabled = true,
                        severity = FindingSeverity.ERROR,
                        scope = null,
                        params = emptyMap(),
                    ),
                ),
            baselineMode = BaselineMode.GENERATE,
            exportEnabled = exportEnabled,
        )

    private fun assertNoBaselineTemps(project: Path) {
        Files.list(project.resolve(".shamash")).use { paths ->
            assertFalse(paths.anyMatch { it.fileName.toString().endsWith(".tmp") })
        }
    }

    private fun assertNoPublisherTemps(project: Path) {
        val parent = project.resolve(".shamash/reports")
        if (!Files.isDirectory(parent)) return
        Files.list(parent).use { paths ->
            assertFalse(
                paths.anyMatch {
                    it.fileName.toString().startsWith(".shamash-stage-") ||
                        it.fileName.toString().startsWith(".shamash-previous-") ||
                        it.fileName.toString().startsWith(".shamash-discarded-")
                },
            )
        }
    }

    private fun withBaselineProject(action: (Path) -> Unit) {
        val project = Files.createTempDirectory("shamash-baseline-engine")
        try {
            action(project)
        } finally {
            project.toFile().deleteRecursively()
        }
    }

    private fun minimalConfig(
        projectName: String,
        rules: List<RuleDef>,
        baselineMode: BaselineMode,
        exportEnabled: Boolean,
        exportArtifacts: ExportArtifactsConfig? = null,
    ): ShamashAsmConfigV1 =
        ShamashAsmConfigV1(
            version = 1,
            project =
                ProjectConfig(
                    bytecode =
                        BytecodeConfig(
                            roots = listOf("."),
                            outputsGlobs = GlobSet(include = listOf("**/build/classes/**"), exclude = emptyList()),
                            jarGlobs = GlobSet(include = emptyList(), exclude = emptyList()),
                        ),
                    scan =
                        ScanConfig(
                            scope = ScanScope.PROJECT_ONLY,
                            followSymlinks = false,
                            maxClasses = null,
                            maxJarBytes = null,
                            maxClassBytes = null,
                        ),
                    validation = ValidationConfig(unknownRule = UnknownRulePolicy.IGNORE),
                ),
            roles = emptyMap(),
            analysis =
                AnalysisConfig(
                    graphs = GraphsConfig(enabled = true, granularity = Granularity.PACKAGE, includeExternalBuckets = false),
                    hotspots = HotspotsConfig(enabled = true, topN = 10, includeExternal = false),
                    scoring =
                        ScoringConfig(
                            enabled = true,
                            model = ScoreModel.V1,
                            godClass = GodClassScoringConfig(enabled = true, weights = null, thresholds = null),
                            overall = OverallScoringConfig(enabled = true, weights = null, thresholds = null),
                        ),
                ),
            rules = rules,
            exceptions = emptyList(),
            baseline = BaselineConfig(mode = baselineMode, path = ".shamash/baseline.json"),
            export =
                ExportConfig(
                    enabled = exportEnabled,
                    outputDir = ".shamash/reports/asm",
                    formats = listOf(ExportFormat.JSON),
                    overwrite = true,
                    artifacts = exportArtifacts,
                ),
        )
}
