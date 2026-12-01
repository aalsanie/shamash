/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.facts.kotlin

internal object KotlinCallOwnerCompatibility {
    fun ownerFqn(callInfo: Any): String? {
        val symbol =
            listOfNotNull(
                invokeNoArg(callInfo, "singleFunctionCallOrNull"),
                invokeNoArg(callInfo, "singleConstructorCallOrNull"),
                invokeNoArg(callInfo, "singleCallOrNull"),
            ).asSequence()
                .mapNotNull { call -> extractSymbolReflectively(call) }
                .firstOrNull()
                ?: extractSymbolReflectively(callInfo)
                ?: return null
        return ownerFqnFromSymbol(symbol)
    }

    private fun invokeNoArg(
        receiver: Any,
        methodName: String,
    ): Any? =
        try {
            val m = receiver::class.java.methods.firstOrNull { it.name == methodName && it.parameterCount == 0 }
            m?.invoke(receiver)
        } catch (_: Throwable) {
            null
        }

    private fun extractSymbolReflectively(call: Any): Any? {
        try {
            val m = call::class.java.methods.firstOrNull { it.name == "getSymbol" && it.parameterCount == 0 }
            val v = m?.invoke(call)
            if (v != null) return v
        } catch (_: Throwable) {
        }

        try {
            val m = call::class.java.methods.firstOrNull { it.name == "getPartiallyAppliedSymbol" && it.parameterCount == 0 }
            val pas = m?.invoke(call) ?: return null
            val m2 = pas::class.java.methods.firstOrNull { it.name == "getSymbol" && it.parameterCount == 0 }
            val v = m2?.invoke(pas)
            if (v != null) return v
        } catch (_: Throwable) {
        }

        return null
    }

    private fun ownerFqnFromSymbol(symbol: Any): String? {
        try {
            val m = symbol::class.java.methods.firstOrNull { it.name == "getContainingClassId" && it.parameterCount == 0 }
            val classId = m?.invoke(symbol)
            classIdToFqn(classId)?.let { return it }
        } catch (_: Throwable) {
        }

        try {
            val m = symbol::class.java.methods.firstOrNull { it.name == "getCallableIdIfNonLocal" && it.parameterCount == 0 }
            val callableId = m?.invoke(symbol) ?: return null

            val m2 = callableId::class.java.methods.firstOrNull { it.name == "getClassId" && it.parameterCount == 0 }
            val classId = m2?.invoke(callableId)

            classIdToFqn(classId)?.let { return it }
        } catch (_: Throwable) {
        }

        try {
            val m = symbol::class.java.methods.firstOrNull { it.name == "getContainingDeclaration" && it.parameterCount == 0 }
            val decl = m?.invoke(symbol) ?: return null
            val m2 = decl::class.java.methods.firstOrNull { it.name == "getClassId" && it.parameterCount == 0 }
            val classId = m2?.invoke(decl)
            classIdToFqn(classId)?.let { return it }
        } catch (_: Throwable) {
        }

        return null
    }

    private fun classIdToFqn(classId: Any?): String? {
        if (classId == null) return null

        return try {
            val m1 = classId::class.java.methods.firstOrNull { it.name == "asSingleFqName" && it.parameterCount == 0 }
            val fqName = m1?.invoke(classId) ?: return null
            val m2 = fqName::class.java.methods.firstOrNull { it.name == "asString" && it.parameterCount == 0 }
            m2?.invoke(fqName) as? String
        } catch (_: Throwable) {
            null
        }
    }
}
