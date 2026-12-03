/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.engine.rules

import com.intellij.psi.PsiFile
import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightFixtureTestCase
import io.shamash.artifacts.params.ParamError
import io.shamash.psi.core.config.ConfigValidation
import io.shamash.psi.core.config.SchemaResources
import io.shamash.psi.core.config.schema.v1.model.RootPackageConfigV1
import io.shamash.psi.core.config.schema.v1.model.RootPackageModeV1
import io.shamash.psi.core.config.schema.v1.model.RuleDef
import io.shamash.psi.core.config.schema.v1.model.RuleScope
import io.shamash.psi.core.config.schema.v1.model.Severity
import io.shamash.psi.core.config.schema.v1.model.ShamashPsiConfigV1
import io.shamash.psi.core.config.validation.v1.specs.PackagesRootPackageSpec
import io.shamash.psi.core.facts.FactExtractor
import io.shamash.psi.core.facts.model.v1.DependencyFact
import io.shamash.psi.core.facts.model.v1.DependencyKind
import io.shamash.psi.core.facts.model.v1.FactsIndex
import io.shamash.psi.core.withJavaPsiFallback
import java.io.StringReader
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SourceOwnerScopeContractTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    fun testArchitectureUsesSourceRoleAndPackageGlobIntersections() {
        val file =
            myFixture.configureByText(
                "Controller.java",
                "package example; class Controller { void use(Repository r) {} } class Repository {}",
            )
        val original = FactExtractor.extractResult(file)
        assertTrue(original.errors.isEmpty(), original.errors.toString())
        val roles = mapOf("example.Controller" to "controller", "example.Repository" to "repository")
        val facts =
            original.facts.copy(
                classToRole = roles,
                roles = mapOf("controller" to setOf("example.Controller"), "repository" to setOf("example.Repository")),
                dependencies =
                    listOf(
                        DependencyFact(
                            "example.Controller",
                            "example.Repository",
                            DependencyKind.PARAMETER_TYPE,
                            file.virtualFile.path,
                        ),
                    ),
            )
        val base =
            rule(
                "arch",
                "forbiddenRoleDependencies",
                mapOf(
                    "forbidden" to listOf(mapOf("from" to "controller", "to" to listOf("repository"))),
                ),
            )
        val evaluator = ArchForbiddenRoleDependenciesRule()
        val valid =
            RuleScope(
                includeRoles = listOf("controller"),
                excludeRoles = null,
                includePackages = listOf("^example$"),
                excludePackages = null,
                includeGlobs = listOf("**/Controller.java"),
                excludeGlobs = null,
            )
        assertEquals(1, evaluator.evaluate(file, facts, base.copy(scope = valid), config()).size)
        assertTrue(
            evaluator
                .evaluate(
                    file,
                    facts,
                    base.copy(
                        scope =
                            valid.copy(
                                includeRoles = listOf("repository"),
                            ),
                    ),
                    config(),
                ).isEmpty(),
        )
        assertTrue(
            evaluator
                .evaluate(
                    file,
                    facts,
                    base.copy(
                        scope =
                            valid.copy(
                                excludeRoles = listOf("controller"),
                            ),
                    ),
                    config(),
                ).isEmpty(),
        )
        assertTrue(
            evaluator
                .evaluate(
                    file,
                    facts,
                    base.copy(
                        scope =
                            valid.copy(
                                excludePackages = listOf("^example$"),
                            ),
                    ),
                    config(),
                ).isEmpty(),
        )
        assertTrue(
            evaluator
                .evaluate(
                    file,
                    facts,
                    base.copy(
                        scope =
                            valid.copy(
                                excludeGlobs = listOf("**/Controller.java"),
                            ),
                    ),
                    config(),
                ).isEmpty(),
        )
        assertTrue(evaluator.evaluate(file, facts, base.copy(roles = listOf("repository")), config()).isEmpty())
        assertTrue(evaluator.evaluate(file, facts.copy(classToRole = emptyMap()), base.copy(scope = valid), config()).isEmpty())
        assertFailsWith<ParamError> {
            evaluator.evaluate(file, facts, base.copy(params = base.params + ("kinds" to listOf("invalidKind"))), config())
        }
    }

    fun testRootPackageRequiresConfiguredAutoRootAndAppliesOwnerScope() {
        val file = myFixture.configureByText("Sample.kt", "package examplex\nclass Sample")
        val config = config()
        val extracted = FactExtractor.extractResult(file)
        assertTrue(extracted.errors.isEmpty(), extracted.errors.toString())
        val facts = extracted.facts.withRole("examplex.Sample", "service")
        val evaluator = PackagesRootPackageRule()
        val auto = rule("packages", "rootPackage", mapOf("mode" to "AUTO"))

        assertTrue(PackagesRootPackageSpec().validate("rules[0]", auto, config).isNotEmpty())
        assertFailsWith<ParamError> { evaluator.evaluate(file, facts, auto, config) }

        val configured =
            config.copy(
                project =
                    config.project.copy(
                        rootPackage = RootPackageConfigV1(RootPackageModeV1.EXPLICIT, "example"),
                    ),
            )
        assertTrue(PackagesRootPackageSpec().validate("rules[0]", auto, configured).isEmpty())
        assertEquals(1, evaluator.evaluate(file, facts, auto, configured).size)
        assertEquals(
            1,
            evaluator
                .evaluate(
                    file,
                    facts,
                    rule("packages", "rootPackage", mapOf("mode" to "EXPLICIT", "value" to "example")),
                    configured,
                ).size,
        )
        val scope =
            RuleScope(
                includeRoles = listOf("service"),
                excludeRoles = null,
                includePackages = null,
                excludePackages = null,
                includeGlobs = null,
                excludeGlobs = null,
            )
        assertEquals(1, evaluator.evaluate(file, facts, auto.copy(scope = scope), configured).size)
        assertTrue(
            evaluator
                .evaluate(
                    file,
                    facts,
                    auto.copy(
                        scope =
                            scope.copy(
                                excludeRoles = listOf("service"),
                            ),
                    ),
                    configured,
                ).isEmpty(),
        )
        assertTrue(
            evaluator
                .evaluate(
                    file,
                    facts,
                    auto.copy(
                        scope =
                            scope.copy(
                                excludePackages = listOf("^examplex$"),
                            ),
                    ),
                    configured,
                ).isEmpty(),
        )
        assertTrue(evaluator.evaluate(file, facts.copy(classToRole = emptyMap()), auto.copy(scope = scope), configured).isEmpty())
        assertTrue(
            PackagesRootPackageSpec()
                .validate(
                    "rules[0]",
                    auto.copy(params = mapOf("mode" to "AUTO", "value" to "example")),
                    configured,
                ).isNotEmpty(),
        )

        val defaultFile = myFixture.configureByText("Default.java", "class Default {}")
        val defaultFacts = FactExtractor.extractResult(defaultFile).facts
        assertTrue(evaluator.evaluate(defaultFile, defaultFacts, auto, configured).isEmpty())
    }

    fun testRootPackageValidatesModeBeforeEvaluatingOwners() {
        val file = myFixture.configureByText("Sample.java", "package example; class Sample {}")
        val facts = FactExtractor.extractResult(file).facts
        val base = config()
        val configured =
            base.copy(project = base.project.copy(rootPackage = RootPackageConfigV1(RootPackageModeV1.EXPLICIT, "example")))
        val evaluator = PackagesRootPackageRule()
        val auto = rule("packages", "rootPackage", emptyMap())
        assertTrue(evaluator.evaluate(file, facts, auto, configured).isEmpty())
        for (params in listOf(
            mapOf("mode" to "AUTO", "value" to "example"),
            mapOf("mode" to "EXPLICIT"),
            mapOf("mode" to "EXPLICIT", "value" to "invalid-package"),
            mapOf("mode" to "wrong"),
        )) {
            assertFailsWith<ParamError> {
                evaluator.evaluate(file, facts, auto.copy(params = params), configured)
            }
        }
        val noClasses = facts.copy(classes = emptyList())
        assertTrue(evaluator.evaluate(file, noClasses, auto, configured).isEmpty())
        for ((source, expected) in listOf(
            "package example.child;\nclass Sample {}" to false,
            "/* header */\npackage other;\nclass Sample {}" to true,
            "import java.util.List;\nclass Sample {}" to false,
            "interface Sample {}" to false,
            "enum Sample { A }" to false,
            "public class Sample {}" to false,
        )) {
            val next = myFixture.configureByText("Sample.java", source)
            val found = evaluator.evaluate(next, FactExtractor.extractResult(next).facts, auto, configured)
            assertEquals(expected, found.isNotEmpty(), source)
        }
    }

    fun testDeadCodeRuleSkipsExcludedJavaOwners() {
        val file =
            myFixture.configureByText(
                "Unused.java",
                "package example; class Unused { private void orphan() {} }",
            )
        val facts = FactExtractor.extractResult(file).facts.withRole("example.Unused", "service")
        val evaluator = DeadcodeUnusedPrivateMembersRule()
        val base =
            rule(
                "deadcode",
                "unusedPrivateMembers",
                mapOf(
                    "check" to mapOf("fields" to false, "methods" to true, "classes" to false),
                ),
            )
        val selected =
            RuleScope(
                includeRoles = listOf("service"),
                excludeRoles = null,
                includePackages = null,
                excludePackages = null,
                includeGlobs = null,
                excludeGlobs = null,
            )
        assertTrue(evaluator.evaluate(file, facts, base.copy(scope = selected), config()).isNotEmpty())
        assertTrue(
            evaluator
                .evaluate(
                    file,
                    facts,
                    base.copy(
                        scope =
                            selected.copy(
                                excludeRoles = listOf("service"),
                            ),
                    ),
                    config(),
                ).isEmpty(),
        )
        assertTrue(
            evaluator
                .evaluate(
                    file,
                    facts,
                    base.copy(
                        scope =
                            selected.copy(
                                excludeGlobs = listOf("**/Unused.java"),
                            ),
                    ),
                    config(),
                ).isEmpty(),
        )
    }

    fun testNestedKotlinClassesFollowTheirOwnRoles() {
        val file =
            myFixture.configureByText(
                "Nested.kt",
                "package example\nclass Parent { class Nested }",
            )
        val extracted = FactExtractor.extractResult(file)
        assertTrue(extracted.errors.isEmpty(), extracted.errors.toString())
        val facts =
            extracted.facts.copy(
                classToRole = mapOf("example.Parent" to "parent", "example.Parent.Nested" to "nested"),
            )
        val scope =
            RuleScope(
                includeRoles = listOf("parent"),
                excludeRoles = null,
                includePackages = listOf("^example$"),
                excludePackages = null,
                includeGlobs = listOf("**/Nested.kt"),
                excludeGlobs = null,
            )
        val definition =
            rule("naming", "bannedSuffixes", mapOf("banned" to listOf("Parent", "Nested")))
                .copy(scope = scope)
        assertEquals(listOf("example.Parent"), RuleUtil.scopedClasses(facts, definition).map { it.fqName })
        assertTrue(
            RuleUtil
                .scopedClasses(
                    facts,
                    definition.copy(
                        scope = scope.copy(excludeRoles = listOf("parent")),
                    ),
                ).isEmpty(),
        )
        assertTrue(
            RuleUtil
                .scopedClasses(
                    facts,
                    definition.copy(
                        scope = scope.copy(excludeGlobs = listOf("**/Nested.kt")),
                    ),
                ).isEmpty(),
        )
    }

    fun testDeadCodeChecksFieldMethodAndNestedClassUsage() {
        val file =
            myFixture.addFileToProject(
                "example/Members.java",
                """
                package example;
                @interface Keep {}
                @Keep class Ignored {
                    private int ignoredField;
                    private void ignoredMethod() {}
                }
                class Members {
                    private static final long serialVersionUID = 1;
                    private int used;
                    private int orphan;
                    @Keep private int kept;
                    private int skipByName;
                    int visible;
                    private Members() {}
                    private void usedMethod() { used++; }
                    private void orphanMethod() {}
                    @Keep private void keptMethod() {}
                    private static void main(String[] args) {}
                    private static class UnusedNested {}
                    private static class UsedNested {}
                    @Keep private static class KeptNested {}
                    public void invoke() { usedMethod(); new UsedNested(); }
                }
                """.trimIndent(),
            )
        val extracted = FactExtractor.extractResult(file)
        assertTrue(extracted.errors.isEmpty(), extracted.errors.toString())
        val facts = extracted.facts
        val evaluator = DeadcodeUnusedPrivateMembersRule()
        val params =
            mapOf(
                "check" to mapOf("fields" to true, "methods" to true, "classes" to true),
                "ignoreNameRegex" to listOf(" ", "^skip"),
                "ignoreIfAnnotatedWithExact" to listOf("example.Keep"),
                "ignoreIfContainingClassAnnotatedWithPrefix" to listOf("example.Ke"),
            )
        val base = rule("deadcode", "unusedPrivateMembers", params)
        val findings = evaluator.evaluate(file, facts, base, config())
        assertEquals(setOf("orphan", "orphanMethod", "UnusedNested"), findings.map { it.memberName }.toSet())
        assertEquals(setOf("field", "method", "class"), findings.map { it.data["memberKind"] }.toSet())
        val expectedByKind = mapOf("fields" to "orphan", "methods" to "orphanMethod", "classes" to "UnusedNested")
        for ((kind, member) in expectedByKind) {
            val checks = expectedByKind.keys.associateWith { it == kind }
            val selected = base.copy(params = params + ("check" to checks))
            assertEquals(setOf(member), evaluator.evaluate(file, facts, selected, config()).map { it.memberName }.toSet())
        }
        val defaults = base.copy(params = params - "check")
        assertEquals(
            setOf("orphan", "orphanMethod"),
            evaluator.evaluate(file, facts, defaults, config()).map { it.memberName }.toSet(),
        )
        val prefixParams =
            params - "ignoreIfAnnotatedWithExact" - "ignoreIfContainingClassAnnotatedWithPrefix" +
                mapOf(
                    "ignoreIfAnnotatedWithPrefix" to listOf("example.Ke"),
                    "ignoreIfContainingClassAnnotatedWithExact" to listOf("example.Keep"),
                )
        val prefix = base.copy(params = prefixParams)
        assertEquals(
            findings.map { it.memberName }.toSet(),
            evaluator.evaluate(file, facts, prefix, config()).map { it.memberName }.toSet(),
        )
        val annotated =
            base.copy(
                params = params - "ignoreIfAnnotatedWithExact" - "ignoreIfContainingClassAnnotatedWithPrefix",
            )
        val exposed = evaluator.evaluate(file, facts, annotated, config()).map { it.memberName }.toSet()
        assertTrue(exposed.containsAll(setOf("kept", "keptMethod", "KeptNested", "ignoredField", "ignoredMethod")), exposed.toString())
        val onlyMembers = facts.copy(classes = facts.classes.filter { it.fqName == "example.Members" })
        assertEquals(
            setOf("orphan", "orphanMethod"),
            evaluator.evaluate(file, onlyMembers, base, config()).map { it.memberName }.toSet(),
        )
        val disabled = base.copy(params = mapOf("check" to mapOf("fields" to false, "methods" to false, "classes" to false)))
        assertTrue(evaluator.evaluate(file, facts, disabled, config()).isEmpty())
        assertTrue(evaluator.evaluate(file, facts.copy(classes = emptyList()), base, config()).isEmpty())
        val ignored = facts.copy(classToRole = facts.classes.associate { it.fqName to "service" })
        assertTrue(
            evaluator
                .evaluate(
                    file,
                    ignored,
                    base.copy(
                        params =
                            params + (
                                "ignoreRoles" to
                                    listOf(
                                        " ",
                                        " service ",
                                    )
                            ),
                    ),
                    config(),
                ).isEmpty(),
        )
        assertFailsWith<ParamError> { evaluator.evaluate(file, facts, base.copy(params = mapOf("check" to "wrong")), config()) }
        assertFailsWith<ParamError> {
            evaluator.evaluate(
                file,
                facts,
                base.copy(params = mapOf("check" to mapOf(null to true))),
                config(),
            )
        }
        assertFailsWith<ParamError> {
            evaluator.evaluate(
                file,
                facts,
                base.copy(params = mapOf("ignoreNameRegex" to listOf("["))),
                config(),
            )
        }
    }

    fun testDeadCodeJavaPsiFallbackPreservesMemberAndAnnotationSemantics() {
        withJavaPsiFallback {
            testDeadCodeChecksFieldMethodAndNestedClassUsage()
        }
    }

    fun testArchitectureFiltersKindsAndUsesFirstMatchingCustomMessage() {
        val file =
            myFixture.configureByText(
                "Controller.java",
                "package example; class Controller {} class Repository {} class Service {}",
            )
        val extracted = FactExtractor.extractResult(file)
        assertTrue(extracted.errors.isEmpty(), extracted.errors.toString())
        val owner = "example.Controller"
        val target = "example.Repository"
        val service = "example.Service"
        val roles = mapOf(owner to "controller", target to "repository", service to "service")
        val kinds = listOf("methodCall", "fieldType", "parameterType", "returnType", "extends", "implements", "annotationType")
        val dependencies =
            DependencyKind.entries.map { DependencyFact(owner, target, it, file.virtualFile.path) } +
                listOf(
                    DependencyFact(owner, service, DependencyKind.METHOD_CALL, file.virtualFile.path),
                    DependencyFact(service, target, DependencyKind.METHOD_CALL, file.virtualFile.path),
                    DependencyFact(owner, "unknown.Type", DependencyKind.METHOD_CALL, file.virtualFile.path),
                    DependencyFact("unknown.Owner", target, DependencyKind.METHOD_CALL, file.virtualFile.path),
                )
        val facts = extracted.facts.copy(classToRole = roles, dependencies = dependencies)
        val entry = mapOf("from" to "controller", "to" to listOf("repository"), "message" to "Custom boundary")
        val later = entry + ("message" to "Later boundary")
        val params = mapOf("forbidden" to listOf(entry, later), "kinds" to kinds)
        val base = rule("arch", "forbiddenRoleDependencies", params)
        val evaluator = ArchForbiddenRoleDependenciesRule()
        val cfg = config()
        val findings = evaluator.evaluate(file, facts, base, cfg)
        assertEquals(7, findings.size)
        assertTrue(findings.all { it.message == "Custom boundary" })
        assertEquals(DependencyKind.entries.map { it.name }.toSet(), findings.map { it.data["kind"] }.toSet())

        val selected = base.copy(params = params + ("kinds" to listOf("methodCall")))
        assertEquals(1, evaluator.evaluate(file, facts, selected, cfg).size)
        val missingTargetRole = facts.copy(classToRole = roles - target)
        assertTrue(evaluator.evaluate(file, missingTargetRole, base, cfg).isEmpty())
        val defaultMessage = base.copy(params = mapOf("forbidden" to listOf(entry - "message")))
        assertTrue(evaluator.evaluate(file, facts, defaultMessage, cfg).all { it.message.contains("Forbidden dependency") })

        val invalid =
            listOf(
                emptyMap<String, Any?>() to "forbidden",
                mapOf("forbidden" to "invalid") to "forbidden",
                mapOf("forbidden" to emptyList<Any>()) to "forbidden",
                mapOf("forbidden" to listOf(1)) to "forbidden[0]",
                mapOf("forbidden" to listOf(mapOf(null to true))) to "forbidden[0]",
                mapOf("forbidden" to listOf(entry + ("from" to " "))) to "forbidden[0].from",
                mapOf("forbidden" to listOf(entry + ("to" to listOf(" ")))) to "forbidden[0].to",
            )
        for ((bad, expected) in invalid) {
            val error = assertFailsWith<ParamError> { evaluator.evaluate(file, facts, base.copy(params = bad), cfg) }
            assertTrue(error.at.endsWith(".$expected"), error.at)
        }
    }

    fun testRootPackageReadsCommentedHeadersAndRejectsInvalidModes() {
        val cfg = config()
        val evaluator = PackagesRootPackageRule()
        val base = rule("packages", "rootPackage", mapOf("mode" to "EXPLICIT", "value" to "example"))
        val cases =
            listOf(
                "package example;\nclass Sample {}" to false,
                "package example.child;\nclass Sample {}" to false,
                "package examplex;\nclass Sample {}" to true,
                "/* one */\n// two\n\npackage other;\nclass Sample {}" to true,
                "/* first\n * second\n */\npackage other;\nclass Sample {}" to true,
                "class Sample {}" to false,
                "import java.util.List;\nclass Sample {}" to false,
                "interface Sample {}" to false,
                "enum Sample { A }" to false,
            )
        for ((index, pair) in cases.withIndex()) {
            val (source, expected) = pair
            val file = myFixture.configureByText("Sample$index.java", source)
            val facts = FactExtractor.extractResult(file).facts
            val findings = evaluator.evaluate(file, facts, base, cfg)
            assertEquals(expected, findings.isNotEmpty(), source)
            if (expected) {
                val finding = findings.single()
                assertEquals("example", finding.data["expectedRoot"])
                assertEquals(source.indexOf("package "), finding.startOffset)
            }
        }
        val file = myFixture.configureByText("Invalid.java", "package other; class Invalid {}")
        val facts = FactExtractor.extractResult(file).facts
        val root = RootPackageConfigV1(RootPackageModeV1.EXPLICIT, "example")
        val configured = cfg.copy(project = cfg.project.copy(rootPackage = root))
        for (params in listOf(
            mapOf("mode" to "EXPLICIT"),
            mapOf("mode" to "EXPLICIT", "value" to "not-a-package"),
            mapOf("mode" to "AUTO", "value" to "example"),
            mapOf("mode" to "unknown"),
        )) {
            assertFailsWith<ParamError> { evaluator.evaluate(file, facts, base.copy(params = params), configured) }
        }
    }

    fun testDeadCodeDefaultsAndStaticMainExclusion() {
        val file =
            myFixture.configureByText(
                "Owner.java",
                """
                package matrix;
                class Owner {
                    private int orphan;
                    private static void main(String[] args) {}
                    private void main() {}
                    private static class Unused {}
                    public static class Visible {}
                }
                """.trimIndent(),
            )
        val facts = FactExtractor.extractResult(file).facts
        val evaluator = DeadcodeUnusedPrivateMembersRule()
        val defaults =
            rule(
                "deadcode",
                "unusedPrivateMembers",
                mapOf(
                    "check" to emptyMap<String, Boolean>(),
                    "ignoreRoles" to listOf(" ", "missing"),
                ),
            )
        val findings = evaluator.evaluate(file, facts, defaults, config())
        assertEquals(setOf("orphan", "main"), findings.map { it.memberName }.toSet())
        assertEquals(2, findings.size)
        val onlyClasses =
            defaults.copy(
                params = mapOf("check" to mapOf("fields" to false, "methods" to false, "classes" to true)),
            )
        val classes = evaluator.evaluate(file, facts, onlyClasses, config())
        assertEquals(listOf("Unused"), classes.map { it.memberName })
    }

    fun testDeadCodeDefaultsAndStaticMainExclusionWithJavaFallback() {
        withJavaPsiFallback {
            testDeadCodeDefaultsAndStaticMainExclusion()
        }
    }

    fun testRootPackageHeaderParserStopsAtDeclarationsAndRecognizesAnnotations() {
        val anchor = myFixture.configureByText("Anchor.java", "package example; class Anchor {}")
        val facts = FactExtractor.extractResult(anchor).facts
        val evaluator = PackagesRootPackageRule()
        val explicit = rule("packages", "rootPackage", mapOf("mode" to "EXPLICIT", "value" to "example"))
        val cfg = config()
        val cases =
            listOf(
                "@file:Marker\npackage outside\nobject Thing" to true,
                "* comment\npackage outside\nclass Thing {}" to true,
                "package ;\nclass Thing {}" to false,
                "object Thing\npackage outside" to false,
                "fun top() {}\npackage outside" to false,
                "private class Thing {}\npackage outside" to false,
                "protected class Thing {}\npackage outside" to false,
                "unexpected token\npackage outside" to false,
                "" to false,
                "package example.child\nclass Thing {}" to false,
            )
        for ((header, expected) in cases) {
            val file = myFixture.configureByText("Header.txt", header)
            val findings = evaluator.evaluate(file, facts, explicit, cfg)
            assertEquals(expected, findings.isNotEmpty(), header)
            if (expected) assertEquals("outside", findings.single().data["package"])
        }
    }

    fun testScopeFiltersIntersectRolesPackagesAndPathsIndependently() {
        val file =
            myFixture.configureByText(
                "Owners.java",
                "package matrix; class FirstAction {} class SecondAction {} class ThirdAction {}",
            )
        val extracted = FactExtractor.extractResult(file).facts
        val classes = extracted.classes.associateBy { it.simpleName }
        val first = classes.getValue("FirstAction").copy(filePath = "src/main/First.java")
        val second = classes.getValue("SecondAction").copy(filePath = "src/test/Second.java")
        val third =
            classes.getValue("ThirdAction").copy(
                fqName = "other.ThirdAction",
                filePath = "other/Third.java",
                packageName = "other",
            )
        val facts =
            extracted.copy(
                classes = listOf(first, second, third),
                classToRole = mapOf(first.fqName to "service", second.fqName to "service", third.fqName to "other"),
            )
        val base = rule("naming", "bannedSuffixes", mapOf("banned" to listOf("Action")))
        val empty = RuleScope(null, null, null, null, null, null)
        val cases =
            listOf(
                base.copy(roles = listOf("other")) to listOf(third.fqName),
                base.copy(scope = empty.copy(excludePackages = listOf("^matrix$"))) to listOf(third.fqName),
                base.copy(scope = empty.copy(includeGlobs = listOf("src/main/**"))) to listOf(first.fqName),
                base.copy(scope = empty.copy(excludeGlobs = listOf("src/test/**"))) to listOf(first.fqName, third.fqName),
                base.copy(scope = empty.copy(includePackages = listOf("^missing$"))) to emptyList(),
            )
        for ((rule, expected) in cases) {
            assertEquals(expected, RuleUtil.scopedClasses(facts, rule).map { it.fqName })
        }
        assertEquals("fixture.fallback", RuleUtil.ruleInstanceId(base.copy(type = " "), "fixture.fallback"))
        assertEquals("fixture.fallback", RuleUtil.ruleInstanceId(base.copy(name = ""), "fixture.fallback"))
        assertEquals("naming.bannedSuffixes", RuleUtil.ruleInstanceId(base, "fixture.fallback"))
    }

    fun testArchitectureRuleRejectsUnknownKindAndSkipsUnclassifiedOrNonForbiddenOwners() {
        val file =
            myFixture.configureByText(
                "Owners.java",
                "package matrix; class Controller {} class Repository {} class Service {}",
            )
        val facts = FactExtractor.extractResult(file).facts
        val controller = "matrix.Controller"
        val repository = "matrix.Repository"
        val service = "matrix.Service"
        val path = file.virtualFile.path
        val edges =
            listOf(
                DependencyFact(controller, repository, DependencyKind.METHOD_CALL, path, detail = "call:save"),
                DependencyFact(controller, service, DependencyKind.METHOD_CALL, path),
                DependencyFact(service, repository, DependencyKind.METHOD_CALL, path),
                DependencyFact(repository, controller, DependencyKind.METHOD_CALL, path),
            )
        val classified =
            facts.copy(
                dependencies = edges,
                classToRole = mapOf(controller to "controller", repository to "repository"),
            )
        val entry = mapOf("from" to "controller", "to" to listOf("repository"), "message" to " ")
        val base = rule("arch", "forbiddenRoleDependencies", mapOf("forbidden" to listOf(entry)))
        val evaluator = ArchForbiddenRoleDependenciesRule()
        val result = evaluator.evaluate(file, classified, base, config()).single()
        assertTrue(result.message.contains("call:save"))
        assertEquals("call:save", result.data["detail"])
        val invalid = base.copy(params = base.params + ("kinds" to listOf("not-a-kind")))
        val error = assertFailsWith<ParamError> { evaluator.evaluate(file, classified, invalid, config()) }
        assertTrue(error.at.endsWith(".kinds[0]"))
        val withRole = classified.copy(classToRole = classified.classToRole + (service to "service"))
        assertEquals(listOf(result), evaluator.evaluate(file, withRole, base, config()))
    }

    fun testDeadCodeIgnoredRolesDoNotExcludeUnclassifiedOwners() {
        val file =
            myFixture.configureByText(
                "Owners.java",
                """
                package matrix;
                class Ignored { private int unused; }
                class Selected {
                    private int unused;
                    void run() {
                        class Local { private int local; }
                        Runnable anonymous = new Runnable() { public void run() {} };
                    }
                }
                class Unclassified { private int unused; }
                """.trimIndent(),
            )
        val extracted = FactExtractor.extractResult(file)
        assertTrue(extracted.errors.isEmpty(), extracted.errors.toString())
        val facts =
            extracted.facts.copy(
                classToRole = mapOf("matrix.Ignored" to "ignore", "matrix.Selected" to "selected"),
            )
        val rule =
            rule(
                "deadcode",
                "unusedPrivateMembers",
                mapOf(
                    "ignoreRoles" to listOf(" ignore "),
                    "check" to mapOf("fields" to true, "methods" to false, "classes" to false),
                ),
            )
        val findings = DeadcodeUnusedPrivateMembersRule().evaluate(file, facts, rule, config())
        assertEquals(setOf("matrix.Selected", "matrix.Unclassified"), findings.map { it.classFqn }.toSet())
        assertEquals(2, findings.size)
        assertTrue(findings.all { it.memberName == "unused" })
    }

    fun testDeadCodeIgnoredRolesWithJavaFallback() {
        withJavaPsiFallback { testDeadCodeIgnoredRolesDoNotExcludeUnclassifiedOwners() }
    }

    fun testKotlinPrivateMembersRespectNameAndClassAnnotationFilters() {
        val file =
            myFixture.configureByText(
                "Members.kt",
                """
                package matrix
                annotation class Keep
                @Keep class Excluded { private fun excluded() {} }
                class Owner {
                    @Keep private fun marked() {}
                    private fun generatedHelper() {}
                    private fun orphan() {}
                    private fun used() {}
                    fun run() { used() }
                }
                """.trimIndent(),
            )
        val facts = FactExtractor.extractResult(file).facts
        val rule =
            rule(
                "deadcode",
                "unusedPrivateMembers",
                mapOf(
                    "check" to mapOf("fields" to false, "methods" to true, "classes" to false),
                    "ignoreNameRegex" to listOf(" ^generated "),
                    "ignoreIfAnnotatedWithExact" to listOf("matrix.Keep"),
                    "ignoreIfContainingClassAnnotatedWithPrefix" to listOf("matrix."),
                ),
            )
        val result = DeadcodeUnusedPrivateMembersRule().evaluate(file, facts, rule, config())
        assertEquals(listOf("orphan"), result.map { it.memberName })
    }

    fun testDeadCodeChecksWithNoEnabledMemberKindsAndMalformedCheckMap() {
        val file = myFixture.configureByText("Owner.java", "package matrix; class Owner { private int unused; }")
        val facts = FactExtractor.extractResult(file).facts
        val evaluator = DeadcodeUnusedPrivateMembersRule()
        val disabled =
            rule(
                "deadcode",
                "unusedPrivateMembers",
                mapOf(
                    "check" to mapOf("fields" to false, "methods" to false, "classes" to false),
                ),
            )
        assertTrue(evaluator.evaluate(file, facts, disabled, config()).isEmpty())
        for (check in listOf("fields", mapOf(null to true), mapOf("fields" to "invalid"))) {
            assertFailsWith<ParamError> {
                evaluator.evaluate(file, facts, disabled.copy(params = mapOf("check" to check)), config())
            }
        }
        val fields = disabled.copy(params = mapOf("check" to mapOf("methods" to false, "classes" to false), "ignoreRoles" to listOf(" ")))
        assertEquals(listOf("unused"), evaluator.evaluate(file, facts, fields, config()).map { it.memberName })
    }

    fun testDeadCodeCompatibilityHandlesAbsentAnnotationAndVisibilityMetadata() {
        val file =
            myFixture.configureByText(
                "Owner.java",
                "package matrix; class Owner { private int unused; }",
            ) as com.intellij.psi.PsiJavaFile
        val clazz = file.classes.single()
        val field = clazz.fields.single()
        val evaluator = DeadcodeUnusedPrivateMembersRule()
        val classIgnore =
            evaluator.javaClass
                .getDeclaredMethod(
                    "shouldIgnoreClassByAnnotation",
                    com.intellij.psi.PsiModifierListOwner::class.java,
                    Set::class.java,
                    Set::class.java,
                ).apply { isAccessible = true }
        val noModifiers =
            object : com.intellij.psi.PsiClass by clazz {
                override fun getModifierList(): com.intellij.psi.PsiModifierList? = null
            }
        assertEquals(false, classIgnore.invoke(evaluator, noModifiers, setOf("matrix.Keep"), emptySet<String>()))
        val memberIgnore =
            evaluator.javaClass
                .getDeclaredMethod(
                    "shouldIgnoreMember",
                    com.intellij.psi.PsiMember::class.java,
                    List::class.java,
                    Set::class.java,
                    Set::class.java,
                ).apply { isAccessible = true }
        val unnamed =
            java.lang.reflect.Proxy.newProxyInstance(
                com.intellij.psi.PsiField::class.java.classLoader,
                arrayOf(com.intellij.psi.PsiField::class.java),
            ) { _, method, args ->
                if (method.name == "getName") null else method.invoke(field, *(args ?: emptyArray()))
            } as com.intellij.psi.PsiField
        assertEquals(false, memberIgnore.invoke(evaluator, unnamed, emptyList<Regex>(), setOf("matrix.Keep"), emptySet<String>()))
        val noMemberModifiers =
            object : com.intellij.psi.PsiField by field {
                override fun getModifierList(): com.intellij.psi.PsiModifierList? = null
            }
        assertEquals(false, memberIgnore.invoke(evaluator, noMemberModifiers, emptyList<Regex>(), setOf("matrix.Keep"), emptySet<String>()))
        val uastIgnore =
            evaluator.javaClass
                .getDeclaredMethod(
                    "shouldIgnoreMemberByAnnotationFqns",
                    String::class.java,
                    List::class.java,
                    List::class.java,
                    Set::class.java,
                    Set::class.java,
                ).apply { isAccessible = true }
        assertEquals(
            true,
            uastIgnore.invoke(evaluator, null, listOf("matrix.Keep"), listOf(Regex("unused")), setOf("matrix.Keep"), emptySet<String>()),
        )
        assertEquals(
            false,
            uastIgnore.invoke(evaluator, "", emptyList<String>(), listOf(Regex("unused")), emptySet<String>(), emptySet<String>()),
        )
        val isPrivate =
            evaluator.javaClass
                .getDeclaredMethod("isPrivate", org.jetbrains.uast.UDeclaration::class.java)
                .apply { isAccessible = true }

        fun declaration(
            source: com.intellij.psi.PsiElement?,
            javaPsi: com.intellij.psi.PsiElement?,
        ): org.jetbrains.uast.UDeclaration =
            java.lang.reflect.Proxy.newProxyInstance(
                org.jetbrains.uast.UDeclaration::class.java.classLoader,
                arrayOf(org.jetbrains.uast.UDeclaration::class.java),
            ) { _, method, _ ->
                when (method.name) {
                    "getVisibility" -> org.jetbrains.uast.UastVisibility.PUBLIC
                    "getSourcePsi" -> source
                    "getJavaPsi" -> javaPsi
                    else -> null
                }
            } as org.jetbrains.uast.UDeclaration
        assertEquals(true, isPrivate.invoke(evaluator, declaration(null, field)))
        assertEquals(true, isPrivate.invoke(evaluator, declaration(field, null)))
        assertEquals(false, isPrivate.invoke(evaluator, declaration(field.nameIdentifier, null)))
        assertEquals(false, isPrivate.invoke(evaluator, declaration(null, null)))
    }

    fun testGlobalReferenceSearchIsUsedWhenTheLocalScopeHasNoUsage() {
        val ownerFile =
            myFixture.addFileToProject(
                "matrix/Owner.java",
                "package matrix; public class Owner { public static void shared() {} }",
            ) as com.intellij.psi.PsiJavaFile
        val owner = ownerFile.classes.single()
        myFixture.addFileToProject("matrix/Peer.java", "package matrix; class Peer { void use() { Owner.shared(); } }")
        com.intellij.testFramework.IndexingTestUtil
            .waitUntilIndexesAreReady(project)
        val method = owner.findMethodsByName("shared", false).single()
        val evaluator = DeadcodeUnusedPrivateMembersRule()
        val used =
            evaluator.javaClass
                .getDeclaredMethod(
                    "isUsed",
                    com.intellij.psi.PsiElement::class.java,
                    com.intellij.psi.search.SearchScope::class.java,
                    com.intellij.psi.search.GlobalSearchScope::class.java,
                ).apply { isAccessible = true }
        assertEquals(
            true,
            used.invoke(
                evaluator,
                method,
                com.intellij.psi.search
                    .LocalSearchScope(owner),
                com.intellij.psi.search.GlobalSearchScope
                    .projectScope(project),
            ),
        )
    }

    private fun FactsIndex.withRole(
        classFqn: String,
        role: String,
    ): FactsIndex = copy(classToRole = mapOf(classFqn to role), roles = mapOf(role to setOf(classFqn)))

    private fun rule(
        type: String,
        name: String,
        params: Map<String, Any?>,
    ): RuleDef = RuleDef(type, name, null, true, Severity.ERROR, null, params)

    private fun config(): ShamashPsiConfigV1 =
        SchemaResources.openReferenceYaml().reader().use {
            checkNotNull(ConfigValidation.loadAndValidateV1(StringReader(it.readText())).config)
        }
}
