/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.engine.rules.origin

import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.params.ParamError
import io.shamash.artifacts.params.Params
import io.shamash.artifacts.util.PathNormalizer
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.engine.rules.Rule
import io.shamash.asm.core.engine.rules.RuleUtil
import io.shamash.asm.core.facts.model.ClassFact
import io.shamash.asm.core.facts.model.OriginKind
import io.shamash.asm.core.facts.model.SourceLocation
import io.shamash.asm.core.facts.query.FactIndex
import java.util.LinkedHashMap
import java.util.TreeMap
import java.util.TreeSet
import java.util.regex.Pattern

/**
 * Each origin regex matches either a normalized path or a jar filename.
 * Scope applies to the source class; one finding per dependency between two classes, pattern and origin pair.
 */
class ForbiddenJarDependenciesRule : Rule {
    override val id: String = "origin.forbiddenJarDependencies"

    override fun evaluate(
        facts: FactIndex,
        rule: RuleDef,
        config: ShamashAsmConfigV1,
    ): List<Finding> {
        val forbids = readForbids(rule) ?: return emptyList()
        if (forbids.isEmpty() || facts.edges.isEmpty() || facts.classes.isEmpty()) return emptyList()

        val scope = RuleUtil.compileScope(rule.scope)
        val classByFqn: Map<String, ClassFact> = facts.classes.associateBy { it.fqName }

        data class Key(
            val forbid: ForbidPair,
            val from: OriginId,
            val to: OriginId,
        )

        val groups = HashMap<Key, TreeMap<String, TreeSet<String>>>()

        for (e in facts.edges) {
            val fromClass = classByFqn[e.from.fqName] ?: continue
            val toClass = classByFqn[e.to.fqName] ?: continue

            if (!RuleUtil.ownerAllowed(fromClass, rule, scope, facts.classToRole)) continue

            val fromOrigin = originId(fromClass.location)
            val toOrigin = originId(toClass.location)

            if (fromOrigin.key.isEmpty() || toOrigin.key.isEmpty()) continue

            for (fp in forbids) {
                if (!fp.matchesFrom(fromOrigin) || !fp.matchesTo(toOrigin)) continue
                groups
                    .getOrPut(Key(fp, fromOrigin, toOrigin)) { TreeMap() }
                    .getOrPut(fromClass.fqName) { TreeSet() }
                    .add(toClass.fqName)
            }
        }

        return groups.entries
            .sortedWith(
                compareBy(
                    { it.key.from.name },
                    { it.key.to.name },
                    { it.key.forbid.fromRaw },
                    { it.key.forbid.toRaw },
                    { it.key.from.path },
                    { it.key.to.path },
                ),
            ).flatMap { (key, dependencies) ->
                RuleUtil.dependencyFindings(
                    classes = classByFqn,
                    rule = rule,
                    violation =
                        "Forbidden origin dependency detected: '${key.from.name}' -> '${key.to.name}' " +
                            "(matched forbid.from='${key.forbid.fromRaw}', forbid.to='${key.forbid.toRaw}').",
                    dependencies = dependencies,
                    details =
                        mapOf(
                            "forbidFrom" to key.forbid.fromRaw,
                            "forbidTo" to key.forbid.toRaw,
                            "fromOriginKind" to key.from.kind.name,
                            "fromOriginPath" to key.from.path,
                            "fromOriginName" to key.from.name,
                            "toOriginKind" to key.to.kind.name,
                            "toOriginPath" to key.to.path,
                            "toOriginName" to key.to.name,
                        ),
                )
            }
    }

    private data class ForbidPair(
        val fromRaw: String,
        val toRaw: String,
        val from: Pattern,
        val to: Pattern,
    ) {
        fun matchesFrom(origin: OriginId): Boolean = from.matcher(origin.path).find() || from.matcher(origin.name).find()

        fun matchesTo(origin: OriginId): Boolean = to.matcher(origin.path).find() || to.matcher(origin.name).find()
    }

    private data class OriginId(
        val kind: OriginKind,
        val path: String,
        val name: String,
    ) {
        val key: String get() = path
    }

    private fun originId(loc: SourceLocation): OriginId {
        val n = loc.normalized()
        val path =
            when (n.originKind) {
                OriginKind.JAR_ENTRY -> PathNormalizer.normalize(n.containerPath ?: n.originPath)
                OriginKind.DIR_CLASS -> PathNormalizer.normalize(n.originPath)
            }
        val name = fileNameOf(path)
        return OriginId(kind = n.originKind, path = path, name = name)
    }

    private fun fileNameOf(path: String): String {
        if (path.isBlank()) return ""
        val s = path.replace('\\', '/')
        return s.substringAfterLast('/', s)
    }

    private fun readForbids(rule: RuleDef): List<ForbidPair>? {
        val paramsPath = "rules.${rule.type}.${rule.name}.params"
        val p = Params.of(rule.params, path = paramsPath)

        val raw: Any = rule.params["forbid"] ?: return null
        val list = raw as? List<*> ?: return null
        if (list.isEmpty()) return null

        val out = ArrayList<ForbidPair>(list.size)

        try {
            list.forEachIndexed { i, item ->
                val at = "$paramsPath.forbid[$i]"
                val obj = item as? Map<*, *> ?: throw ParamError(at, "must be an object/map")

                val map = LinkedHashMap<String, Any?>(obj.size)
                for ((k, v) in obj) {
                    if (k == null) throw ParamError(at, "map key must not be null")
                    map[k.toString()] = v
                }

                val itemParams = Params.of(map, path = at)
                val fromRaw = itemParams.requireString("from").trim()
                val toRaw = itemParams.requireString("to").trim()

                if (fromRaw.isEmpty()) throw ParamError("$at.from", "must be non-empty")
                if (toRaw.isEmpty()) throw ParamError("$at.to", "must be non-empty")

                out +=
                    ForbidPair(
                        fromRaw = fromRaw,
                        toRaw = toRaw,
                        from = Pattern.compile(fromRaw),
                        to = Pattern.compile(toRaw),
                    )
            }
        } catch (_: ParamError) {
            return null
        } catch (_: Throwable) {
            return null
        }

        return out.distinctBy { it.fromRaw to it.toRaw }
    }
}
