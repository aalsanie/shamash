/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.artifacts.baseline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BaselineEntriesTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val c = "c".repeat(64)
    private val d = "d".repeat(64)

    @Test
    fun anEntryWithoutAValueIsAcceptedOnlyWhenListed() {
        val entries = BaselineEntries(setOf(a, "$b:61"))

        assertTrue(entries.accepts(a))
        assertFalse(entries.accepts(c))
        assertFalse(entries.accepts(b), "a limit does not accept a finding without a value")
        assertFalse(entries.accepts("$a:61"), "an entry without a value does not accept a measured finding")
        assertFalse(BaselineEntries(emptySet()).accepts(a))
    }

    @Test
    fun aLimitIsAcceptedUpToItsValue() {
        val entries = BaselineEntries(setOf("$b:61", "$a:0.25", "$c:0"))

        for (value in listOf("61", "60", "0", "61.0", "6.1E1", "6.1e+1")) assertTrue(entries.accepts("$b:$value"), value)
        for (value in listOf("62", "61.5", "1E2", "611e-1")) assertFalse(entries.accepts("$b:$value"), value)
        assertTrue(entries.accepts("$a:0.2"))
        assertTrue(entries.accepts("$a:2.5E-1"))
        assertFalse(entries.accepts("$a:0.26"))
        assertTrue(entries.accepts("$c:0"))
        assertFalse(entries.accepts("$c:1"))
        for (invalid in listOf("$b:", "$b:x", "$b:-1", "$b:061", "$b:NaN", "$b:60:61")) {
            assertFalse(entries.accepts(invalid), invalid)
        }
    }

    @Test
    fun theHighestValueOfAFingerprintIsKept() {
        val entries = BaselineEntries(listOf("$b:5", "$b:61", "$b:7", a, a))

        assertEquals(setOf(a, "$b:61"), entries.toSet())
        assertTrue(entries.accepts("$b:61"))
        assertFalse(entries.accepts("$b:62"))
    }

    @Test
    fun anEntryWithAnInvalidValueMatchesOnlyItself() {
        val entries = BaselineEntries(setOf("x", "$b:many", "$c:"))

        assertTrue(entries.accepts("x"))
        assertTrue(entries.accepts("$b:many"))
        assertTrue(entries.accepts("$c:"))
        assertFalse(entries.accepts("$b:1"))
        assertFalse(entries.accepts(b))
        assertEquals(setOf("x", "$b:many", "$c:"), entries.toSet())
    }

    @Test
    fun retainKeepsWhatIsStillFoundAndLowersLimits() {
        val e = "e".repeat(64)
        val f = "f".repeat(64)
        val accepted = BaselineEntries(setOf(a, b, "$c:61", "$d:61", "$e:61", "$f:61"))
        val current = BaselineEntries(setOf(a, "$c:55", "$d:70", "$f:61", "${"0".repeat(64)}:3", "1".repeat(64)))

        assertEquals(setOf(a, "$c:55", "$d:61", "$f:61"), accepted.retain(current))
        assertEquals(emptySet(), accepted.retain(BaselineEntries(emptySet())))
        assertEquals(emptySet(), BaselineEntries(emptySet()).retain(current))
    }
}
