/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core

import io.shamash.psi.core.config.ConfigLoader
import io.shamash.psi.core.config.schema.v1.model.Matcher
import io.shamash.psi.core.config.schema.v1.model.RootPackageModeV1
import io.shamash.psi.core.config.schema.v1.model.Severity
import io.shamash.psi.core.config.schema.v1.model.UnknownRulePolicyV1
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConfigLoaderBoundaryTest {
    @Test
    fun bindsNestedMatchersScopesAndExceptionDates() {
        val matchers = listOf(
            mapOf("annotation" to "app.Marker") to Matcher.Annotation("app.Marker"),
            mapOf("annotationPrefix" to "app.") to Matcher.AnnotationPrefix("app."),
            mapOf("packageRegex" to "app.*") to Matcher.PackageRegex("app.*"),
            mapOf("packageContainsSegment" to "service") to Matcher.PackageContainsSegment("service"),
            mapOf("classNameRegex" to ".*Service") to Matcher.ClassNameRegex(".*Service"),
            mapOf("classNameEndsWith" to "Service") to Matcher.ClassNameEndsWith("Service"),
            mapOf("classNameEndsWithAny" to listOf("Service",
                "Repository")) to Matcher.ClassNameEndsWithAny(listOf("Service", "Repository")),
            mapOf("hasMainMethod" to false) to Matcher.HasMainMethod(false),
            mapOf("implements" to "app.Contract") to Matcher.Implements("app.Contract"),
            mapOf("extends" to "app.Base") to Matcher.Extends("app.Base"),
        )
        val raw = matchers.map { it.first }
        val expected = matchers.map { it.second }
        val source = base() + mapOf(
            "project" to project() + mapOf(
                "rootPackage" to mapOf("mode" to " explicit ", "value" to "app"),
                "validation" to mapOf("unknownRule" to "warn"),
            ),
            "roles" to mapOf("service" to role(mapOf("allOf" to listOf(mapOf("anyOf" to raw), mapOf("not" to raw.first()))))),
            "rules" to listOf(
                rule() + mapOf(
                    "roles" to listOf("service"),
                    "scope" to listOf("includeRoles", "excludeRoles", "includePackages", "excludePackages",
                        "includeGlobs", "excludeGlobs")
                        .associateWith { listOf(it) },
                    "params" to mapOf("limit" to 5),
                ),
                rule() + mapOf("roles" to null, "params" to null),
            ),
            "exceptions" to listOf(exception(" 2030-01-02 "), exception(" "), exception(null)),
        )
        val cfg = ConfigLoader.bindV1(source)
        assertEquals(RootPackageModeV1.EXPLICIT, cfg.project.rootPackage?.mode)
        assertEquals("app", cfg.project.rootPackage?.value)
        assertEquals(UnknownRulePolicyV1.WARN, cfg.project.validation.unknownRule)
        assertEquals(Matcher.AllOf(listOf(Matcher.AnyOf(expected), Matcher.Not(expected.first()))),
            cfg.roles.getValue("service").match)
        assertEquals(listOf("service"), cfg.rules[0].roles)
        assertEquals(Severity.WARNING, cfg.rules[0].severity)
        assertEquals(listOf("excludeGlobs"), cfg.rules[0].scope?.excludeGlobs)
        assertEquals(mapOf("limit" to 5), cfg.rules[0].params)
        assertNull(cfg.rules[1].roles)
        assertTrue(cfg.rules[1].params.isEmpty())
        assertEquals(listOf(LocalDate.of(2030, 1, 2), null, null),
            cfg.shamashExceptions.map { it.expiresOn })
        assertEquals("app.Marker", cfg.shamashExceptions.first().match.hasAnnotation)
        val defaults = ConfigLoader.bindV1(base())
        assertNull(defaults.project.rootPackage)
        assertEquals(UnknownRulePolicyV1.ERROR, defaults.project.validation.unknownRule)
        assertTrue(defaults.project.sourceGlobs.exclude.isEmpty())
        assertTrue(defaults.shamashExceptions.isEmpty())
    }

    @Test
    fun rejectsMalformedRequiredValuesWithPrecisePaths() {
        val cases = listOf(
            null to "root",
            "bad" to "root",
            (base() - "version") to "version",
            (base() + ("version" to "1")) to "version",
            (base() - "project") to "project",
            (base() + ("project" to "bad")) to "project",
            (base() + ("project" to emptyMap<String, Any?>())) to "project.sourceGlobs",
            (base() + ("project" to mapOf("sourceGlobs" to emptyMap<String, Any?>()))) to "project.sourceGlobs.include",
            (base() + ("project" to mapOf("sourceGlobs" to mapOf("include" to "bad")))) to "project.sourceGlobs.include",
            (base() + ("project" to mapOf("sourceGlobs" to mapOf("include" to listOf(7))))) to "project.sourceGlobs.include[0]",
            (base() + ("project" to (project() + ("rootPackage" to mapOf("mode" to "bad"))))) to "project.rootPackage.mode",
            (base() + ("project" to (project() + ("validation" to mapOf("unknownRule" to "bad"))))) to "project.validation.unknownRule",
            (base() - "rules") to "rules",
            (base() + ("rules" to "bad")) to "rules",
            (base() + ("rules" to listOf(null))) to "rules[0]",
            (base() + ("rules" to listOf(rule() - "enabled"))) to "rules[0].enabled",
            (base() + ("rules" to listOf(rule() + ("enabled" to "true")))) to "rules[0].enabled",
            (base() + ("rules" to listOf(rule() + ("type" to 1)))) to "rules[0].type",
            (base() + ("rules" to listOf(rule() + ("roles" to "bad")))) to "rules[0].roles",
            (base() + ("rules" to listOf(rule() + ("roles" to listOf(1))))) to "rules[0].roles[0]",
            (base() + ("rules" to listOf(rule() + ("params" to "bad")))) to "rules[0].params",
            (base() + ("rules" to listOf(rule() + ("scope" to mapOf("includeRoles" to listOf(1)))))) to "rules[0].scope.includeRoles[0]",
            (base() + ("rules" to listOf(rule() + ("scope" to mapOf("includeGlobs" to listOf(1)))))) to "rules[0].scope.includeGlobs[0]",
            (base() + ("exceptions" to listOf(exception("not-a-date")))) to "exceptions[0].expiresOn",
        )
        for ((input, path) in cases) {
            assertEquals(path, assertFailsWith<ConfigLoader.ConfigBindException> { ConfigLoader.bindV1(input) }.path,
                input.toString())
        }
    }

    @Test
    fun rejectsMalformedMatcherAndOptionalValues() {
        val invalidMatchers = listOf(
            null to "roles.service.match",
            "bad" to "roles.service.match",
            emptyMap<String, Any?>() to
                    "roles.service.match",
            mapOf("anyOf" to "bad") to
                    "roles.service.match.anyOf",
            mapOf("allOf" to listOf(null)) to
                    "roles.service.match.allOf[0]",
            mapOf("classNameEndsWithAny" to "bad") to
                    "roles.service.match.classNameEndsWithAny",
            mapOf("classNameEndsWithAny" to listOf(1)) to
                    "roles.service.match.classNameEndsWithAny[0]",
            mapOf("annotation" to true) to "annotation",
        )
        for ((matcher, path) in invalidMatchers) {
            val input = base() + ("roles" to mapOf("service" to role(matcher)))
            assertEquals(path, assertFailsWith<ConfigLoader.ConfigBindException>
            { ConfigLoader.bindV1(input) }.path)
        }
        val invalidProject = listOf(
            (project() + ("validation" to "bad")) to "validation",
            mapOf("sourceGlobs" to mapOf("include" to listOf("**"), "exclude" to "bad")) to "exclude",
            mapOf("sourceGlobs" to mapOf("include" to listOf("**"), "exclude" to listOf(1))) to "exclude[0]",
        )
        for ((value, path) in invalidProject) {
            assertEquals(path,
                assertFailsWith<ConfigLoader.ConfigBindException> { ConfigLoader.bindV1(base() + ("project" to value)) }.path)
        }
        assertEquals("exceptions",
            assertFailsWith<ConfigLoader.ConfigBindException> { ConfigLoader.bindV1(base() + ("exceptions" to "bad")) }.path)
    }

    private fun base(): Map<String, Any?> = mapOf("version" to 1, "project" to project(), "roles" to emptyMap<String,
        Any?>(), "rules" to listOf(rule()))

    private fun project(): Map<String, Any?> = mapOf("sourceGlobs" to mapOf("include" to listOf("**/*.java")))

    private fun role(matcher: Any?): Map<String, Any?> = mapOf("priority" to 5, "description" to "service", "match" to matcher)

    private fun rule(): Map<String, Any?> = mapOf("type" to "naming", "name" to "bannedSuffixes", "enabled" to true,
        "severity" to "warning")

    private fun exception(date: String?): Map<String, Any?> = mapOf(
        "id" to "reviewed",
        "reason" to "intentional",
        "expiresOn" to date,
        "suppress" to listOf("naming.bannedSuffixes"),
        "match" to mapOf("fileGlob" to "**/*.java", "hasAnnotation" to "app.Marker"),
    )
}
