/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.facts.kotlin

import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtPsiUtil

/** Fallback to Kotlin Analysis API when UAST cannot resolve a call's owning class. */
object KotlinAnalysisCallOwnerResolver {
    fun resolveOwnerClassFqn(expr: KtExpression): String? {
        ProgressManager.checkCanceled()

        val callExpr = unwrapToCallExpression(expr) ?: return null

        return try {
            analyze(callExpr) {
                val callInfo = resolveCallCompat(callExpr) ?: return@analyze null

                KotlinCallOwnerCompatibility.ownerFqn(callInfo)
            }
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private fun unwrapToCallExpression(expr: KtExpression): KtCallExpression? {
        val unwrapped = KtPsiUtil.deparenthesize(expr) ?: expr
        val direct = unwrapped as? KtCallExpression
        if (direct != null) return direct

        return unwrapped.lastChild as? KtCallExpression
    }

    /**
     * resolveCall() is an Analysis API extension available inside analyze { }.
     * We call it reflectively so we don't couple to signature/package churn.
     */
    private fun resolveCallCompat(ktElement: KtElement): Any? {
        // In some baselines, resolveCall is bridged as an instance method.
        try {
            val m = ktElement::class.java.methods.firstOrNull { it.name == "resolveCall" && it.parameterCount == 0 }
            if (m != null) return m.invoke(ktElement)
        } catch (_: Throwable) {
        }

        return tryInvokeStaticResolveCall(ktElement)
    }

    private fun tryInvokeStaticResolveCall(ktElement: KtElement): Any? {
        val candidates =
            listOf(
                "org.jetbrains.kotlin.analysis.api.resolution.KtResolveCallKt",
                "org.jetbrains.kotlin.analysis.api.resolution.ResolveCallKt",
            )

        for (fqcn in candidates) {
            try {
                val cls = Class.forName(fqcn)
                val m = cls.methods.firstOrNull { it.name == "resolveCall" && it.parameterCount == 1 }
                if (m != null) return m.invoke(null, ktElement)
            } catch (_: Throwable) {
            }
        }
        return null
    }
}
