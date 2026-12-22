/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.artifacts.baseline

import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.contract.FindingSeverity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class BaselineFingerprintTest {
    @Test
    fun sha256Hex_isDeterministic_overDataOrdering_andIgnoresMessageText() {
        val path = "src/Main.kt"

        val f1 =
            Finding(
                ruleId = "R1",
                message = "human readable text A",
                filePath = "/tmp/project/$path",
                severity = FindingSeverity.ERROR,
                startOffset = 10,
                endOffset = 20,
                data = linkedMapOf("b" to "2", "a" to "1"),
            )

        val f2 =
            Finding(
                ruleId = "R1",
                message = "human readable text B (should not matter)",
                filePath = "/tmp/project/$path",
                severity = FindingSeverity.ERROR,
                startOffset = 10,
                endOffset = 20,
                data = linkedMapOf("a" to "1", "b" to "2"),
            )

        val fp1 = BaselineFingerprint.sha256Hex(f1, path)
        val fp2 = BaselineFingerprint.sha256Hex(f2, path)

        assertEquals(fp1, fp2)
    }

    @Test
    fun sha256Hex_cyclicDependencyIsIdentifiedByItsEndsNotByTheClassThatCreatesIt() {
        val dependency =
            Finding(
                ruleId = "graph.noCycles",
                message = "Cycle through A and B",
                filePath = "classes/com/example/A.class",
                severity = FindingSeverity.ERROR,
                data =
                    mapOf(
                        "granularity" to "class",
                        "includeExternal" to "false",
                        "from" to "com.example.A",
                        "to" to "com.example.B",
                    ),
            )
        val sameDependency = dependency.copy(message = "A longer cycle", filePath = "classes/com/example/Unrelated.class")

        val original = BaselineFingerprint.sha256Hex(dependency, dependency.filePath)

        assertEquals(original, BaselineFingerprint.sha256Hex(sameDependency, sameDependency.filePath))

        val scoped = dependency.copy(ruleId = "graph.noCycles.controller")
        val scopedSame = sameDependency.copy(ruleId = "graph.noCycles.controller")
        assertEquals(
            BaselineFingerprint.sha256Hex(scoped, scoped.filePath),
            BaselineFingerprint.sha256Hex(scopedSame, scopedSame.filePath),
        )
        assertNotEquals(original, BaselineFingerprint.sha256Hex(scoped, scoped.filePath))
        for (change in listOf(
            "from" to "com.example.C",
            "to" to "com.example.C",
            "granularity" to "package",
            "includeExternal" to "true",
        )) {
            val changed = dependency.copy(data = dependency.data + change)
            assertNotEquals(original, BaselineFingerprint.sha256Hex(changed, dependency.filePath), change.toString())
        }
        assertNotEquals(original, BaselineFingerprint.sha256Hex(dependency.copy(severity = FindingSeverity.WARNING), dependency.filePath))
    }

    @Test
    fun distinctClassesAndMembersInOneContainerDoNotShareBaselineEntries() {
        val original = Finding("team.entry", "m", "lib.jar", FindingSeverity.ERROR, "demo.A", "main")
        val coordinator = BaselineCoordinator()
        val root =
            java.nio.file.Path
                .of(".")
                .toAbsolutePath()
        val variants = listOf(original, original.copy(classFqn = "demo.B"), original.copy(memberName = "another"))
        assertEquals(3, coordinator.computeFingerprints(root, variants).size)
        assertEquals(
            coordinator.computeFingerprints(root, listOf(original)),
            coordinator.computeFingerprints(root, listOf(original.copy(message = "edited", classFqn = " demo.A ", memberName = "main "))),
        )
    }

    @Test
    fun sha256Hex_exampleListsDoNotIdentifyAFinding() {
        for (rule in listOf("metrics.maxMethodsPerClass", "arch.forbiddenRoleDependencies", "api.maxPublicTypes", "team.custom")) {
            val finding =
                Finding(
                    ruleId = rule,
                    message = "m",
                    filePath = "classes/com/example/A.class",
                    severity = FindingSeverity.ERROR,
                    data = mapOf("count" to "61", "examples" to "a,b,c", "examplesTruncated" to "true"),
                )
            val original = BaselineFingerprint.sha256Hex(finding, finding.filePath)

            val renamed = finding.copy(data = finding.data + ("examples" to "a,b,renamed"))
            assertEquals(original, BaselineFingerprint.sha256Hex(renamed, finding.filePath), rule)
            val shorter = finding.copy(data = mapOf("count" to "61"))
            assertEquals(original, BaselineFingerprint.sha256Hex(shorter, finding.filePath), rule)
        }
    }

    @Test
    fun limitRulesKeepTheMeasuredValueInTheEntryAndOutOfTheFingerprint() {
        val limits =
            mapOf(
                "graph.maxCycles" to "count",
                "graph.maxDependencyDensity" to "density",
                "graph.maxEdgeCount" to "count",
                "metrics.maxFanIn" to "count",
                "metrics.maxFanOut" to "count",
                "metrics.maxPackageSpread" to "count",
                "metrics.maxMethodsPerClass" to "count",
                "metrics.maxFieldsPerClass" to "count",
                "api.maxPublicTypes" to "count",
            )
        for ((name, key) in limits) {
            for (rule in listOf(name, "$name.api")) {
                val finding =
                    Finding(
                        ruleId = rule,
                        message = "m",
                        filePath = "classes/com/example/A.class",
                        severity = FindingSeverity.ERROR,
                        classFqn = "com.example.A",
                        data = mapOf(key to "0.5", "max" to "0.1", "nodes" to "4", "edges" to "6", "node" to "com.example"),
                    )
                val fingerprint = BaselineFingerprint.sha256Hex(finding, finding.filePath)

                assertEquals("$fingerprint:0.5", BaselineFingerprint.entry(finding, finding.filePath), rule)
                for (change in listOf(key to "0.4", key to "61", "max" to "0.2", "nodes" to "5", "edges" to "7")) {
                    val changed = finding.copy(data = finding.data + change)
                    assertEquals(fingerprint, BaselineFingerprint.sha256Hex(changed, finding.filePath), "$rule $change")
                }
                val lower = finding.copy(data = finding.data + (key to "0.4"))
                assertEquals("$fingerprint:0.4", BaselineFingerprint.entry(lower, finding.filePath), rule)
                val elsewhere = finding.copy(data = finding.data + ("node" to "other"))
                assertNotEquals(fingerprint, BaselineFingerprint.sha256Hex(elsewhere, finding.filePath), rule)
                val relaxed = finding.copy(severity = FindingSeverity.WARNING)
                assertNotEquals(fingerprint, BaselineFingerprint.sha256Hex(relaxed, finding.filePath), rule)
            }
        }
    }

    @Test
    fun aFindingWithoutAMeasuredValueKeepsEveryDataEntryInItsFingerprint() {
        val path = "classes/com/example/A.class"
        val others =
            listOf(
                "team.custom",
                "arch.forbiddenRoleDependencies",
                "graph.noCycles",
                "metrics.maxMethodsPerClassAndRole",
                "custom.metrics.maxFanIn",
            )
        for (rule in others) {
            val finding = Finding(rule, "m", path, FindingSeverity.ERROR, data = mapOf("count" to "3", "max" to "2"))
            val fingerprint = BaselineFingerprint.sha256Hex(finding, path)

            assertEquals(fingerprint, BaselineFingerprint.entry(finding, path), rule)
            for (change in listOf("count" to "4", "max" to "1")) {
                val changed = finding.copy(data = finding.data + change)
                assertNotEquals(fingerprint, BaselineFingerprint.sha256Hex(changed, path), "$rule $change")
            }
        }
        for (value in listOf("many", "", "-1", "NaN", "061")) {
            val unmeasured =
                Finding("metrics.maxMethodsPerClass", "m", path, FindingSeverity.ERROR, data = mapOf("count" to value, "max" to "2"))
            val fingerprint = BaselineFingerprint.sha256Hex(unmeasured, path)

            assertEquals(fingerprint, BaselineFingerprint.entry(unmeasured, path), value)
            val changed = unmeasured.copy(data = unmeasured.data + ("max" to "3"))
            assertNotEquals(fingerprint, BaselineFingerprint.sha256Hex(changed, path), value)
        }
        val withoutData = Finding("graph.maxEdgeCount", "m", path, FindingSeverity.ERROR)
        assertEquals(BaselineFingerprint.sha256Hex(withoutData, path), BaselineFingerprint.entry(withoutData, path))
    }

    @Test
    fun sha256Hex_transitiveRoleDependencyIsBetweenRolesNotInAFile() {
        val link =
            Finding(
                ruleId = "arch.forbiddenRoleDependencies",
                message = "m",
                filePath = "classes/app/api/Orders.class",
                severity = FindingSeverity.ERROR,
                classFqn = "app.api.Orders",
                data = mapOf("fromRole" to "api", "toRole" to "storage", "mode" to "transitive", "from" to "api", "to" to "domain"),
            )
        val original = BaselineFingerprint.sha256Hex(link, link.filePath)

        assertEquals(original, BaselineFingerprint.sha256Hex(link.copy(classFqn = "app.api.Accounts"), "classes/app/api/Accounts.class"))
        val scoped = link.copy(ruleId = "arch.forbiddenRoleDependencies.api")
        assertEquals(
            BaselineFingerprint.sha256Hex(scoped, scoped.filePath),
            BaselineFingerprint.sha256Hex(scoped, "classes/app/api/Accounts.class"),
        )
        val next = link.copy(data = link.data + mapOf("from" to "domain", "to" to "storage"))
        assertNotEquals(original, BaselineFingerprint.sha256Hex(next, link.filePath))

        val direct = link.copy(data = mapOf("fromRole" to "api", "toRole" to "storage", "mode" to "direct", "dependency" to "app.Store"))
        assertNotEquals(
            BaselineFingerprint.sha256Hex(direct, direct.filePath),
            BaselineFingerprint.sha256Hex(direct, "classes/app/api/Accounts.class"),
        )
        val another = direct.copy(data = direct.data + ("dependency" to "app.OtherStore"))
        assertNotEquals(
            BaselineFingerprint.sha256Hex(direct, direct.filePath),
            BaselineFingerprint.sha256Hex(another, direct.filePath),
        )
        val otherRule = link.copy(ruleId = "arch.allowedRoleDependencies")
        assertNotEquals(
            BaselineFingerprint.sha256Hex(otherRule, otherRule.filePath),
            BaselineFingerprint.sha256Hex(otherRule, "classes/app/api/Accounts.class"),
        )
    }

    @Test
    fun sha256Hex_graphLevelRulesIgnoreTheClassTheyAreAttachedTo() {
        val rules =
            listOf(
                "graph.noCycles",
                "graph.maxCycles",
                "graph.maxDependencyDensity",
                "graph.maxEdgeCount",
                "metrics.maxFanIn",
                "metrics.maxFanOut",
                "metrics.maxPackageSpread",
                "api.maxPublicTypes",
            )
        for (rule in rules + rules.map { "$it.api" }) {
            val finding =
                Finding(
                    ruleId = rule,
                    message = "m",
                    filePath = "classes/com/example/A.class",
                    severity = FindingSeverity.ERROR,
                    classFqn = "com.example.A",
                    data = mapOf("node" to "com.example", "count" to "3", "max" to "2"),
                )
            val original = BaselineFingerprint.sha256Hex(finding, finding.filePath)

            assertEquals(original, BaselineFingerprint.sha256Hex(finding.copy(classFqn = "aaa.First"), "classes/aaa/First.class"), rule)
            val elsewhere = finding.copy(data = finding.data + ("node" to "other"))
            assertNotEquals(original, BaselineFingerprint.sha256Hex(elsewhere, finding.filePath), rule)
            // A cycle has no measured value, and a density finding keeps its own in "density".
            val measured = !rule.startsWith("graph.noCycles") && !rule.startsWith("graph.maxDependencyDensity")
            for (change in listOf("count" to "4", "max" to "1")) {
                val changed = finding.copy(data = finding.data + change)
                assertEquals(measured, original == BaselineFingerprint.sha256Hex(changed, finding.filePath), "$rule $change")
            }
            assertNotEquals(original, BaselineFingerprint.sha256Hex(finding.copy(severity = FindingSeverity.WARNING), finding.filePath))
        }
        val byRule = rules.map { BaselineFingerprint.sha256Hex(Finding(it, "m", "A.class", FindingSeverity.ERROR), "A.class") }
        assertEquals(rules.size, byRule.toSet().size)
    }

    @Test
    fun sha256Hex_rulesWithSimilarNamesStayBoundToTheirFile() {
        val rules = listOf("metrics.maxFanOutPerClass", "graph.maxCyclesPerRole", "custom.graph.maxCycles", "metrics.maxMethodsPerClass")
        for (rule in rules) {
            val finding = Finding(rule, "m", "classes/com/example/A.class", FindingSeverity.ERROR, data = mapOf("count" to "3"))

            assertNotEquals(
                BaselineFingerprint.sha256Hex(finding, finding.filePath),
                BaselineFingerprint.sha256Hex(finding, "classes/aaa/First.class"),
                rule,
            )
        }
    }

    @Test
    fun sha256Hex_otherRulesStillHashPathAndEveryDataEntry() {
        val finding =
            Finding(
                ruleId = "arch.forbiddenRoleDependencies",
                message = "m",
                filePath = "classes/com/example/A.class",
                severity = FindingSeverity.ERROR,
                data = mapOf("dependency" to "com.example.Store"),
            )
        val original = BaselineFingerprint.sha256Hex(finding, finding.filePath)

        assertNotEquals(original, BaselineFingerprint.sha256Hex(finding, "classes/com/example/B.class"))
        assertNotEquals(
            original,
            BaselineFingerprint.sha256Hex(finding.copy(data = mapOf("dependency" to "com.example.OtherStore")), finding.filePath),
        )
    }

    @Test
    fun sha256Hex_changesWhenIdentityFieldsChange() {
        val path = "src/Main.kt"

        val base =
            Finding(
                ruleId = "R1",
                message = "msg",
                filePath = "/tmp/project/$path",
                severity = FindingSeverity.ERROR,
                startOffset = 10,
                endOffset = 20,
                data = mapOf("k" to "v"),
            )

        val differentRule = base.copy(ruleId = "R2")
        val differentSeverity = base.copy(severity = FindingSeverity.WARNING)
        val differentOffsets = base.copy(startOffset = 11)
        val differentData = base.copy(data = mapOf("k" to "vv"))

        val fp = BaselineFingerprint.sha256Hex(base, path)

        assertNotEquals(fp, BaselineFingerprint.sha256Hex(differentRule, path))
        assertNotEquals(fp, BaselineFingerprint.sha256Hex(differentSeverity, path))
        assertNotEquals(fp, BaselineFingerprint.sha256Hex(differentOffsets, path))
        assertNotEquals(fp, BaselineFingerprint.sha256Hex(differentData, path))
    }
}
