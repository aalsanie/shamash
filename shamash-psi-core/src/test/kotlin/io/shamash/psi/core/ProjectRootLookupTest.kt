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
import kotlin.test.assertNotNull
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
        val directory = assertNotNull(ShamashProjectUtil.guessProjectDir(project))
        assertTrue(directory.isDirectory)
        assertEquals(Path.of(directory.path), ShamashProjectUtil.guessProjectDirPath(project))
        val base = Path.of(directory.path)
        assertEquals(base.resolve("src/main/resources").normalize(), ResourceBaseLookup.fallbackResourceRootPath(base))
    }
}
