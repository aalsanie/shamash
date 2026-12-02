/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.shamash.intellij.plugin.ui.source

import io.shamash.psi.core.source.ProjectSourceSnapshot
import io.shamash.psi.core.source.SourceAnalysisProfile
import io.shamash.psi.core.source.SourceCoverage
import io.shamash.psi.core.source.SourceEntity
import io.shamash.psi.core.source.SourceEntityId
import io.shamash.psi.core.source.SourceEntityKind
import io.shamash.psi.core.source.SourceGraphAnalyzer
import io.shamash.psi.core.source.SourcePackageId
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourceExploreTreeContractTest {
    private val first = entity("left", "shared", "Alpha")
    private val second = entity("left", "shared", "Beta")
    private val third = entity("right", "", "Gamma")
    private val graph =
        SourceGraphAnalyzer().analyze(
            ProjectSourceSnapshot(
                SourceAnalysisProfile(),
                listOf(first, second, third),
                emptyList(),
                emptyList(),
                emptyList(),
                SourceCoverage(3, 3, 0, 0, 0, 0, false),
                true,
            ),
        )
    private val left = SourceSelection.Module("left")
    private val pkg = SourceSelection.Package(SourcePackageId("left", "shared"))
    private val alpha = SourceSelection.Declaration(first.id)
    private val beta = SourceSelection.Declaration(second.id)

    @Test
    fun pathsAndChildIndicesRoundTripAcrossModulesPackagesAndDeclarations() {
        val tree = SourceExploreTreeModel(SourceUiModel(graph), "")
        val root = tree.root
        assertFalse(tree.isEmpty())
        assertEquals(2, tree.getChildCount(root))
        assertEquals(left, tree.getChild(root, 0))
        assertEquals(0, tree.getIndexOfChild(root, left))
        assertEquals(pkg, tree.getChild(left, 0))
        assertEquals(0, tree.getIndexOfChild(left, pkg))
        assertEquals(2, tree.getChildCount(pkg))
        assertEquals(alpha, tree.getChild(pkg, 0))
        assertEquals(beta, tree.getChild(pkg, 1))
        assertEquals(1, tree.getIndexOfChild(pkg, beta))
        assertEquals(listOf(root, left), requireNotNull(tree.pathFor(left)).path.toList())
        assertEquals(listOf(root, left, pkg), requireNotNull(tree.pathFor(pkg)).path.toList())
        assertEquals(listOf(root, left, pkg, alpha), requireNotNull(tree.pathFor(alpha)).path.toList())
        val defaultPackage = SourceSelection.Package(SourcePackageId("right", ""))
        val gamma = SourceSelection.Declaration(third.id)
        assertEquals(defaultPackage, tree.getChild(SourceSelection.Module("right"), 0))
        assertEquals(gamma, tree.getChild(defaultPackage, 0))
        assertEquals(gamma, tree.pathFor(gamma)?.lastPathComponent)
        assertTrue(tree.isLeaf(alpha))
        assertFalse(tree.isLeaf(pkg))
        assertEquals(0, tree.getChildCount(alpha))
        assertFailsWith<IndexOutOfBoundsException> { tree.getChild(alpha, 0) }
    }

    @Test
    fun filteredOrMissingSelectionsNeverRestoreAnInvalidTreePath() {
        val tree = SourceExploreTreeModel(SourceUiModel(graph), " alpha ")
        assertEquals(1, tree.getChildCount(tree.root))
        assertEquals(1, tree.getChildCount(pkg))
        assertEquals(alpha, tree.pathFor(alpha)?.lastPathComponent)
        assertNull(tree.pathFor(beta))
        assertEquals(-1, tree.getIndexOfChild(pkg, beta))
        val missingDeclaration = SourceSelection.Declaration(first.id.copy(signature = "missing"))
        val missingPackage = SourceSelection.Package(SourcePackageId("left", "missing"))
        val missingModule = SourceSelection.Module("missing")
        assertNull(tree.pathFor(missingDeclaration))
        assertNull(tree.pathFor(missingPackage))
        assertNull(tree.pathFor(missingModule))
        assertNull(tree.pathFor(SourceSelection.Declaration(third.id)))
        assertEquals(-1, tree.getIndexOfChild(left, alpha))
        assertEquals(-1, tree.getIndexOfChild(missingModule, pkg))
        assertEquals(-1, tree.getIndexOfChild(missingPackage, alpha))
        assertEquals(-1, tree.getIndexOfChild(pkg, left))
        assertEquals(0, tree.getChildCount(missingPackage))
        assertEquals(0, tree.getChildCount(missingModule))
    }

    @Test
    fun absentAndEmptyGraphsExposeNoPhantomDeclarations() {
        val empty = SourceExploreTreeModel(null, "")
        val noMatches = SourceExploreTreeModel(SourceUiModel(graph), "not present")
        for (tree in listOf(empty, noMatches)) {
            assertTrue(tree.isEmpty())
            assertEquals(0, tree.getChildCount(tree.root))
            assertNull(tree.pathFor(left))
            assertNull(tree.pathFor(pkg))
            assertNull(tree.pathFor(alpha))
            assertEquals(-1, tree.getIndexOfChild(tree.root, left))
        }
    }

    private fun entity(
        module: String,
        pkg: String,
        name: String,
    ): SourceEntity =
        SourceEntity(
            SourceEntityId(module, "file:///src/$module", "file:///src/$module/$name.kt", SourceEntityKind.CLASS, name),
            pkg,
            name,
            0,
        )
}
