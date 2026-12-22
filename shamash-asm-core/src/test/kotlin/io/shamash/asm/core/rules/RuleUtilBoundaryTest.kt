/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.rules

import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.asm.core.config.schema.v1.model.Granularity
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleScope
import io.shamash.asm.core.engine.rules.RuleUtil
import io.shamash.asm.core.facts.model.ClassFact
import io.shamash.asm.core.facts.model.DependencyEdge
import io.shamash.asm.core.facts.model.DependencyKind
import io.shamash.asm.core.facts.model.OriginKind
import io.shamash.asm.core.facts.model.SourceLocation
import io.shamash.asm.core.facts.model.TypeRef
import io.shamash.asm.core.facts.query.FactIndex
import org.objectweb.asm.Opcodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RuleUtilBoundaryTest {
    @Test
    fun scopeUsesRoleAndPathIntersectionsWithExclusionPrecedence() {
        val owner = clazz("app/service/Owner", "build/classes/app/service/Owner.class")
        val base = RuleDef(" graph ", " noCycles ", listOf(" service ", " "), true, FindingSeverity.ERROR, null, emptyMap())
        assertEquals("graph.noCycles", RuleUtil.canonicalRuleId(base, " "))
        assertEquals("graph.noCycles.service", RuleUtil.canonicalRuleId(base, " service "))
        val scope =
            RuleScope(
                listOf(" service ", " "),
                listOf("excluded"),
                listOf(" ", "^app\\.service$"),
                listOf("^app\\.legacy"),
                listOf(" ", "**/Owner.class"),
                listOf("**/generated/**"),
            )
        val compiled = RuleUtil.compileScope(scope)
        val roles = mapOf(owner.fqName to "service")
        assertTrue(RuleUtil.ownerAllowed(owner, base, compiled, roles))
        assertFalse(RuleUtil.ownerAllowed(owner, base, compiled, emptyMap()))
        assertFalse(RuleUtil.roleAllowed(base, compiled, " "))
        assertFalse(RuleUtil.roleAllowed(base, compiled, "other"))
        assertFalse(RuleUtil.roleAllowed(base.copy(roles = null), compiled, "other"))
        assertFalse(RuleUtil.roleAllowed(base.copy(roles = null), compiled, null))
        assertTrue(
            RuleUtil.roleAllowed(
                base.copy(roles = null),
                RuleUtil.compileScope(scope.copy(includeRoles = listOf(" "))),
                null,
            ),
        )
        assertFalse(
            RuleUtil.roleAllowed(
                base.copy(roles = null),
                RuleUtil.compileScope(scope.copy(includeRoles = null)),
                "excluded",
            ),
        )
        assertFalse(RuleUtil.classInScope(owner, RuleUtil.compileScope(scope.copy(includePackages = listOf("^other$")))))
        assertFalse(RuleUtil.classInScope(owner, RuleUtil.compileScope(scope.copy(excludePackages = listOf("^app")))))
        assertFalse(RuleUtil.classInScope(owner, RuleUtil.compileScope(scope.copy(includeGlobs = listOf("**/Missing.class")))))
        assertFalse(RuleUtil.classInScope(owner, RuleUtil.compileScope(scope.copy(excludeGlobs = listOf("**/Owner.class")))))
        assertTrue(RuleUtil.classInScope(owner, RuleUtil.compileScope(scope.copy(includeGlobs = null))))
    }

    @Test
    fun sourceLocationsDistinguishDirectoryAndJarEntryPaths() {
        assertEquals("", RuleUtil.filePathOf(null))
        assertEquals(
            "build/classes/A.class",
            RuleUtil.filePathOf(
                SourceLocation(
                    OriginKind.DIR_CLASS,
                    "build\\classes\\A.class",
                ),
            ),
        )
        assertEquals("lib/a.jar", RuleUtil.filePathOf(SourceLocation(OriginKind.JAR_ENTRY, "lib/a.jar")))
        assertEquals(
            "lib/a.jar!/pkg/A.class",
            RuleUtil.filePathOf(SourceLocation(OriginKind.JAR_ENTRY, "other", "lib\\a.jar", "/pkg\\A.class")),
        )
    }

    @Test
    fun dependencyGraphPreservesSourceScopeDeduplicatesAndBucketsExternalTargets() {
        val a = clazz("app/service/A", "A.class")
        val b = clazz("app/service/B", "B.class")
        val c = clazz("data/repo/C", "C.class")
        val default = TypeRef.fromInternalName("External")
        val ext = TypeRef.fromInternalName("other/ext/External")
        val incoming = TypeRef.fromInternalName("outsider/Incoming")
        val facts =
            FactIndex.empty().copy(
                classes = listOf(a, b, c),
                edges =
                    listOf(
                        edge(a.type, b.type),
                        edge(a.type, c.type),
                        edge(a.type, c.type),
                        edge(b.type, c.type),
                        edge(a.type, ext),
                        edge(a.type, default),
                        edge(incoming, a.type),
                        edge(c.type, a.type),
                    ),
                classToRole = mapOf(a.fqName to "service", b.fqName to "service", c.fqName to "repository"),
            )
        val classGraph = RuleUtil.buildDependencyGraph(facts, Granularity.CLASS, true)
        assertEquals(setOf(b.fqName, c.fqName, "__external__:other.ext", "__external__"), classGraph.successors(a.fqName))
        assertEquals(6, classGraph.edgeCount)
        val packageGraph = RuleUtil.buildDependencyGraph(facts, Granularity.PACKAGE, false)
        assertEquals(setOf("data.repo"), packageGraph.successors("app.service"))
        assertEquals(2, packageGraph.edgeCount)
        val moduleGraph = RuleUtil.buildDependencyGraph(facts, Granularity.MODULE, true)
        assertEquals(setOf("data", "__external__:other", "__external__"), moduleGraph.successors("app"))
        assertEquals(4, moduleGraph.edgeCount)
        val scope = RuleUtil.compileScope(RuleScope(null, null, listOf("^app"), null, null, null))
        val filtered = RuleUtil.buildDependencyGraph(facts, Granularity.PACKAGE, false, scope)
        assertEquals(setOf("app.service"), filtered.nodes)
        assertEquals(0, filtered.edgeCount)
        val roleRule = RuleDef("graph", "noCycles", listOf("service"), true, FindingSeverity.ERROR, null, emptyMap())
        val roleGraph = RuleUtil.buildRoleGraph(facts, true, scope, roleRule)
        assertEquals(setOf("repository", "__external__"), roleGraph.successors("service"))
        assertEquals(2, roleGraph.edgeCount)
        val internalOnly = RuleUtil.buildRoleGraph(facts, false, scope)
        assertEquals(setOf("repository"), internalOnly.successors("service"))
        assertEquals(a, RuleUtil.fromClassOfEdge(facts, facts.edges.first()))
        assertNull(RuleUtil.toClassOfEdge(facts, edge(a.type, ext)))
    }

    @Test
    fun moduleGraphGroupsPackagesBelowTheSharedPackage() {
        val app = clazz("com/acme/shop/App", "App.class")
        val order = clazz("com/acme/shop/orders/domain/Order", "Order.class")
        val api = clazz("com/acme/shop/orders/api/Orders", "Orders.class")
        val invoice = clazz("com/acme/shop/billing/Invoice", "Invoice.class")
        val unscanned = TypeRef.fromInternalName("com/acme/shop/legacy/internal/Old")
        val library = TypeRef.fromInternalName("org/lib/util/Strings")
        val sibling = TypeRef.fromInternalName("com/acme/shopping/Cart")
        val facts =
            FactIndex.empty().copy(
                classes = listOf(app, order, api, invoice),
                edges =
                    listOf(
                        edge(app.type, order.type),
                        edge(api.type, order.type),
                        edge(order.type, invoice.type),
                        edge(invoice.type, unscanned),
                        edge(invoice.type, library),
                        edge(invoice.type, sibling),
                    ),
            )

        val graph = RuleUtil.buildDependencyGraph(facts, Granularity.MODULE, true)

        assertEquals(setOf("com.acme.shop.orders"), graph.successors("com.acme.shop"))
        assertEquals(setOf("com.acme.shop.billing"), graph.successors("com.acme.shop.orders"))
        assertEquals(
            setOf("__external__:com.acme.shop.legacy", "__external__:org", "__external__:com"),
            graph.successors("com.acme.shop.billing"),
        )
        assertEquals(5, graph.edgeCount)
        val internal = RuleUtil.buildDependencyGraph(facts, Granularity.MODULE, false)
        assertEquals(setOf("com.acme.shop", "com.acme.shop.orders", "com.acme.shop.billing"), internal.nodes)
        assertEquals(2, internal.edgeCount)
    }

    @Test
    fun moduleGraphUsesTheFirstSegmentWhenClassesShareNoPackage() {
        val main = clazz("Main", "Main.class")
        val strings = clazz("util/text/Strings", "Strings.class")
        val numbers = clazz("util/math/Numbers", "Numbers.class")
        val facts =
            FactIndex.empty().copy(
                classes = listOf(strings, main, numbers),
                edges = listOf(edge(main.type, strings.type), edge(strings.type, numbers.type)),
            )

        val graph = RuleUtil.buildDependencyGraph(facts, Granularity.MODULE, false)

        assertEquals(setOf("", "util"), graph.nodes)
        assertEquals(setOf("util"), graph.successors(""))
        assertEquals(1, graph.edgeCount)

        val single = FactIndex.empty().copy(classes = listOf(clazz("com/acme/tool/Main", "Main.class")))
        assertEquals(setOf("com.acme.tool"), RuleUtil.buildDependencyGraph(single, Granularity.MODULE, true).nodes)
        assertTrue(RuleUtil.buildDependencyGraph(FactIndex.empty(), Granularity.MODULE, true).nodes.isEmpty())
    }

    private fun clazz(
        name: String,
        path: String,
    ): ClassFact =
        ClassFact(
            TypeRef.fromInternalName(name),
            Opcodes.ACC_PUBLIC,
            null,
            emptySet(),
            emptySet(),
            false,
            SourceLocation(OriginKind.DIR_CLASS, path),
        )

    private fun edge(
        from: TypeRef,
        to: TypeRef,
    ): DependencyEdge = DependencyEdge(from, to, DependencyKind.METHOD_CALL, SourceLocation(OriginKind.DIR_CLASS, "A.class"))
}
