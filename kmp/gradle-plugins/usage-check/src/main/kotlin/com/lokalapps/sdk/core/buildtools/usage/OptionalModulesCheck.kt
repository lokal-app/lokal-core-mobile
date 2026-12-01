package com.lokalapps.sdk.core.buildtools.usage

import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult

/**
 * The resolved graph from [root], by each component's display name (`group:name:version`, or `project :app`): the
 * components each one depends on.
 */
internal fun dependencyGraph(root: ResolvedComponentResult): Map<String, List<String>> {
    val graph = LinkedHashMap<String, List<String>>()
    val seen = HashSet<ResolvedComponentResult>()
    val pending = ArrayDeque(listOf(root))
    while (pending.isNotEmpty()) {
        val component = pending.removeFirst()
        if (!seen.add(component)) continue
        val dependencies = component.dependencies.filterIsInstance<ResolvedDependencyResult>().map { it.selected }
        graph[component.id.displayName] = dependencies.map { it.id.displayName }
        pending += dependencies
    }
    return graph
}

/**
 * Core's optional modules in [graph] that nothing listed: [modules] maps each one's artifact to the Info.plist keys it
 * needs, and [listed] holds the artifacts SDKs and `corePermissions(...)` listed. Each one found, with what depends on it
 * from outside the module (its iOS variant, `core-permissions-microphone-iosarm64`, is the same module).
 */
internal fun unlistedOptionalModules(graph: Map<String, List<String>>, modules: Map<String, List<String>>, listed: Set<String>): Map<String, List<String>> {
    fun moduleOf(component: String): String? {
        val parts = component.split(':')
        if (parts.size != 3 || parts[0] != CORE_GROUP) return null
        return modules.keys.firstOrNull { parts[1] == it || parts[1].startsWith("$it-") }
    }
    val found = LinkedHashMap<String, LinkedHashSet<String>>()
    graph.forEach { (component, dependencies) ->
        dependencies.forEach { dependency ->
            val module = moduleOf(dependency) ?: return@forEach
            if (module in listed || moduleOf(component) == module) return@forEach
            found.getOrPut(module) { LinkedHashSet() } += component
        }
    }
    return found.mapValues { it.value.toList() }
}

/** What to tell the app about [unlisted] (see [unlistedOptionalModules]); [modules] gives each one's Info.plist keys. */
internal fun unlistedOptionalModulesMessage(unlisted: Map<String, List<String>>, modules: Map<String, List<String>>): String =
    unlisted.entries.joinToString("\n\n") { (module, users) ->
        val keys = modules[module].orEmpty().joinToString(" and ")
        // A Gradle project, rather than a library, is the host's own build script.
        val through = users.joinToString { if (it.startsWith("project ") || it.startsWith("root project ")) "the host's own build script ($it)" else it }
        "$module is in this app through $through, but nothing listed it: no SDK's host contributor and no " +
            "lokalSdkHost { corePermissions(...) }. So Core's host plugin didn't add $keys to Info.plist or install the " +
            "module, and App Store Connect rejects an app whose binary holds the module's API without $keys. List it with " +
            "corePermissions(...) in lokalSdkHost, or ask the SDK that brings it to list it in its host contributor."
    }
