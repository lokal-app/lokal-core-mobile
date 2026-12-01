package com.lokalapps.sdk.core.buildtools

import com.lokalapps.sdk.core.buildtools.contributions.optionalCoreModule
import org.gradle.api.GradleException
import org.gradle.api.Project
import java.util.Properties

internal const val CORE_GROUP = "com.lokalapps.sdk.core"
internal const val CORE_RUNTIME = "core-runtime"
internal const val HOST_PLUGIN_ID = "com.lokalapps.sdk.core.host"

/** The version of this host plugin, which is the Core version it was released with, and so the app's Core version. */
internal val hostPluginVersion: String by lazy {
    Properties().apply {
        CoreVersion::class.java.getResourceAsStream("/lokal-core-runtime-artifacts.properties")
            .let { checkNotNull(it) { "The Core plugin's lokal-core-runtime-artifacts.properties is missing from its jar" } }
            .use { load(it) }
    }.getProperty("version") ?: error("The Core plugin's lokal-core-runtime-artifacts.properties has no version")
}

/**
 * Makes [applied], the host plugin's own version, the app's Core version. Each SDK asks for Core's runtime at the
 * version it was built on; that must be on the same line and no newer, or the build stops here, before anything
 * fails to link or crashes. Every request then becomes one for [applied], so the app gets that version's runtime
 * modules, not an older SDK's.
 */
internal fun pinCoreRuntime(modules: List<ModuleContribution>, applied: String = hostPluginVersion): List<ModuleContribution> {
    val requests = modules.flatMap { module ->
        module.contributions.mapNotNull { (it as? CommonMainDependency)?.coreRuntimeVersion()?.let { version -> CoreRequest(module.id, version) } }
    }
    val problems = coreVersionProblems(applied, requests, HOST_PLUGIN_ID)
    if (problems.isNotEmpty()) throw GradleException(coreVersionFailure(problems))
    // Core's optional modules are Core too: they come at the app's Core version, whatever the SDK listed.
    return modules.map { module ->
        module.copy(contributions = module.contributions.map { contribution ->
            when {
                contribution !is CommonMainDependency -> contribution
                contribution.coreRuntimeVersion() != null -> contribution.copy(coordinates = "$CORE_GROUP:$CORE_RUNTIME:$applied")
                else -> contribution.optionalCoreModule()?.let { contribution.copy(coordinates = "$CORE_GROUP:${it.artifact}:$applied") } ?: contribution
            }
        })
    }
}

/**
 * Stops the build when Core's settings plugin, applied in settings.gradle.kts, is at another version than this host
 * plugin: both are Core, and the settings plugin sets up what the host plugin builds on. Nothing is checked when the
 * settings plugin isn't applied, or is older than this check and records no version.
 */
internal fun checkSettingsPluginVersion(project: Project, applied: String, pluginId: String) {
    val extra = project.gradle.extensions.extraProperties
    val settings = (if (extra.has(SETTINGS_PLUGIN_VERSION_PROPERTY)) extra.get(SETTINGS_PLUGIN_VERSION_PROPERTY) else null) as? String ?: return
    if (settings != applied) {
        throw GradleException(
            "This build applies Lokal Core's settings plugin (com.lokalapps.sdk.core.settings) at $settings and its $pluginId " +
                "plugin at $applied. Use one Core version for both: the settings plugin's in settings.gradle.kts and the host " +
                "plugin's, usually the Core entry in the version catalog.",
        )
    }
}

/** Set by Core's settings plugin. */
private const val SETTINGS_PLUGIN_VERSION_PROPERTY = "lokalCoreSettingsPluginVersion"

private fun CommonMainDependency.coreRuntimeVersion(): String? =
    coordinates.split(':').takeIf { it.size == 3 && it[0] == CORE_GROUP && it[1] == CORE_RUNTIME }?.get(2)

/**
 * A Lokal Core version, ordered as semantic versions are: `0.1.0-alpha.4` < `0.1.0-alpha.10` < `0.1.0` < `0.1.1`.
 * Versions on one [line] only add API, so an SDK built on an older version of the line runs on a newer one.
 */
internal class CoreVersion private constructor(
    private val text: String,
    private val release: List<Int>,
    private val prerelease: List<String>,
) : Comparable<CoreVersion> {
    /** Before 1.0 a line is `0.<minor>`; from 1.0 on, the major version. */
    val line: String get() = if (release[0] == 0) "0.${release[1]}" else "${release[0]}"

    override fun compareTo(other: CoreVersion): Int {
        release.indices.forEach { index -> release[index].compareTo(other.release[index]).let { if (it != 0) return it } }
        // A release sorts after its own pre-releases.
        if (prerelease.isEmpty() || other.prerelease.isEmpty()) return other.prerelease.size.coerceAtMost(1) - prerelease.size.coerceAtMost(1)
        prerelease.zip(other.prerelease).forEach { (mine, theirs) ->
            val compared = when {
                mine.isNumeric() && theirs.isNumeric() -> mine.toBigInteger().compareTo(theirs.toBigInteger())
                mine.isNumeric() -> -1
                theirs.isNumeric() -> 1
                else -> mine.compareTo(theirs)
            }
            if (compared != 0) return compared
        }
        return prerelease.size.compareTo(other.prerelease.size)
    }

    override fun equals(other: Any?) = other is CoreVersion && compareTo(other) == 0
    override fun hashCode() = release.hashCode() * 31 + prerelease.hashCode()
    override fun toString() = text

    companion object {
        private val PATTERN = Regex("""(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?""")
        private fun String.isNumeric() = isNotEmpty() && all { it.isDigit() }

        /** Null for a version that isn't a semantic version, such as a snapshot named by hand; those aren't compared. */
        fun parse(text: String): CoreVersion? = PATTERN.matchEntire(text.trim())?.let { match ->
            CoreVersion(text.trim(), (1..3).map { match.groupValues[it].toInt() }, match.groupValues[4].split('.').filter { it.isNotEmpty() })
        }
    }
}

/** An SDK, or anything else, that needs Core at [version]. */
internal class CoreRequest(val requiredBy: String, val version: String)

/**
 * Why [requests] can't run on the app's Core, [applied], which the plugin [pluginId] sets: one message per request,
 * empty when all of them can. An SDK built on a newer Core, or on another line, can't.
 */
internal fun coreVersionProblems(applied: String, requests: List<CoreRequest>, pluginId: String): List<String> {
    val app = CoreVersion.parse(applied) ?: return emptyList()
    // One message per Core version asked for: an SDK's libraries all ask for the same one.
    return requests.groupBy { it.version }.mapNotNull { (version, askers) ->
        val needed = CoreVersion.parse(version) ?: return@mapNotNull null
        val names = askers.map { it.requiredBy }.distinct()
        val who = when (names.size) {
            1 -> "${names[0]} is"
            in 2..3 -> names.dropLast(1).joinToString(", ") + " and ${names.last()} are"
            else -> names.take(3).joinToString(", ") + " and ${names.size - 3} more are"
        }
        when {
            needed > app ->
                "$who built on Lokal Core $needed, newer than this app's Core, $app (the version of the " +
                    "$pluginId plugin). Use Core $needed or newer for the app's Lokal Core plugins."
            needed.line != app.line ->
                "$who built on Lokal Core $needed, from the ${needed.line} line, and this app's Core is $app, " +
                    "from the ${app.line} line. Core changes its API between lines, so use releases built on Core ${app.line}."
            else -> null
        }
    }
}

internal fun coreVersionFailure(problems: List<String>) =
    "Lokal SDKs in this app need a different Lokal Core:\n" + problems.joinToString("\n") { "- $it" }
