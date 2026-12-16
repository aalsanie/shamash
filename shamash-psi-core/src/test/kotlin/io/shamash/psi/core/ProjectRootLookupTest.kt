/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core

import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightFixtureTestCase
import io.shamash.psi.core.config.intellij.ResourceBaseLookup
import io.shamash.psi.core.intellij.ShamashProjectUtil
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectRootLookupTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    fun testResourceLookupPrefersMainResourcesOverTestResources() {
        assertNull(ResourceBaseLookup.bestResourceRootPath(project))
        val testRoot = myFixture.tempDirFixture.findOrCreateDir("src/test/resources")
        PsiTestUtil.addSourceRoot(myModule, testRoot)
        assertEquals(testRoot.toNioPath(), ResourceBaseLookup.bestResourceRootPath(project))
        val javaRoot = myFixture.tempDirFixture.findOrCreateDir("src/main/java")
        PsiTestUtil.addSourceRoot(myModule, javaRoot)
        assertEquals(testRoot.toNioPath(), ResourceBaseLookup.bestResourceRootPath(project))
        val main = myFixture.tempDirFixture.findOrCreateDir("src/main/resources")
        PsiTestUtil.addSourceRoot(myModule, main)
        assertEquals(main.toNioPath(), ResourceBaseLookup.bestResourceRootPath(project))
    }

    fun testProjectDirectoryAndFallbackPathsAreConsistent() {
        val directory = kotlin.test.assertNotNull(ShamashProjectUtil.guessProjectDir(project))
        assertTrue(directory.isDirectory)
        assertEquals(Path.of(directory.path), ShamashProjectUtil.guessProjectDirPath(project))
        val base = Path.of(directory.path)
        assertEquals(base.resolve("src/main/resources").normalize(), ResourceBaseLookup.fallbackResourceRootPath(base))
    }

    fun testValidBaseDirectoryWinsOverProjectFileParent() {
        val preferred = myFixture.tempDirFixture.findOrCreateDir("preferred-base")
        val marker = myFixture.addFileToProject("alternate-base/project.marker", "fixture").virtualFile
        val candidate = projectWithPaths(preferred.path, marker)
        assertEquals(preferred, ShamashProjectUtil.guessProjectDir(candidate))
        assertEquals(preferred.toNioPath(), ShamashProjectUtil.guessProjectDirPath(candidate))
    }

    fun testMissingBlankAndNonDirectoryBasePathsFallBackToProjectFileParent() {
        val marker = myFixture.addFileToProject("fallback-base/project.marker", "fixture").virtualFile
        val parent = requireNotNull(marker.parent)
        for (base in listOf(null, "", " ", marker.path, parent.path + "/missing-directory")) {
            val candidate = projectWithPaths(base, marker)
            assertEquals(parent, ShamashProjectUtil.guessProjectDir(candidate), base.orEmpty())
            assertEquals(parent.toNioPath(), ShamashProjectUtil.guessProjectDirPath(candidate))
        }
    }

    fun testUnavailableProjectPathsFallBackToRegisteredContentRoot() {
        val roots =
            com.intellij.openapi.roots.ProjectRootManager
                .getInstance(project)
                .contentRoots
        val expected = roots.first { it.isValid && it.isDirectory }
        val candidate = projectWithPaths(null, null)
        assertEquals(expected, ShamashProjectUtil.guessProjectDir(candidate))
        assertEquals(expected.toNioPath(), ShamashProjectUtil.guessProjectDirPath(candidate))
    }

    private fun projectWithPaths(
        base: String?,
        projectFile: com.intellij.openapi.vfs.VirtualFile?,
    ): com.intellij.openapi.project.Project {
        val backing = project
        return object : com.intellij.openapi.project.Project by backing {
            override fun getBasePath(): String? = base

            override fun getProjectFile(): com.intellij.openapi.vfs.VirtualFile? = projectFile
        }
    }
}
