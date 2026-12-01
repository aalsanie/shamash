/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.artifacts.util.glob

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GlobMatcherBoundaryTest {
    @Test
    fun `absolute patterns do not match a suffix at a different root`() {
        assertTrue(GlobMatcher.matches("/root/*.kt", "/root/A.kt"))
        assertFalse(GlobMatcher.matches("/root/*.kt", "/other/root/A.kt"))
        assertFalse(GlobMatcher.matches("/root/*.kt", "/root/nested/A.kt"))
    }

    @Test
    fun `single star stays in a segment while terminal double star crosses segments`() {
        assertTrue(GlobMatcher.matches("foo*", "foo"))
        assertTrue(GlobMatcher.matches("foo*", "fooBar"))
        assertFalse(GlobMatcher.matches("foo*", "foo/bar"))
        assertTrue(GlobMatcher.matches("root/**", "root/a/b"))
        assertTrue(GlobMatcher.matches("root/**", "root/"))
        assertTrue(GlobMatcher.matches("**/A.kt", "A.kt"))
        assertTrue(GlobMatcher.matches("**/A.kt", "x/y/A.kt"))
        assertFalse(GlobMatcher.matches("**/A.kt", "x/y/B.kt"))
        assertFalse(GlobMatcher.matches("/a/?/b", "/a/xy/b"))
    }

    @Test
    fun `regex metacharacters in a glob are literal`() {
        for (character in listOf('.', '(', ')', '+', '|', '^', '$', '@', '%', '{', '}', '[', ']')) {
            val pattern = "literal${character}name"
            assertTrue(GlobMatcher.matches(pattern, pattern), "literal $character")
            assertFalse(GlobMatcher.matches(pattern, "literalXname"), "literal $character")
        }
    }

    @Test
    fun `path normalization handles drive letters and repeated separators`() {
        assertEquals("/root/a", GlobMatcher.normalizePath("C:\\root\\\\a"))
        assertEquals("/root/a", GlobMatcher.normalizePath("c:/root///a"))
        assertEquals("root/a", GlobMatcher.normalizePath("root//a"))
        assertTrue(GlobMatcher.matches("C:/root/*.kt", "D:\\root\\A.kt"))
    }
}
