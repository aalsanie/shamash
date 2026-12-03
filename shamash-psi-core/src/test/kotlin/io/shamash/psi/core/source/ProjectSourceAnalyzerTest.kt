/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.source

import com.intellij.facet.FacetManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.module.JavaModuleType
import com.intellij.openapi.progress.util.ProgressIndicatorBase
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.psi.PsiDocumentManager
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightFixtureTestCase
import org.jetbrains.jps.model.java.JavaSourceRootProperties
import org.jetbrains.jps.model.java.JavaSourceRootType
import org.jetbrains.kotlin.config.SourceKotlinRootType
import org.jetbrains.kotlin.idea.facet.KotlinFacetType
import org.jetbrains.kotlin.platform.js.JsPlatforms
import org.jetbrains.kotlin.platform.jvm.JvmPlatforms
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProjectSourceAnalyzerTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    override fun setUp() {
        super.setUp()
        PsiTestUtil.addSourceRoot(myFixture.module, myFixture.tempDirFixture.findOrCreateDir("src/main/java"))
        PsiTestUtil.addSourceRoot(myFixture.module, myFixture.tempDirFixture.findOrCreateDir("src/main/kotlin"))
    }

    fun testNestedJavaGenericPreservesInnerTargetWithPreciseEvidence() {
        java("Repository.java", "package demo; public class Repository {}")
        java(
            "Service.java",
            "package demo; class Service { java.util.List<java.util.Map<String, ? extends Repository[]>> repos; }",
        )
        val snapshot = analyze()
        assertEquals(2, snapshot.coverage.analyzedFiles)
        assertFalse(snapshot.coverage.truncated)
        val edge =
            snapshot.references.single {
                it.target is SourceTarget.Internal &&
                    (it.target as SourceTarget.Internal).entity.signature == "demo.Repository" &&
                    it.kind == SourceDependencyKind.TYPE
            }
        assertTrue(edge.evidence.offset > 0)
        assertEquals("demo.Repository", (edge.target as SourceTarget.Internal).entity.signature)
        assertTrue(snapshot.coverage.resolvedOccurrences >= 1)
    }

    fun testJavaToKotlinAndKotlinToJavaResolveDeclarations() {
        java("JavaTarget.java", "package demo; public class JavaTarget { public void ping() {} }")
        kotlin("KotlinTarget.kt", "package demo\nclass KotlinTarget { fun pong(j: JavaTarget) { j.ping() } }")
        java(
            "JavaCaller.java",
            "package demo; class JavaCaller { void call(KotlinTarget k) { k.pong(new JavaTarget()); } }",
        )
        val snapshot = analyze()
        val edges = snapshot.references.filter { it.target is SourceTarget.Internal }
        assertTrue(
            edges.any {
                it.from.signature.contains("JavaCaller") &&
                    (it.target as SourceTarget.Internal).entity.signature.contains("KotlinTarget")
            },
            snapshot.diagnostics.toString(),
        )
        assertTrue(
            edges.any {
                it.from.signature.contains("KotlinTarget") &&
                    (it.target as SourceTarget.Internal).entity.signature.contains("JavaTarget")
            },
            snapshot.diagnostics.toString(),
        )
    }

    fun testKotlinTopLevelDeclarationsRetainPackageAndFileIdentity() {
        java("Repository.java", "package demo; public class Repository {}")
        kotlin(
            "Functions.kt",
            "package demo\nfun helper(repo: Repository) = repo\nval singleton = Repository()",
        )
        kotlin(
            "Caller.kt",
            "package demo\nclass Caller { fun use() { helper(Repository()); val p = singleton } }",
        )
        val snapshot = analyze()
        val functions = snapshot.entities.filter { it.id.declarationKind == SourceEntityKind.FUNCTION }
        assertTrue(functions.any { it.id.signature.contains("demo.helper") && it.packageName == "demo" })
        val properties = snapshot.entities.filter { it.id.declarationKind == SourceEntityKind.PROPERTY }
        assertTrue(properties.any { it.id.signature == "demo.singleton" && it.packageName == "demo" })
        val callerTargets = snapshot.references.filter { it.from.signature.contains("Caller") }.map { it.target }
        assertTrue(
            callerTargets.any {
                it is SourceTarget.Internal && it.entity.declarationKind == SourceEntityKind.FUNCTION &&
                    it.entity.signature.contains("demo.helper")
            },
            callerTargets.toString(),
        )
        assertTrue(
            callerTargets.any {
                it is SourceTarget.Internal && it.entity.declarationKind == SourceEntityKind.PROPERTY &&
                    it.entity.signature == "demo.singleton"
            },
            callerTargets.toString(),
        )
    }

    fun testKotlinObjectsExtensionsCompanionsAndAliasesRemainDistinct() {
        java("Repository.java", "package demo; public class Repository {}")
        kotlin(
            "Declarations.kt",
            """
            package demo
            typealias Db = Repository
            object Registry { val repo: Db = Repository() }
            fun Repository.extension(): Repository = this
            class Factory {
                companion object { fun make(): Repository = Repository() }
            }
            """.trimIndent(),
        )
        kotlin(
            "Use.kt",
            """
            package demo
            class Use {
                fun call() {
                    val db: Db = Registry.repo
                    db.extension()
                    Factory.make()
                }
            }
            """.trimIndent(),
        )
        val snapshot = analyze()
        assertTrue(
            snapshot.entities.any {
                it.id.declarationKind == SourceEntityKind.TYPE_ALIAS && it.id.signature == "demo.Db"
            },
        )
        assertTrue(
            snapshot.entities.any {
                it.id.declarationKind == SourceEntityKind.OBJECT && it.id.signature.contains("Registry")
            },
        )
        assertTrue(
            snapshot.entities.any {
                it.id.declarationKind == SourceEntityKind.FUNCTION && it.id.signature.contains("extension")
            },
        )
        assertTrue(
            snapshot.entities.any {
                it.id.signature.contains("Factory.Companion.make")
            },
        )
        assertTrue(
            snapshot.references.any {
                it.from.signature.contains("Use") &&
                    (it.target as? SourceTarget.Internal)?.entity?.signature?.contains("demo.Repository") == true
            },
            snapshot.diagnostics.toString(),
        )
    }

    fun testGenericKotlinTypeAliasesRetainAllResolvedArguments() {
        java("Repository.java", "package demo; public class Repository {}")
        kotlin("Aliases.kt", "package demo\ntypealias Repositories = List<Repository>")
        kotlin(
            "AliasUser.kt",
            "package demo\nclass AliasUser { val items: Repositories = emptyList() }",
        )
        val result = analyze()
        assertTrue(
            result.references.any {
                it.from.signature == "demo.AliasUser.items" &&
                    (it.target as? SourceTarget.Internal)?.entity?.signature == "demo.Repository"
            },
            result.references.toString(),
        )
    }

    fun testTestRootAndNestedRootsAreExcludedOrDeduplicated() {
        val nested = myFixture.tempDirFixture.findOrCreateDir("src/main/java/demo")
        PsiTestUtil.addSourceRoot(myFixture.module, nested)
        val tests = myFixture.tempDirFixture.findOrCreateDir("src/test/java")
        PsiTestUtil.addSourceRoot(myFixture.module, tests, true)
        java("Production.java", "package demo; public class Production {}")
        myFixture.addFileToProject("src/test/java/demo/TestOnly.java", "package demo; class TestOnly {}")
        val snapshot = analyze()
        assertEquals(1, snapshot.coverage.eligibleFiles)
        assertEquals(1, snapshot.entities.count { it.displayName.contains("Production") })
        assertTrue(snapshot.entities.none { it.displayName.contains("TestOnly") })
        assertEquals(
            1,
            snapshot.entities
                .map { it.id.fileUrl }
                .distinct()
                .size,
        )
    }

    fun testUnresolvedJavaReferenceIsPartialNotClean() {
        java("MissingCaller.java", "package demo; class MissingCaller { MissingTarget dep; }")
        val snapshot = analyze()
        assertFalse(snapshot.complete)
        assertTrue(snapshot.coverage.unresolvedOccurrences > 0)
        assertTrue(snapshot.references.any { it.target is SourceTarget.Unresolved })
        assertTrue(snapshot.diagnostics.any { it.phase == "resolve" })
    }

    fun testUnsavedEditorChangesAffectEdgesWithoutSavingDiskBytes() {
        java("Target.java", "package demo; class Target {}")
        val file = java("Caller.java", "package demo; class Caller {}")
        val path =
            java.nio.file.Path
                .of(file.virtualFile.path)
        val bytes =
            java.nio.file.Files
                .readAllBytes(path)
                .toList()
        val before = analyze()
        assertTrue(before.relationships.isEmpty(), before.relationships.toString())
        val document = requireNotNull(FileDocumentManager.getInstance().getDocument(file.virtualFile))
        WriteCommandAction.runWriteCommandAction(project) {
            document.setText("package demo; class Caller { Target target; }")
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }
        val after = analyze()
        assertTrue(after.relationships.any { it.target.signature == "demo.Target" }, after.diagnostics.toString())
        assertEquals(
            bytes,
            java.nio.file.Files
                .readAllBytes(path)
                .toList(),
        )
        assertTrue(FileDocumentManager.getInstance().isDocumentUnsaved(document))
    }

    fun testGraphAssemblyStageIsReachedForSelectedProductionSources() {
        java("Repository.java", "package demo; class Repository {}")
        var graphAssemblyCalls = 0
        val result =
            analyze {
                graphAssemblyCalls++
            }
        assertEquals(1, graphAssemblyCalls)
        assertEquals(1, result.coverage.analyzedFiles)
    }

    fun testGeneratedJavaAndKotlinSourceRootsAreExcluded() {
        val generatedJava = myFixture.tempDirFixture.findOrCreateDir("generated/java")
        val generatedKotlin = myFixture.tempDirFixture.findOrCreateDir("generated/kotlin")
        PsiTestUtil.addSourceRoot(
            myFixture.module,
            generatedJava,
            JavaSourceRootType.SOURCE,
            JavaSourceRootProperties("", true),
        )
        PsiTestUtil.addSourceRoot(
            myFixture.module,
            generatedKotlin,
            JavaSourceRootType.SOURCE,
            JavaSourceRootProperties("", true),
        )
        myFixture.addFileToProject("generated/java/demo/JavaGenerated.java", "package demo; class JavaGenerated {}")
        myFixture.addFileToProject("generated/kotlin/demo/KotlinGenerated.kt", "package demo\nclass KotlinGenerated")
        java("Production.java", "package demo; class Production {}")
        val snapshot = analyze(SourceAnalysisProfile(maxFiles = 1))
        assertEquals(1, snapshot.coverage.eligibleFiles)
        assertFalse(snapshot.coverage.truncated)
        assertTrue(snapshot.entities.any { it.displayName.contains("Production") })
        assertTrue(snapshot.entities.none { it.displayName.contains("Generated") })
    }

    fun testUnknownKotlinRootProducesPartialCoverageAndScopeDiagnostic() {
        val kotlinRoot = myFixture.tempDirFixture.findOrCreateDir("additional/kotlin")
        PsiTestUtil.addSourceRoot(myModule, kotlinRoot, SourceKotlinRootType, JavaSourceRootProperties("", false))
        myFixture.addFileToProject("additional/kotlin/demo/Common.kt", "package demo\nclass Common")
        java("Regular.java", "package demo; class Regular {}")
        val snapshot = analyze()
        assertEquals(1, snapshot.coverage.eligibleFiles)
        assertEquals(1, snapshot.coverage.uncertainFiles)
        assertFalse(snapshot.complete)
        assertEquals(1, snapshot.coverage.excludedReasons[SourceExclusion.UNKNOWN_PLATFORM.name])
        assertTrue(snapshot.diagnostics.any { it.phase == "scope" })
        assertTrue(snapshot.entities.any { it.displayName.contains("Regular") })
        assertFalse(snapshot.entities.any { it.displayName.contains("Common") })
    }

    fun testExplicitJvmFacetResolvesPreviouslyUncertainKotlinRoot() {
        val kotlinRoot = myFixture.tempDirFixture.findOrCreateDir("additional/kotlin")
        PsiTestUtil.addSourceRoot(myModule, kotlinRoot, SourceKotlinRootType, JavaSourceRootProperties("", false))
        myFixture.addFileToProject("additional/kotlin/demo/Included.kt", "package demo\nclass Included")
        assertEquals(1, analyze().coverage.uncertainFiles)
        val facetManager = FacetManager.getInstance(myModule)
        val config = KotlinFacetType.INSTANCE.createDefaultConfiguration()
        config.settings.targetPlatform = JvmPlatforms.defaultJvmPlatform
        val facet = facetManager.createFacet(KotlinFacetType.INSTANCE, "Kotlin", config, null)
        WriteCommandAction.runWriteCommandAction(project) {
            facetManager.createModifiableModel().apply {
                addFacet(facet)
                commit()
            }
        }
        val snapshot = analyze()
        assertEquals(1, snapshot.coverage.eligibleFiles)
        assertEquals(0, snapshot.coverage.uncertainFiles)
        assertTrue(snapshot.entities.any { it.displayName.contains("Included") })
    }

    fun testJvmReferenceToUnsupportedModuleCannotBecomeInternal() {
        val jsRoot = myFixture.tempDirFixture.findOrCreateDir("js-module")
        val js = PsiTestUtil.addModule(project, JavaModuleType.getModuleType(), "js-module", jsRoot)
        PsiTestUtil.addSourceRoot(js, jsRoot)
        ModuleRootModificationUtil.addDependency(myModule, js)
        val manager = FacetManager.getInstance(js)
        val config = KotlinFacetType.INSTANCE.createDefaultConfiguration()
        config.settings.targetPlatform = JsPlatforms.defaultJsPlatform
        val facet = manager.createFacet(KotlinFacetType.INSTANCE, "Kotlin", config, null)
        WriteCommandAction.runWriteCommandAction(project) {
            manager.createModifiableModel().apply {
                addFacet(facet)
                commit()
            }
        }
        myFixture.addFileToProject("js-module/external/External.java", "package external; public class External {}")
        java("Caller.java", "package demo; class Caller { external.External target; }")
        val snapshot = analyze()
        assertEquals(1, snapshot.coverage.eligibleFiles)
        assertEquals(1, snapshot.coverage.excludedReasons[SourceExclusion.NON_JVM.name])
        assertTrue(snapshot.entities.none { it.id.moduleId == js.name })
        assertTrue(snapshot.relationships.none { it.target.moduleId == js.name })
        assertTrue(snapshot.references.none { (it.target as? SourceTarget.Internal)?.entity?.moduleId == js.name })
        assertTrue(
            snapshot.references.any { it.from.signature.contains("Caller") && it.target is SourceTarget.External },
            snapshot.references.toString(),
        )
    }

    fun testPsiModificationDuringAssemblyCannotPublishStaleSource() {
        val source = java("Original.java", "package demo; class Original {}")
        val document = requireNotNull(FileDocumentManager.getInstance().getDocument(source.virtualFile))
        assertFailsWith<SourceRevisionChangedException> {
            analyze {
                WriteCommandAction.runWriteCommandAction(project) {
                    document.insertString(document.textLength, "\n// changed during graph assembly")
                    PsiDocumentManager.getInstance(project).commitDocument(document)
                }
            }
        }
    }

    fun testRootModificationDuringAssemblyCannotPublishStaleSource() {
        java("Original.java", "package demo; class Original {}")
        val otherRoot = myFixture.tempDirFixture.findOrCreateDir("other-production")
        assertFailsWith<SourceRevisionChangedException> {
            analyze {
                PsiTestUtil.addSourceRoot(myModule, otherRoot)
            }
        }
    }

    fun testFacetRevisionAloneRejectsInFlightSnapshot() {
        java("Original.java", "package demo; class Original {}")
        val manager = FacetManager.getInstance(myModule)
        val config = KotlinFacetType.INSTANCE.createDefaultConfiguration()
        config.settings.targetPlatform = JvmPlatforms.defaultJvmPlatform
        val facet = manager.createFacet(KotlinFacetType.INSTANCE, "Kotlin", config, null)
        val scopeRevision = JvmSourceScopeRevision.getInstance(project)
        val revisionBefore = scopeRevision.revision

        assertFailsWith<SourceRevisionChangedException> {
            analyze {
                val psiRevision =
                    com.intellij.psi.util.PsiModificationTracker
                        .getInstance(project)
                        .modificationCount
                val rootRevision =
                    com.intellij.openapi.roots.ProjectRootModificationTracker
                        .getInstance(project)
                        .modificationCount
                project.messageBus.syncPublisher(FacetManager.FACETS_TOPIC).facetConfigurationChanged(facet)
                assertTrue(scopeRevision.revision > revisionBefore)
                assertEquals(
                    psiRevision,
                    com.intellij.psi.util.PsiModificationTracker
                        .getInstance(project)
                        .modificationCount,
                )
                assertEquals(
                    rootRevision,
                    com.intellij.openapi.roots.ProjectRootModificationTracker
                        .getInstance(project)
                        .modificationCount,
                )
            }
        }
    }

    fun testFacetMutationDuringAssemblyCannotPublishStaleJvmAnalysis() {
        java("Original.java", "package demo; class Original {}")
        val service = JvmSourceScopeRevision.getInstance(project)
        val before = service.revision
        assertFailsWith<SourceRevisionChangedException> {
            analyze {
                val manager = FacetManager.getInstance(myModule)
                val config = KotlinFacetType.INSTANCE.createDefaultConfiguration()
                config.settings.targetPlatform = JsPlatforms.defaultJsPlatform
                val facet = manager.createFacet(KotlinFacetType.INSTANCE, "Kotlin", config, null)
                WriteCommandAction.runWriteCommandAction(project) {
                    manager.createModifiableModel().apply {
                        addFacet(facet)
                        commit()
                    }
                }
                assertTrue(service.revision > before)
            }
        }
        val snapshot = analyze()
        assertEquals(0, snapshot.coverage.eligibleFiles)
        assertEquals(1, snapshot.coverage.excludedReasons[SourceExclusion.NON_JVM.name])
    }

    fun testUnrepresentableGenericBoundCannotInventAReferenceOffset() {
        java("Repository.java", "package demo; public class Repository {}")
        java(
            "Bounded.java",
            "package demo; class Bounded<T extends Repository> { T value; }",
        )
        val snapshot = analyze()
        assertFalse(snapshot.complete)
        assertTrue(
            snapshot.diagnostics.any {
                it.phase == "type" && it.message.contains("Cannot uniquely locate generic type witness for Repository")
            },
            snapshot.diagnostics.toString(),
        )
        assertFalse(
            snapshot.references.any {
                it.from.signature == "demo.Bounded#value" &&
                    (it.target as? SourceTarget.Internal)?.entity?.signature == "demo.Repository"
            },
        )
    }

    fun testRelationshipLimitCannotProduceACompleteResult() {
        java("Owner.java", "package demo; class Owner { TargetOne one; TargetTwo two; }")
        java("TargetOne.java", "package demo; class TargetOne {}")
        java("TargetTwo.java", "package demo; class TargetTwo {}")
        val snapshot = analyze(SourceAnalysisProfile(maxRelationships = 1))
        assertFalse(snapshot.complete)
        assertTrue(snapshot.coverage.truncated)
        assertTrue(snapshot.coverage.resolvedOccurrences >= 2)
        assertTrue(snapshot.diagnostics.any { it.phase == "limit" })
        assertEquals(1, snapshot.relationships.size)
    }

    fun testFileLimitMarksSnapshotIncomplete() {
        java("A.java", "package demo; class A {}")
        java("B.java", "package demo; class B {}")
        val snapshot = analyze(SourceAnalysisProfile(maxFiles = 1))
        assertFalse(snapshot.complete)
        assertTrue(snapshot.coverage.truncated)
        assertEquals(1, snapshot.coverage.eligibleFiles)
        assertTrue(snapshot.diagnostics.any { it.phase == "limit" })
    }

    fun testEmptyProductionScopeDoesNotInvokeGraphAssemblyCallback() {
        val snapshot = analyze { error("Empty source scope must not invoke graph assembly") }
        assertEquals(0, snapshot.coverage.eligibleFiles)
        assertEquals(0, snapshot.coverage.analyzedFiles)
        assertEquals(0, snapshot.coverage.failedFiles)
        assertTrue(snapshot.entities.isEmpty())
        assertTrue(snapshot.references.isEmpty())
        assertTrue(snapshot.relationships.isEmpty())
        assertTrue(snapshot.complete, snapshot.diagnostics.toString())
    }

    fun testCancellationBeforeGraphAssemblyCannotPublishSnapshot() {
        java("Owner.java", "package demo; class Owner {}")
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val indicator = ProgressIndicatorBase()
        assertFailsWith<com.intellij.openapi.progress.ProcessCanceledException> {
            ProjectSourceAnalyzer(project).analyze(indicator) { indicator.cancel() }
        }
        val recovered = analyze()
        assertEquals(1, recovered.coverage.analyzedFiles)
        assertTrue(recovered.entities.any { it.id.signature == "demo.Owner" })
    }

    fun testChainedAliasesResolveToRealClassRatherThanAliasEntity() {
        java("Peer.java", "package demo; public class Peer {}")
        kotlin("Aliases.kt", "package demo\ntypealias First = Peer\ntypealias Second = First")
        kotlin("AliasOwner.kt", "package demo\nclass AliasOwner { val value: Second? = null }")
        val snapshot = analyze()
        val references = snapshot.references.filter { it.from.signature == "demo.AliasOwner.value" }
        assertTrue(
            references.any { (it.target as? SourceTarget.Internal)?.entity?.signature == "demo.Peer" },
            references.toString(),
        )
        assertTrue(
            references.none {
                val target = (it.target as? SourceTarget.Internal)?.entity?.signature
                target == "demo.First" || target == "demo.Second"
            },
        )
    }

    fun testUnresolvedAliasReportsMissingTargetInsteadOfResolvedDependency() {
        kotlin("Aliases.kt", "package demo\ntypealias Alias = UnavailableTarget")
        kotlin("Owner.kt", "package demo\nclass Owner { val value: Alias? = null }")
        val snapshot = analyze()
        assertFalse(snapshot.complete)
        assertTrue(
            snapshot.references.any {
                it.target is SourceTarget.Unresolved && it.target.name.contains("UnavailableTarget")
            },
            snapshot.references.toString(),
        )
        assertTrue(
            snapshot.references.none {
                it.from.signature == "demo.Owner.value" &&
                    (it.target as? SourceTarget.Internal)?.entity?.signature == "demo.Alias"
            },
        )
        assertTrue(snapshot.diagnostics.any { it.phase == "resolve" })
    }

    fun testKotlinExternalScopeUsesQualifiedDeclarationNames() {
        val file =
            kotlin(
                "Owner.kt",
                """
                package demo
                class Peer { val count = 1; fun work() {} }
                class Owner { fun run(peer: Peer) { peer.work(); val n = peer.count } }
                """.trimIndent(),
            )
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val location = SourceDependencyExtractor.SourceLocation("fixture", "file:///src", file.virtualFile.url)
        val result = SourceDependencyExtractor { null }.extract(file, location)
        assertTrue(result.references.none { it.target is SourceTarget.Internal })
        assertTrue(result.references.any { it.target == SourceTarget.External("demo.Peer") }, result.references.toString())
        assertTrue(result.references.any { it.target == SourceTarget.External("demo.Peer.work") }, result.references.toString())
    }

    fun testPerFileFailurePreservesOtherFilesAndReportsIncompleteCoverage() {
        java("A.java", "package demo; class A {}")
        java("B.java", "package demo; class B {}")
        java("C.java", "package demo; class C {}")
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val analyzer =
            ProjectSourceAnalyzer(project, SourceAnalysisProfile()) { extractor, file, location ->
                when (file.name) {
                    "A.java" -> throw IllegalStateException("file unavailable")
                    "B.java" -> throw IllegalArgumentException()
                    else -> extractor.extract(file, location)
                }
            }
        val result = analyzer.analyze(ProgressIndicatorBase())
        assertFalse(result.complete)
        assertEquals(3, result.coverage.eligibleFiles)
        assertEquals(1, result.coverage.analyzedFiles)
        assertEquals(2, result.coverage.failedFiles)
        assertEquals(listOf("demo.C"), result.entities.map { it.id.signature })
        assertTrue(result.diagnostics.any { it.phase == "extract" && it.message == "IllegalStateException: file unavailable" })
        assertTrue(result.diagnostics.any { it.phase == "extract" && it.message == "IllegalArgumentException: source failed" })
    }

    fun testPerFileCancellationDoesNotBecomeAnIncompleteSuccessfulSnapshot() {
        java("A.java", "package demo; class A {}")
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        for (failure in listOf(
            com.intellij.openapi.progress
                .ProcessCanceledException(),
            java.util.concurrent.CancellationException(),
            InterruptedException(),
        )) {
            val analyzer = ProjectSourceAnalyzer(project, SourceAnalysisProfile()) { _, _, _ -> throw failure }
            try {
                assertFailsWith<com.intellij.openapi.progress.ProcessCanceledException> {
                    analyzer.analyze(ProgressIndicatorBase())
                }
            } finally {
                Thread.interrupted()
            }
        }
        assertEquals(1, analyze().coverage.analyzedFiles)
    }

    private fun analyze(
        profile: SourceAnalysisProfile = SourceAnalysisProfile(),
        beforeGraphAssembly: () -> Unit = {},
    ): ProjectSourceSnapshot {
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        return ProjectSourceAnalyzer(project, profile).analyze(ProgressIndicatorBase(), beforeGraphAssembly)
    }

    private fun java(
        name: String,
        source: String,
    ) = myFixture.addFileToProject("src/main/java/demo/$name", source)

    private fun kotlin(
        name: String,
        source: String,
    ) = myFixture.addFileToProject("src/main/kotlin/demo/$name", source)
}
