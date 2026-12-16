/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.source

import kotlin.test.Test
import kotlin.test.assertFailsWith

class SourceRelationshipAccumulatorProfileTest {
    @Test
    fun `each nonpositive resource limit is rejected independently`() {
        for (invalid in listOf(0, -1)) {
            assertFailsWith<IllegalArgumentException> {
                SourceRelationshipAccumulator(SourceAnalysisProfile(maxFiles = invalid))
            }
            assertFailsWith<IllegalArgumentException> {
                SourceRelationshipAccumulator(SourceAnalysisProfile(maxRelationships = invalid))
            }
            assertFailsWith<IllegalArgumentException> {
                SourceRelationshipAccumulator(SourceAnalysisProfile(maxWitnesses = invalid))
            }
        }
    }
}
