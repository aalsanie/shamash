/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.engine.rules

import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.util.PathNormalizer
import io.shamash.artifacts.util.glob.GlobMatcher
import io.shamash.asm.core.config.schema.v1.model.Granularity
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleScope
import io.shamash.asm.core.facts.model.ClassFact
import io.shamash.asm.core.facts.model.DependencyEdge
import io.shamash.asm.core.facts.model.OriginKind
import io.shamash.asm.core.facts.model.SourceLocation
import io.shamash.asm.core.facts.model.TypeRef
import io.shamash.asm.core.facts.query.FactIndex
import java.util.ArrayDeque
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import java.util.TreeMap
import java.util.TreeSet

internal object RuleUtil {
    fun canonicalRuleId(
        rule: RuleDef,
        role: String? = null,
    ): String {
        val t = rule.type.trim()
        val n = rule.name.trim()
        val r = role?.trim()?.takeIf { it.isNotEmpty() }
        return if (r == null) "$t.$n" else "$t.$n.$r"
    }

    data class CompiledScope(
        val includeRoles: Set<String>?,
        val excludeRoles: Set<String>?,
        val includePackages: List<Regex>,
        val excludePackages: List<Regex>,
        val includeGlobs: List<String>,
        val excludeGlobs: List<String>,
    )

    fun compileScope(scope: RuleScope?): CompiledScope {
        if (scope == null) {
            return CompiledScope(
                includeRoles = null,
                excludeRoles = null,
                includePackages = emptyList(),
                excludePackages = emptyList(),
                includeGlobs = emptyList(),
                excludeGlobs = emptyList(),
            )
        }

        fun roleSet(xs: List<String>?): Set<String>? =
            xs?.mapNotNull { it.trim().takeIf(String::isNotEmpty) }?.toSet()?.takeIf { it.isNotEmpty() }

        fun rxList(xs: List<String>?): List<Regex> =
            xs?.mapNotNull { it.trim().takeIf(String::isNotEmpty) }?.map { Regex(it) } ?: emptyList()

        fun globList(xs: List<String>?): List<String> = xs?.mapNotNull { it.trim().takeIf(String::isNotEmpty) } ?: emptyList()

        return CompiledScope(
            includeRoles = roleSet(scope.includeRoles),
            excludeRoles = roleSet(scope.excludeRoles),
            includePackages = rxList(scope.includePackages),
            excludePackages = rxList(scope.excludePackages),
            includeGlobs = globList(scope.includeGlobs),
            excludeGlobs = globList(scope.excludeGlobs),
        )
    }

    fun roleAllowed(
        rule: RuleDef,
        scope: CompiledScope,
        roleId: String?,
    ): Boolean {
        val r = roleId?.trim()?.takeIf { it.isNotEmpty() }

        rule.roles?.let { allowed ->
            val set = allowed.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toSet()
            if (r == null || r !in set) return false
        }

        scope.includeRoles?.let { inc ->
            if (r == null || r !in inc) return false
        }
        scope.excludeRoles?.let { exc ->
            if (r != null && r in exc) return false
        }

        return true
    }

    fun ownerAllowed(
        owner: ClassFact,
        rule: RuleDef,
        scope: CompiledScope,
        classToRole: Map<String, String>,
    ): Boolean = classInScope(owner, scope) && roleAllowed(rule, scope, classToRole[owner.fqName])

    /** Checks package regexes and path globs. Call [roleAllowed] separately for role filtering. */
    fun classInScope(
        c: ClassFact,
        scope: CompiledScope,
    ): Boolean {
        val pkg = c.packageName
        if (scope.includePackages.isNotEmpty() && scope.includePackages.none { it.containsMatchIn(pkg) }) return false
        if (scope.excludePackages.isNotEmpty() && scope.excludePackages.any { it.containsMatchIn(pkg) }) return false

        if (scope.includeGlobs.isNotEmpty() || scope.excludeGlobs.isNotEmpty()) {
            val fp = GlobMatcher.normalizePath(filePathOf(c.location))
            if (scope.includeGlobs.isNotEmpty() && scope.includeGlobs.none { GlobMatcher.matches(it, fp) }) return false
            if (scope.excludeGlobs.isNotEmpty() && scope.excludeGlobs.any { GlobMatcher.matches(it, fp) }) return false
        }

        return true
    }

    /**
     * Stable file path string for findings.
     * - DIR_CLASS: normalized class file path
     * - JAR_ENTRY: normalized jar path + "!/<entry>"
     */
    fun filePathOf(location: SourceLocation?): String {
        if (location == null) return ""
        val loc = location.normalized()

        return when (loc.originKind) {
            OriginKind.DIR_CLASS -> {
                PathNormalizer.normalize(loc.originPath)
            }

            OriginKind.JAR_ENTRY -> {
                val jar = loc.containerPath ?: loc.originPath
                val entry = loc.entryPath ?: ""
                val jarN = PathNormalizer.normalize(jar)
                val entryN = entry.replace('\\', '/').trimStart('/')
                if (entryN.isEmpty()) jarN else "$jarN!/$entryN"
            }
        }
    }

    data class DirectedGraph(
        val nodes: Set<String>,
        val outgoing: Map<String, Set<String>>,
        val edgeCount: Int,
    ) {
        fun successors(node: String): Set<String> = outgoing[node] ?: emptySet()
    }

    const val EXTERNAL_PREFIX = "__external__"

    /**
     * Edges originate at included project nodes; scope filters apply to the source class.
     * External targets are dropped or grouped under `__external__` buckets.
     * A MODULE node is a package below the configured root or the inferred common package.
     */
    fun buildDependencyGraph(
        facts: FactIndex,
        granularity: Granularity,
        includeExternalBuckets: Boolean,
        scope: CompiledScope? = null,
        rule: RuleDef? = null,
        moduleRoot: String? = null,
    ): DirectedGraph {
        val filterSources = scope != null || rule != null
        val effectiveScope = scope ?: compileScope(rule?.scope)
        val selectedClasses =
            if (filterSources) {
                facts.classes.filter { c ->
                    if (rule == null) classInScope(c, effectiveScope) else ownerAllowed(c, rule, effectiveScope, facts.classToRole)
                }
            } else {
                facts.classes
            }
        val selectedClassNames =
            if (filterSources) selectedClasses.mapTo(HashSet(selectedClasses.size)) { it.fqName } else null
        val nodeIds = NodeIds(granularity, facts, moduleRoot)

        val includedProjectNodes = LinkedHashSet<String>()
        for (c in selectedClasses) {
            includedProjectNodes += nodeIds.of(c.type)
        }

        val outgoing = LinkedHashMap<String, LinkedHashSet<String>>()
        var edges = 0

        fun addEdge(
            from: String,
            to: String,
        ) {
            if (from == to) return
            val s = outgoing.getOrPut(from) { LinkedHashSet() }
            if (s.add(to)) edges++
        }

        for (e in facts.edges) {
            val fromNode = nodeIds.of(e.from)
            val toNode = nodeIds.of(e.to)

            if (selectedClassNames != null && e.from.fqName !in selectedClassNames) continue

            val fromInProject = fromNode in includedProjectNodes
            val toInProject = toNode in includedProjectNodes

            if (!fromInProject) {
                continue
            }

            if (toInProject) {
                addEdge(fromNode, toNode)
                continue
            }

            if (!includeExternalBuckets) {
                continue
            }

            addEdge(fromNode, nodeIds.externalBucket(e.to))
        }

        val nodes = LinkedHashSet<String>()
        nodes.addAll(includedProjectNodes)
        nodes.addAll(outgoing.keys)
        for (targets in outgoing.values) nodes.addAll(targets)

        val frozenOutgoing: Map<String, Set<String>> = outgoing.mapValues { (_, v) -> v.toSet() }

        return DirectedGraph(nodes = nodes.toSet(), outgoing = frozenOutgoing, edgeCount = edges)
    }

    /**
     * For each dependency between two nodes, the first class by name that creates it.
     * The sources are the classes the rule applies to, as in [buildDependencyGraph] for the same [scope] and [rule].
     */
    fun edgeOwners(
        facts: FactIndex,
        granularity: Granularity,
        scope: CompiledScope,
        rule: RuleDef,
        moduleRoot: String? = null,
    ): Map<Pair<String, String>, ClassFact> {
        val nodeIds = NodeIds(granularity, facts, moduleRoot)
        val sources = facts.classes.filter { ownerAllowed(it, rule, scope, facts.classToRole) }.associateBy { it.fqName }
        val owners = HashMap<Pair<String, String>, ClassFact>()
        for (e in facts.edges) {
            val source = sources[e.from.fqName] ?: continue
            val dependency = nodeIds.of(e.from) to nodeIds.of(e.to)
            val current = owners[dependency]
            if (current == null || source.fqName < current.fqName) owners[dependency] = source
        }
        return owners
    }

    /**
     * Dependencies between classes of different roles: role pair, then source class, then the classes it uses, all by name.
     * A source is a class the rule applies to. A class without a role takes no part.
     */
    fun roleDependencies(
        facts: FactIndex,
        rule: RuleDef,
        scope: CompiledScope,
    ): Map<Pair<String, String>, Map<String, Set<String>>> {
        val sources = facts.classes.filter { ownerAllowed(it, rule, scope, facts.classToRole) }.mapTo(HashSet()) { it.fqName }
        val dependencies = HashMap<Pair<String, String>, TreeMap<String, TreeSet<String>>>()
        for (e in facts.edges) {
            val from = e.from.fqName
            val fromRole = facts.classToRole[from] ?: continue
            val toRole = facts.classToRole[e.to.fqName] ?: continue
            if (fromRole == toRole || from !in sources) continue
            dependencies.getOrPut(fromRole to toRole) { TreeMap() }.getOrPut(from) { TreeSet() }.add(e.to.fqName)
        }
        return dependencies
    }

    /**
     * One finding per dependency of [dependencies], attached to the class that depends on the other.
     * [violation] is a full sentence; the message adds the two classes.
     */
    fun dependencyFindings(
        classes: Map<String, ClassFact>,
        rule: RuleDef,
        violation: String,
        dependencies: Map<String, Set<String>>,
        details: Map<String, String>,
    ): List<Finding> =
        dependencies.flatMap { (source, targets) ->
            val owner = classes.getValue(source)
            targets.map { target ->
                Finding(
                    ruleId = canonicalRuleId(rule),
                    message = "$violation $source depends on $target.",
                    filePath = filePathOf(owner.location),
                    severity = rule.severity,
                    classFqn = owner.fqName,
                    memberName = null,
                    data = details + ("dependency" to target),
                )
            }
        }

    /**
     * One finding per node whose count exceeds [max], largest count first.
     * Each is attached to the first class by name that the rule applies to and that belongs to the node.
     * A node without such a class, like an external bucket, uses the first one that depends on it.
     */
    fun nodeLimitFindings(
        facts: FactIndex,
        rule: RuleDef,
        scope: CompiledScope,
        granularity: Granularity,
        metric: String,
        counts: Map<String, Int>,
        max: Int,
        details: Map<String, String>,
    ): List<Finding> {
        val violators = counts.filterValues { it > max }
        if (violators.isEmpty()) return emptyList()

        val nodeIds = NodeIds(granularity, facts)
        val candidates = facts.classes.filter { ownerAllowed(it, rule, scope, facts.classToRole) }
        val owners = HashMap<String, ClassFact>()

        fun offer(
            node: String,
            candidate: ClassFact,
        ) {
            val current = owners[node]
            if (current == null || candidate.fqName < current.fqName) owners[node] = candidate
        }

        val projectNodes = HashSet<String>()
        for (c in candidates) {
            val node = nodeIds.of(c.type)
            projectNodes += node
            if (node in violators) offer(node, c)
        }
        val unowned = violators.keys - owners.keys
        if (unowned.isNotEmpty()) {
            val byName = candidates.associateBy { it.fqName }
            for (e in facts.edges) {
                if (nodeIds.of(e.to) in projectNodes) continue
                val bucket = nodeIds.externalBucket(e.to)
                if (bucket in unowned) byName[e.from.fqName]?.let { offer(bucket, it) }
            }
        }

        return violators.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { (node, count) ->
                val owner = owners.getValue(node)
                Finding(
                    ruleId = canonicalRuleId(rule),
                    message = "$metric ($count) exceeds max ($max) for ${describeNode(node, granularity)}.",
                    filePath = filePathOf(owner.location),
                    severity = rule.severity,
                    classFqn = owner.fqName,
                    memberName = null,
                    data = details + mapOf("node" to node, "count" to count.toString(), "max" to max.toString()),
                )
            }
    }

    private fun describeNode(
        node: String,
        granularity: Granularity,
    ): String {
        if (node != EXTERNAL_PREFIX && !node.startsWith("$EXTERNAL_PREFIX:")) {
            return "${granularity.name.lowercase()} '${node.ifEmpty { "<default>" }}'"
        }
        val kind = if (granularity == Granularity.MODULE) "module" else "package"
        return "$kind '${node.substringAfter(':', "").ifEmpty { "<default>" }}' outside the scanned classes"
    }

    private class NodeIds(
        private val granularity: Granularity,
        facts: FactIndex,
        moduleRoot: String? = null,
    ) {
        private val sharedPackage = if (granularity == Granularity.MODULE) moduleRoot ?: sharedPackageOf(facts.classes) else ""

        fun of(t: TypeRef): String =
            when (granularity) {
                Granularity.CLASS -> t.fqName
                Granularity.PACKAGE -> t.packageName
                Granularity.MODULE -> moduleOf(t.packageName)
            }

        fun externalBucket(t: TypeRef): String {
            val pkg = (if (granularity == Granularity.MODULE) moduleOf(t.packageName) else t.packageName).trim()
            return if (pkg.isEmpty()) EXTERNAL_PREFIX else "$EXTERNAL_PREFIX:$pkg"
        }

        // Packages outside the shared package, and all packages when the classes share none, fall back to the first segment.
        private fun moduleOf(pkg: String): String {
            val p = pkg.trim()
            if (sharedPackage.isEmpty() || (p != sharedPackage && !p.startsWith("$sharedPackage."))) return p.substringBefore('.')
            val end = p.indexOf('.', sharedPackage.length + 1)
            return if (end < 0) p else p.substring(0, end)
        }

        private fun sharedPackageOf(classes: List<ClassFact>): String {
            val packages = classes.mapTo(HashSet()) { it.packageName.trim() }
            var shared = packages.firstOrNull() ?: return ""
            for (p in packages) {
                while (shared.isNotEmpty() && p != shared && !p.startsWith("$shared.")) {
                    shared = shared.substringBeforeLast('.', "")
                }
            }
            return shared
        }
    }

    /** Tarjan SCC traversal with sorted nodes/successors; components are ordered by smallest node. */
    fun stronglyConnectedComponents(g: DirectedGraph): List<Set<String>> {
        data class Frame(
            val node: String,
            val successors: Iterator<String>,
        )

        val nodes = g.nodes.sorted()
        val index = HashMap<String, Int>(nodes.size)
        val lowlink = HashMap<String, Int>(nodes.size)
        val onStack = HashSet<String>(nodes.size)
        val stack = ArrayDeque<String>()
        val frames = ArrayDeque<Frame>()
        val components = ArrayList<Set<String>>()
        var nextIndex = 0

        fun enter(node: String) {
            index[node] = nextIndex
            lowlink[node] = nextIndex++
            stack.push(node)
            onStack.add(node)
            frames.addLast(Frame(node, g.successors(node).sorted().iterator()))
        }

        for (node in nodes) {
            if (node in index) continue
            enter(node)
            while (frames.isNotEmpty()) {
                val frame = frames.peekLast()
                if (frame.successors.hasNext()) {
                    val next = frame.successors.next()
                    if (next !in index) {
                        enter(next)
                    } else if (next in onStack) {
                        lowlink[frame.node] = minOf(lowlink.getValue(frame.node), index.getValue(next))
                    }
                } else {
                    frames.removeLast()
                    if (lowlink.getValue(frame.node) == index.getValue(frame.node)) {
                        val component = LinkedHashSet<String>()
                        do {
                            val member = stack.pop()
                            onStack.remove(member)
                            component.add(member)
                        } while (member != frame.node)
                        components.add(component)
                    }
                    if (frames.isNotEmpty()) {
                        val parent = frames.peekLast().node
                        lowlink[parent] = minOf(lowlink.getValue(parent), lowlink.getValue(frame.node))
                    }
                }
            }
        }

        return components.sortedBy { it.minOrNull().orEmpty() }
    }

    fun cyclicComponents(g: DirectedGraph): List<Set<String>> {
        val sccs = stronglyConnectedComponents(g)
        return sccs.filter { comp ->
            when {
                comp.size > 1 -> {
                    true
                }

                comp.size == 1 -> {
                    val n = comp.first()
                    n in g.successors(n)
                }

                else -> {
                    false
                }
            }
        }
    }

    /**
     * A dependency inside a cyclic component. [path] holds the first nodes of the shortest cycle that starts with it,
     * and [length] the size of that cycle. In a component too large to search, [path] is the dependency and [length] is null.
     */
    data class CyclicDependency(
        val from: String,
        val to: String,
        val path: List<String>,
        val length: Int?,
    )

    /**
     * Every dependency inside a cyclic component, by source and then target, with at most [maxPathNodes] nodes of its cycle.
     * The cycles of a component are found with one breadth-first search per node over its reversed dependencies.
     * That costs the node count times the size of the component, so a component above [searchBudget] is not searched.
     */
    fun cyclicDependencies(
        g: DirectedGraph,
        maxPathNodes: Int,
        searchBudget: Long = CYCLE_SEARCH_BUDGET,
    ): List<CyclicDependency> {
        val out = ArrayList<CyclicDependency>()
        for (component in cyclicComponents(g)) {
            val nodes = component.sorted()
            val indexOf = HashMap<String, Int>(nodes.size * 2)
            nodes.forEachIndexed { i, node -> indexOf[node] = i }
            val successors =
                Array(nodes.size) { i ->
                    g
                        .successors(nodes[i])
                        .mapNotNull(indexOf::get)
                        .sorted()
                        .toIntArray()
                }
            val dependencyCount = successors.sumOf { it.size.toLong() }
            if (nodes.size * (nodes.size + dependencyCount) > searchBudget) {
                for (from in nodes.indices) {
                    for (to in successors[from]) {
                        val alone = from == to
                        val path = if (alone) listOf(nodes[from]) else listOf(nodes[from], nodes[to])
                        out.add(CyclicDependency(nodes[from], nodes[to], path, if (alone) 1 else null))
                    }
                }
                continue
            }

            val predecessors = reversed(successors)
            val distance = IntArray(nodes.size)
            val towards = IntArray(nodes.size)
            val queue = IntArray(nodes.size)
            for (from in nodes.indices) {
                distance.fill(-1)
                distance[from] = 0
                queue[0] = from
                var head = 0
                var tail = 1
                while (head < tail) {
                    val node = queue[head++]
                    for (predecessor in predecessors[node]) {
                        if (distance[predecessor] >= 0) continue
                        distance[predecessor] = distance[node] + 1
                        towards[predecessor] = node
                        queue[tail++] = predecessor
                    }
                }
                for (to in successors[from]) {
                    val path = ArrayList<String>()
                    path.add(nodes[from])
                    var node = to
                    while (node != from && path.size < maxPathNodes) {
                        path.add(nodes[node])
                        node = towards[node]
                    }
                    out.add(CyclicDependency(nodes[from], nodes[to], path, distance[to] + 1))
                }
            }
        }
        return out
    }

    private fun reversed(successors: Array<IntArray>): Array<IntArray> {
        val remaining = IntArray(successors.size)
        for (targets in successors) {
            for (target in targets) remaining[target]++
        }
        val predecessors = Array(successors.size) { IntArray(remaining[it]) }
        for (node in successors.indices.reversed()) {
            for (target in successors[node]) predecessors[target][--remaining[target]] = node
        }
        return predecessors
    }

    private const val CYCLE_SEARCH_BUDGET = 100_000_000L

    /**
     * Samples DFS back-edge cycles, bounded by [maxCycles] and [maxCycleNodes].
     * Only complete, closed paths are returned; cycles exceeding the length bound are omitted.
     */
    internal fun <N> representativeCyclesBounded(
        nodes: Iterable<N>,
        outgoing: (N) -> Iterable<N>,
        maxCycles: Int = 3,
        maxCycleNodes: Int = 120,
    ): List<List<N>> {
        if (maxCycles <= 0 || maxCycleNodes < 2) return emptyList()

        data class Frame<N>(
            val node: N,
            val successors: Iterator<N>,
        )

        val state = HashMap<N, Int>()
        val indexInPath = HashMap<N, Int>()
        val path = ArrayList<N>()
        val frames = ArrayDeque<Frame<N>>()
        val cycles = ArrayList<List<N>>(minOf(maxCycles, 8))

        fun enter(node: N) {
            state[node] = 1
            indexInPath[node] = path.size
            path.add(node)
            frames.addLast(Frame(node, outgoing(node).iterator()))
        }

        for (node in nodes) {
            if (cycles.size >= maxCycles) break
            if (node in state) continue
            enter(node)
            while (frames.isNotEmpty() && cycles.size < maxCycles) {
                val frame = frames.peekLast()
                if (frame.successors.hasNext()) {
                    val next = frame.successors.next()
                    when (state[next] ?: 0) {
                        0 -> {
                            enter(next)
                        }

                        1 -> {
                            val start = indexInPath.getValue(next)
                            val length = path.size - start + 1
                            if (length <= maxCycleNodes) {
                                val cycle = ArrayList<N>(length)
                                for (i in start until path.size) cycle.add(path[i])
                                cycle.add(next)
                                cycles.add(cycle)
                            }
                        }
                    }
                } else {
                    frames.removeLast()
                    val last = path.removeAt(path.lastIndex)
                    indexInPath.remove(last)
                    state[last] = 2
                }
            }
        }

        return cycles
    }

    /**
     * Returns all reachable nodes from [start], excluding [start] itself.
     * Deterministic: visits successors in sorted order.
     */
    fun reachable(
        g: DirectedGraph,
        start: String,
    ): Set<String> {
        if (start !in g.nodes) return emptySet()

        val seen = LinkedHashSet<String>()
        val q = ArrayDeque<String>()
        q.add(start)

        while (q.isNotEmpty()) {
            val v = q.removeFirst()
            for (w in g.successors(v).toList().sorted()) {
                if (w == start) continue
                if (seen.add(w)) q.add(w)
            }
        }
        return seen.toSet()
    }

    fun fanOut(g: DirectedGraph): Map<String, Int> = g.nodes.associateWith { n -> g.successors(n).size }

    fun fanIn(g: DirectedGraph): Map<String, Int> {
        val counts = LinkedHashMap<String, Int>()
        for (n in g.nodes) counts[n] = 0
        for ((from, tos) in g.outgoing) {
            for (to in tos) {
                counts[to] = (counts[to] ?: 0) + 1
            }
        }
        return counts
    }

    /**
     * Dependency density = E / (N*(N-1)) for directed graphs without self edges.
     * Returns 0.0 when N < 2.
     */
    fun dependencyDensity(g: DirectedGraph): Double {
        val n = g.nodes.size
        if (n < 2) return 0.0
        val denom = n.toDouble() * (n - 1).toDouble()
        return g.edgeCount.toDouble() / denom
    }

    /**
     * Edges originate at assigned project roles; scope filters apply to the source class.
     * Unassigned targets are dropped or grouped as `__external__`.
     */
    fun buildRoleGraph(
        facts: FactIndex,
        includeExternal: Boolean,
        scope: CompiledScope? = null,
    ): DirectedGraph = buildRoleGraphInternal(facts, includeExternal, scope, null)

    fun buildRoleGraph(
        facts: FactIndex,
        includeExternal: Boolean,
        scope: CompiledScope?,
        rule: RuleDef,
    ): DirectedGraph = buildRoleGraphInternal(facts, includeExternal, scope, rule)

    private fun buildRoleGraphInternal(
        facts: FactIndex,
        includeExternal: Boolean,
        scope: CompiledScope?,
        rule: RuleDef?,
    ): DirectedGraph {
        val classByFqn = facts.classes.associateBy { it.fqName }

        val outgoing = LinkedHashMap<String, LinkedHashSet<String>>()
        var edges = 0

        fun addEdge(
            from: String,
            to: String,
        ) {
            if (from == to) return
            val s = outgoing.getOrPut(from) { LinkedHashSet() }
            if (s.add(to)) edges++
        }

        for (e in facts.edges) {
            if (scope != null) {
                val fromClass = classByFqn[e.from.fqName]
                if (fromClass == null) continue
                if (rule == null && !classInScope(fromClass, scope)) continue
                if (rule != null && !ownerAllowed(fromClass, rule, scope, facts.classToRole)) continue
            }

            val fromRole = facts.classToRole[e.from.fqName]
            val toRole = facts.classToRole[e.to.fqName]

            if (fromRole == null) continue

            if (toRole != null) {
                addEdge(fromRole, toRole)
            } else if (includeExternal) {
                addEdge(fromRole, EXTERNAL_PREFIX)
            }
        }

        val nodes = LinkedHashSet<String>()
        nodes.addAll(outgoing.keys)
        for (targets in outgoing.values) nodes.addAll(targets)

        val frozenOutgoing: Map<String, Set<String>> = outgoing.mapValues { (_, v) -> v.toSet() }
        return DirectedGraph(nodes = nodes.toSet(), outgoing = frozenOutgoing, edgeCount = edges)
    }

    fun fromClassOfEdge(
        facts: FactIndex,
        e: DependencyEdge,
    ): ClassFact? = facts.classes.firstOrNull { it.fqName == e.from.fqName }

    fun toClassOfEdge(
        facts: FactIndex,
        e: DependencyEdge,
    ): ClassFact? = facts.classes.firstOrNull { it.fqName == e.to.fqName }
}
