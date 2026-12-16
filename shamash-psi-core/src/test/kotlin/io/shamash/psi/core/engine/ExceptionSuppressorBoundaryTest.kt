/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.engine

import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightFixtureTestCase
import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.psi.core.config.schema.v1.model.ExceptionMatch
import io.shamash.psi.core.config.schema.v1.model.ProjectConfigV1
import io.shamash.psi.core.config.schema.v1.model.ShamashException
import io.shamash.psi.core.config.schema.v1.model.ShamashPsiConfigV1
import io.shamash.psi.core.config.schema.v1.model.SourceGlobsV1
import io.shamash.psi.core.config.schema.v1.model.UnknownRulePolicyV1
import io.shamash.psi.core.config.schema.v1.model.ValidationConfigV1
import io.shamash.psi.core.engine.index.ProjectRoleIndexSnapshot
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExceptionSuppressorBoundaryTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    fun testAllConfiguredMatchersMustAgreeAndExpiredExceptionsDoNotSuppress() {
        val file = myFixture.addFileToProject("demo/Service.java", "package demo; class Service { void work() {} }")
        val finding =
            Finding(
                ruleId = "fixture.rule.service",
                message = "reviewed finding",
                filePath = file.virtualFile.path,
                severity = FindingSeverity.WARNING,
                classFqn = "demo.Service",
                memberName = "work",
            )
        val index =
            ProjectRoleIndexSnapshot(
                mapOf("service" to setOf("demo.Service")),
                mapOf("demo.Service" to "service"),
                mapOf("demo.Service" to setOf("demo.Keep")),
                mapOf("demo.Service" to file.virtualFile.path),
            )
        val match = ExceptionMatch("**/Service.java", "^demo$", "^Service$", "^work$", "^work$", "demo.Keep", null, "service")
        val exception = ShamashException("reviewed", "intentional", LocalDate.MAX, match, listOf(finding.ruleId))

        fun apply(
            ex: ShamashException,
            f: Finding = finding,
            roles: ProjectRoleIndexSnapshot = index,
        ): List<Finding> = ExceptionSuppressor.apply(listOf(f), config(listOf(ex)), roles, file)
        assertTrue(apply(exception).isEmpty())
        assertTrue(apply(exception.copy(expiresOn = null)).isEmpty())
        assertTrue(apply(exception.copy(match = match.copy(hasAnnotation = null, hasAnnotationPrefix = "demo."))).isEmpty())
        assertEquals(listOf(finding), apply(exception.copy(expiresOn = LocalDate.MIN)))
        assertEquals(listOf(finding), apply(exception.copy(suppress = listOf("unrelated"))))
        val mismatches =
            listOf(
                match.copy(fileGlob = "**/Missing.java"),
                match.copy(role = "other"),
                match.copy(packageRegex = "^outside$"),
                match.copy(classNameRegex = "^Other$"),
                match.copy(methodNameRegex = "^other$"),
                match.copy(fieldNameRegex = "^other$"),
                match.copy(hasAnnotation = "demo.Missing"),
                match.copy(hasAnnotation = null, hasAnnotationPrefix = "outside."),
            )
        for (mismatch in mismatches) {
            assertEquals(listOf(finding), apply(exception.copy(match = mismatch)), mismatch.toString())
        }
        val missingClass = finding.copy(classFqn = null)
        val missingMember = finding.copy(memberName = null)
        assertEquals(listOf(missingClass), apply(exception, missingClass))
        assertEquals(listOf(missingMember), apply(exception, missingMember))
        assertEquals(listOf(finding), apply(exception, roles = index.copy(classToRole = emptyMap())))
        val noClass = finding.copy(classFqn = "demo.Unknown")
        assertEquals(listOf(noClass), apply(exception.copy(match = emptyMatch().copy(hasAnnotation = "demo.Keep")), noClass))
        assertEquals(listOf(finding), ExceptionSuppressor.apply(listOf(finding), config(emptyList()), index, file))
    }

    fun testMemberAnnotationMatchesMethodOrFieldButNotUnannotatedMember() {
        val file =
            myFixture.addFileToProject(
                "demo/Annotated.java",
                """
                package demo;
                @interface Keep {}
                class Annotated {
                    @Keep int markedField;
                    @Keep void markedMethod() {}
                    int unmarkedField;
                    void unmarkedMethod() {}
                }
                """.trimIndent(),
            )
        val index = ProjectRoleIndexSnapshot(emptyMap(), emptyMap(), mapOf("demo.Annotated" to emptySet()), emptyMap())
        val findings =
            listOf("markedField", "markedMethod", "unmarkedField", "unmarkedMethod").map {
                Finding("fixture.rule", it, file.virtualFile.path, FindingSeverity.ERROR, "demo.Annotated", it)
            }
        for (match in listOf(emptyMatch().copy(hasAnnotation = "demo.Keep"), emptyMatch().copy(hasAnnotationPrefix = "demo."))) {
            val exception = ShamashException("reviewed", "intentional", null, match, listOf("fixture.rule"))
            val retained = ExceptionSuppressor.apply(findings, config(listOf(exception)), index, file)
            assertEquals(listOf("unmarkedField", "unmarkedMethod"), retained.map { it.memberName })
        }
    }

    fun testWildcardRulesAndClassAnnotationWithoutMemberName() {
        val file = myFixture.addFileToProject("demo/Owner.java", "package demo; class Owner {}")
        val finding = Finding("fixture.rule", "finding", file.virtualFile.path, FindingSeverity.ERROR, "demo.Owner")
        val index =
            ProjectRoleIndexSnapshot(
                emptyMap(),
                emptyMap(),
                mapOf("demo.Owner" to setOf("demo.Keep")),
                emptyMap(),
            )
        val match = emptyMatch().copy(hasAnnotationPrefix = "demo.")
        for (wildcard in listOf("*", "all")) {
            val exception = ShamashException("reviewed", "intentional", LocalDate.now(), match, listOf(wildcard))
            assertTrue(ExceptionSuppressor.apply(listOf(finding), config(listOf(exception)), index, file).isEmpty())
        }
        val mismatch = ShamashException("reviewed", "intentional", null, match.copy(hasAnnotationPrefix = "other."), listOf("*"))
        assertEquals(listOf(finding), ExceptionSuppressor.apply(listOf(finding), config(listOf(mismatch)), index, file))
        val unknown = finding.copy(classFqn = null)
        val exception = mismatch.copy(match = match)
        assertEquals(listOf(unknown), ExceptionSuppressor.apply(listOf(unknown), config(listOf(exception)), index, file))
    }

    fun testRelativeGlobsMatchAtAnyDepthAndAbsoluteGlobsMatchOnlyTheirExactPath() {
        val file = myFixture.addFileToProject("demo/Owner.java", "package demo; class Owner {}")
        val index = ProjectRoleIndexSnapshot(emptyMap(), emptyMap(), emptyMap(), emptyMap())
        val path = file.virtualFile.path.replace('\\', '/')
        val finding = Finding("fixture.rule", "finding", path, FindingSeverity.ERROR, "demo.Owner")
        val other = finding.copy(filePath = path.replace("/demo/", "/other/demo/"))
        assertTrue(other.filePath != finding.filePath)
        val relative = emptyMatch().copy(fileGlob = "demo/Owner.java")
        val exception = ShamashException("reviewed", "intentional", null, relative, listOf("*"))
        assertTrue(ExceptionSuppressor.apply(listOf(finding, other), config(listOf(exception)), index, file).isEmpty())
        val absolute = exception.copy(match = relative.copy(fileGlob = path))
        assertEquals(listOf(other), ExceptionSuppressor.apply(listOf(finding, other), config(listOf(absolute)), index, file))
    }

    fun testEachIdentityMatcherIndependentlyRejectsMissingIdentity() {
        val file = myFixture.addFileToProject("demo/Owner.java", "package demo; class Owner {}")
        val index = ProjectRoleIndexSnapshot(emptyMap(), emptyMap(), emptyMap(), emptyMap())
        val finding = Finding("fixture.rule", "finding", file.virtualFile.path, FindingSeverity.ERROR)
        val matchers =
            listOf(
                emptyMatch().copy(packageRegex = ".*"),
                emptyMatch().copy(classNameRegex = ".*"),
                emptyMatch().copy(methodNameRegex = ".*"),
                emptyMatch().copy(fieldNameRegex = ".*"),
                emptyMatch().copy(role = "service"),
                emptyMatch().copy(hasAnnotation = "demo.Mark"),
            )
        for (match in matchers) {
            val exception = ShamashException("reviewed", "intentional", null, match, listOf(finding.ruleId))
            assertEquals(listOf(finding), ExceptionSuppressor.apply(listOf(finding), config(listOf(exception)), index, file))
        }
    }

    fun testMemberAnnotationLookupDoesNotDependOnClassAnnotationIndex() {
        val file =
            myFixture.addFileToProject(
                "demo/Annotated.java",
                """
                package demo;
                @interface Mark {}
                @interface Other {}
                class Annotated {
                    @Other @Mark int field;
                    @Other void method() {}
                }
                """.trimIndent(),
            )
        val index = ProjectRoleIndexSnapshot(emptyMap(), emptyMap(), emptyMap(), emptyMap())
        val finding = Finding("fixture.rule", "finding", file.virtualFile.path, FindingSeverity.ERROR, "demo.Annotated")
        val field = finding.copy(memberName = "field")
        val method = finding.copy(memberName = "method")
        val unknown = finding.copy(memberName = "absent")
        val exception =
            ShamashException(
                "reviewed",
                "intentional",
                null,
                emptyMatch().copy(hasAnnotation = "demo.Mark"),
                listOf(finding.ruleId),
            )
        assertEquals(
            listOf(finding, method, unknown),
            ExceptionSuppressor.apply(listOf(finding, field, method, unknown), config(listOf(exception)), index, file),
        )
    }

    private fun emptyMatch(): ExceptionMatch = ExceptionMatch(null, null, null, null, null, null, null, null)

    private fun config(exceptions: List<ShamashException>): ShamashPsiConfigV1 =
        ShamashPsiConfigV1(
            1,
            ProjectConfigV1(null, SourceGlobsV1(emptyList(), emptyList()), ValidationConfigV1(UnknownRulePolicyV1.ERROR)),
            emptyMap(),
            emptyList(),
            exceptions,
        )
}
