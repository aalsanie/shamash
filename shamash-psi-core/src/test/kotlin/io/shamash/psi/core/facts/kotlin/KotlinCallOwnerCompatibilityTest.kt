/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.facts.kotlin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KotlinCallOwnerCompatibilityTest {
    @Test
    fun selectsFirstUsableCallShapeAndResolvesDirectSymbol() {
        val first = DirectCall(ContainingClass(ClassId(FqName("demo.First"))))
        val second = DirectCall(ContainingClass(ClassId(FqName("demo.Second"))))
        assertEquals("demo.First", KotlinCallOwnerCompatibility.ownerFqn(CallInfo(first, second, second)))
        assertEquals("demo.Second", KotlinCallOwnerCompatibility.ownerFqn(CallInfo(Any(), second, first)))
        assertEquals("demo.First", KotlinCallOwnerCompatibility.ownerFqn(CallInfo(null, null, first)))
        assertEquals("demo.First", KotlinCallOwnerCompatibility.ownerFqn(first))
        assertEquals("demo.First", KotlinCallOwnerCompatibility.ownerFqn(ThrowingFunctionCall(first)))
        assertEquals("demo.First", KotlinCallOwnerCompatibility.ownerFqn(OverloadedFunctionCall(first)))
    }

    @Test
    fun handlesPartiallyAppliedSymbolsAndCallableOrDeclarationOwners() {
        val classId = ClassId(FqName("demo.Owner"))
        val callable = CallableOwner(OwnerId(classId), null)
        val declaration = CallableOwner(OwnerId(null), OwnerId(classId))
        assertEquals("demo.Owner", KotlinCallOwnerCompatibility.ownerFqn(PartialCall(DirectCall(callable))))
        assertEquals("demo.Owner", KotlinCallOwnerCompatibility.ownerFqn(DirectCall(declaration)))
        assertEquals("demo.Owner", KotlinCallOwnerCompatibility.ownerFqn(ThrowingDirectCall(DirectCall(declaration))))
        assertEquals("demo.Owner", KotlinCallOwnerCompatibility.ownerFqn(DirectCall(ThrowingContainingClass(OwnerId(classId)))))
        assertEquals("demo.Owner", KotlinCallOwnerCompatibility.ownerFqn(DirectCall(ThrowingCallableId(OwnerId(classId)))))
    }

    @Test
    fun missingOrIncompatibleSymbolsNeverInventAnOwner() {
        val cases =
            listOf(
                Any(),
                CallInfo(null, null, null),
                DirectCall(null),
                PartialCall(null),
                PartialCall(Any()),
                PartialCall(DirectCall(null)),
                ThrowingPartialCall(),
                DirectCall(Any()),
                DirectCall(ContainingClass(null)),
                DirectCall(ContainingClass(Any())),
                DirectCall(ContainingClass(ClassId(null))),
                DirectCall(ContainingClass(ClassId(Any()))),
                DirectCall(ContainingClass(ClassId(FqName(1)))),
                DirectCall(ContainingClass(ThrowingClassId())),
                DirectCall(CallableOwner(null, null)),
                DirectCall(CallableOwner(OwnerId(null), null)),
                DirectCall(CallableOwner(Any(), Any())),
                DirectCall(CallableOwner(OwnerId(null), OwnerId(null))),
                DirectCall(ThrowingDeclaration()),
                DirectCall(OverloadedOwner()),
                PartialCall(OverloadedSymbol()),
            )
        for (candidate in cases) {
            assertNull(KotlinCallOwnerCompatibility.ownerFqn(candidate), candidate.javaClass.name)
        }
    }

    @Test
    fun declarationFallbackWorksWithoutCallableClassMetadata() {
        val symbol = CallableOwner(OwnerId(null), OwnerId(ClassId(FqName("demo.Declaration"))))
        assertEquals("demo.Declaration", KotlinCallOwnerCompatibility.ownerFqn(DirectCall(symbol)))
        assertNull(KotlinCallOwnerCompatibility.ownerFqn(DirectCall(CallableOwner(OwnerId(null), Any()))))
        assertNull(KotlinCallOwnerCompatibility.ownerFqn(DirectCall(CallableOwner(OwnerId(null), OwnerId(ClassId(null))))))
    }

    @Test
    fun analysisResolverUsesInstanceBridgeWhenPresentAndDoesNotInventMissingCalls() {
        val method =
            KotlinAnalysisCallOwnerResolver::class.java
                .getDeclaredMethod(
                    "resolveCallCompat",
                    org.jetbrains.kotlin.psi.KtElement::class.java,
                ).apply { isAccessible = true }
        val expected = Any()

        fun bridge(
            type: Class<*>,
            action: () -> Any?,
        ): org.jetbrains.kotlin.psi.KtElement =
            java.lang.reflect.Proxy.newProxyInstance(
                type.classLoader,
                arrayOf(org.jetbrains.kotlin.psi.KtElement::class.java, type),
            ) { _, called, _ ->
                if (called.name == "resolveCall") action() else null
            } as org.jetbrains.kotlin.psi.KtElement
        assertEquals(expected, method.invoke(KotlinAnalysisCallOwnerResolver, bridge(InstanceBridge::class.java) { expected }))
        assertNull(method.invoke(KotlinAnalysisCallOwnerResolver, bridge(InstanceBridge::class.java) { null }))
        assertNull(method.invoke(KotlinAnalysisCallOwnerResolver, bridge(InstanceBridge::class.java) { error("Unavailable bridge") }))
        assertNull(method.invoke(KotlinAnalysisCallOwnerResolver, bridge(OverloadedBridge::class.java) { error("Wrong arity") }))
    }

    interface InstanceBridge {
        fun resolveCall(): Any?
    }

    interface OverloadedBridge {
        fun resolveCall(index: Int): Any?
    }

    class CallInfo(
        private val function: Any?,
        private val constructor: Any?,
        private val call: Any?,
    ) {
        fun singleFunctionCallOrNull(): Any? = function

        fun singleConstructorCallOrNull(): Any? = constructor

        fun singleCallOrNull(): Any? = call
    }

    class DirectCall(
        private val symbol: Any?,
    ) {
        fun getSymbol(): Any? = symbol
    }

    class PartialCall(
        private val partial: Any?,
    ) {
        fun getPartiallyAppliedSymbol(): Any? = partial
    }

    class ContainingClass(
        private val classId: Any?,
    ) {
        fun getContainingClassId(): Any? = classId
    }

    class ClassId(
        private val fqName: Any?,
    ) {
        fun asSingleFqName(): Any? = fqName
    }

    class FqName(
        private val value: Any?,
    ) {
        fun asString(): Any? = value
    }

    class OwnerId(
        private val classId: Any?,
    ) {
        fun getClassId(): Any? = classId
    }

    class CallableOwner(
        private val callable: Any?,
        private val declaration: Any?,
    ) {
        fun getCallableIdIfNonLocal(): Any? = callable

        fun getContainingDeclaration(): Any? = declaration
    }

    class ThrowingFunctionCall(
        private val call: Any,
    ) {
        fun singleFunctionCallOrNull(): Any = error("Unavailable function API")

        fun singleConstructorCallOrNull(): Any = call
    }

    class OverloadedFunctionCall(
        private val call: Any,
    ) {
        fun singleFunctionCallOrNull(index: Int): Int = index

        fun singleCallOrNull(): Any = call
    }

    class ThrowingDirectCall(
        private val partial: Any,
    ) {
        fun getSymbol(): Any = error("Unavailable symbol API")

        fun getPartiallyAppliedSymbol(): Any = partial
    }

    class ThrowingContainingClass(
        private val callable: Any,
    ) {
        fun getContainingClassId(): Any = error("Unavailable class API")

        fun getCallableIdIfNonLocal(): Any = callable
    }

    class ThrowingCallableId(
        private val declaration: Any,
    ) {
        fun getCallableIdIfNonLocal(): Any = error("Unavailable callable API")

        fun getContainingDeclaration(): Any = declaration
    }

    class ThrowingClassId {
        fun asSingleFqName(): Any = error("Unavailable name API")
    }

    class ThrowingPartialCall {
        fun getPartiallyAppliedSymbol(): Any = error("Unavailable partial API")
    }

    class ThrowingDeclaration {
        fun getCallableIdIfNonLocal(): Any = OwnerId(null)

        fun getContainingDeclaration(): Any = error("Unavailable declaration API")
    }

    class OverloadedOwner {
        fun getContainingClassId(index: Int): Int = index
    }

    class OverloadedSymbol {
        fun getSymbol(index: Int): Int = index
    }
}
