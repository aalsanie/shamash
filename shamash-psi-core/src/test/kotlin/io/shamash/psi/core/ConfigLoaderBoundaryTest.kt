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
        val suffixes = listOf("Service", "Repository")
        val matchers =
            listOf(
                mapOf("annotation" to "app.Marker") to Matcher.Annotation("app.Marker"),
                mapOf("annotationPrefix" to "app.") to Matcher.AnnotationPrefix("app."),
                mapOf("packageRegex" to "app.*") to Matcher.PackageRegex("app.*"),
                mapOf("packageContainsSegment" to "service") to Matcher.PackageContainsSegment("service"),
                mapOf("classNameRegex" to ".*Service") to Matcher.ClassNameRegex(".*Service"),
                mapOf("classNameEndsWith" to "Service") to Matcher.ClassNameEndsWith("Service"),
                mapOf("classNameEndsWithAny" to suffixes) to Matcher.ClassNameEndsWithAny(suffixes),
                mapOf("hasMainMethod" to false) to Matcher.HasMainMethod(false),
                mapOf("implements" to "app.Contract") to Matcher.Implements("app.Contract"),
                mapOf("extends" to "app.Base") to Matcher.Extends("app.Base"),
            )
        val raw = matchers.map { it.first }
        val expected = matchers.map { it.second }
        val combined = mapOf("allOf" to listOf(mapOf("anyOf" to raw), mapOf("not" to raw.first())))
        val scopeKeys =
            listOf(
                "includeRoles",
                "excludeRoles",
                "includePackages",
                "excludePackages",
                "includeGlobs",
                "excludeGlobs",
            )
        val scopedRule =
            rule() +
                mapOf(
                    "roles" to listOf("service"),
                    "scope" to scopeKeys.associateWith { listOf(it) },
                    "params" to mapOf("limit" to 5),
                )
        val source =
            base() +
                mapOf(
                    "project" to project() +
                        mapOf(
                            "rootPackage" to mapOf("mode" to " explicit ", "value" to "app"),
                            "validation" to mapOf("unknownRule" to "warn"),
                        ),
                    "roles" to mapOf("service" to role(combined)),
                    "rules" to listOf(scopedRule, rule() + mapOf("roles" to null, "params" to null)),
                    "exceptions" to listOf(exception(" 2030-01-02 "), exception(" "), exception(null)),
                )
        val cfg = ConfigLoader.bindV1(source)
        assertEquals(RootPackageModeV1.EXPLICIT, cfg.project.rootPackage?.mode)
        assertEquals("app", cfg.project.rootPackage?.value)
        assertEquals(UnknownRulePolicyV1.WARN, cfg.project.validation.unknownRule)
        val expectedMatcher = Matcher.AllOf(listOf(Matcher.AnyOf(expected), Matcher.Not(expected.first())))
        assertEquals(expectedMatcher, cfg.roles.getValue("service").match)
        assertEquals(listOf("service"), cfg.rules[0].roles)
        assertEquals(Severity.WARNING, cfg.rules[0].severity)
        assertEquals(listOf("excludeGlobs"), cfg.rules[0].scope?.excludeGlobs)
        assertEquals(mapOf("limit" to 5), cfg.rules[0].params)
        assertNull(cfg.rules[1].roles)
        assertTrue(cfg.rules[1].params.isEmpty())
        val dates = cfg.shamashExceptions.map { it.expiresOn }
        assertEquals(listOf(LocalDate.of(2030, 1, 2), null, null), dates)
        assertEquals(
            "app.Marker",
            cfg.shamashExceptions
                .first()
                .match.hasAnnotation,
        )
        val defaults = ConfigLoader.bindV1(base())
        assertNull(defaults.project.rootPackage)
        assertEquals(UnknownRulePolicyV1.ERROR, defaults.project.validation.unknownRule)
        assertTrue(
            defaults.project.sourceGlobs.exclude
                .isEmpty(),
        )
        assertTrue(defaults.shamashExceptions.isEmpty())
    }

    @Test
    fun rejectsMalformedRequiredValuesWithPrecisePaths() {
        val cases =
            listOf(
                null to "root",
                "bad" to "root",
                (base() - "version") to "version",
                (base() + ("version" to "1")) to "version",
                (base() - "project") to "project",
                (base() + ("project" to "bad")) to "project",
                (base() + ("project" to emptyMap<String, Any?>())) to "project.sourceGlobs",
                withProjectValue("sourceGlobs", emptyMap<String, Any?>()) to "project.sourceGlobs.include",
                withProjectValue("sourceGlobs", mapOf("include" to "bad")) to "project.sourceGlobs.include",
                withProjectValue("sourceGlobs", mapOf("include" to listOf(7))) to "project.sourceGlobs.include[0]",
                withProjectValue("rootPackage", mapOf("mode" to "bad")) to "project.rootPackage.mode",
                withProjectValue("validation", mapOf("unknownRule" to "bad")) to "project.validation.unknownRule",
                (base() - "rules") to "rules",
                (base() + ("rules" to "bad")) to "rules",
                (base() + ("rules" to listOf(null))) to "rules[0]",
                (base() + ("rules" to listOf(rule() - "enabled"))) to "rules[0].enabled",
                withRuleValue("enabled", "true") to "rules[0].enabled",
                withRuleValue("type", 1) to "rules[0].type",
                withRuleValue("roles", "bad") to "rules[0].roles",
                withRuleValue("roles", listOf(1)) to "rules[0].roles[0]",
                withRuleValue("params", "bad") to "rules[0].params",
                withRuleValue("scope", mapOf("includeRoles" to listOf(1))) to "rules[0].scope.includeRoles[0]",
                withRuleValue("scope", mapOf("includeGlobs" to listOf(1))) to "rules[0].scope.includeGlobs[0]",
                (base() + ("exceptions" to listOf(exception("not-a-date")))) to "exceptions[0].expiresOn",
            )
        for ((input, path) in cases) {
            assertInvalid(input, path)
        }
    }

    @Test
    fun rejectsMalformedMatcherAndOptionalValues() {
        val prefix = "roles.service.match"
        val suffixKey = "classNameEndsWithAny"
        val invalidMatchers =
            listOf(
                null to prefix,
                "bad" to prefix,
                emptyMap<String, Any?>() to prefix,
                mapOf("anyOf" to "bad") to "$prefix.anyOf",
                mapOf("allOf" to listOf(null)) to "$prefix.allOf[0]",
                mapOf(suffixKey to "bad") to "$prefix.$suffixKey",
                mapOf(suffixKey to listOf(1)) to "$prefix.$suffixKey[0]",
                mapOf("annotation" to true) to "annotation",
            )
        for ((matcher, path) in invalidMatchers) {
            val input = base() + ("roles" to mapOf("service" to role(matcher)))
            assertInvalid(input, path)
        }
        assertInvalid(withProjectValue("validation", "bad"), "validation")
        assertInvalid(withProjectValue("sourceGlobs", globs("bad")), "exclude")
        assertInvalid(withProjectValue("sourceGlobs", globs(listOf(1))), "exclude[0]")
        assertInvalid(base() + ("exceptions" to "bad"), "exceptions")
    }

    @Test
    fun missingNestedRequiredValuesAndNullMapEntriesRemainExplicit() {
        val automatic = ConfigLoader.bindV1(withProjectValue("rootPackage", mapOf("mode" to "AUTO")))
        assertEquals(RootPackageModeV1.AUTO, automatic.project.rootPackage?.mode)
        assertEquals("", automatic.project.rootPackage?.value)
        assertInvalid(base() + ("roles" to mapOf("service" to null)), "roles.service")
        assertInvalid(
            base() + ("roles" to mapOf("service" to (role(mapOf("annotation" to "app.Marker")) - "match"))),
            "roles.service.match",
        )
        assertInvalid(base() + ("exceptions" to listOf(null)), "exceptions[0]")
        assertInvalid(base() + ("rules" to listOf(rule() - "type")), "rules[0].type")
        val params = mapOf<Any?, Any?>(null to "value", 17 to true)
        val bound = ConfigLoader.bindV1(base() + ("rules" to listOf(rule() + ("params" to params))))
        assertEquals(mapOf("null" to "value", "17" to true), bound.rules.single().params)
    }

    private fun assertInvalid(
        input: Any?,
        path: String,
    ) {
        val error = assertFailsWith<ConfigLoader.ConfigBindException> { ConfigLoader.bindV1(input) }
        assertEquals(path, error.path, input.toString())
    }

    private fun withProjectValue(
        key: String,
        value: Any?,
    ): Map<String, Any?> = base() + ("project" to (project() + (key to value)))

    private fun withRuleValue(
        key: String,
        value: Any?,
    ): Map<String, Any?> = base() + ("rules" to listOf(rule() + (key to value)))

    private fun globs(exclude: Any?): Map<String, Any?> = mapOf("include" to listOf("**"), "exclude" to exclude)

    private fun base(): Map<String, Any?> =
        mapOf(
            "version" to 1,
            "project" to project(),
            "roles" to emptyMap<String, Any?>(),
            "rules" to listOf(rule()),
        )

    private fun project(): Map<String, Any?> = mapOf("sourceGlobs" to mapOf("include" to listOf("**/*.java")))

    private fun role(matcher: Any?): Map<String, Any?> = mapOf("priority" to 5, "description" to "service", "match" to matcher)

    private fun rule(): Map<String, Any?> =
        mapOf(
            "type" to "naming",
            "name" to "bannedSuffixes",
            "enabled" to true,
            "severity" to "warning",
        )

    private fun exception(date: String?): Map<String, Any?> =
        mapOf(
            "id" to "reviewed",
            "reason" to "intentional",
            "expiresOn" to date,
            "suppress" to listOf("naming.bannedSuffixes"),
            "match" to mapOf("fileGlob" to "**/*.java", "hasAnnotation" to "app.Marker"),
        )
}
