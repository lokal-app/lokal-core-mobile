package com.lokalapps.sdk.core.buildtools.contributions

import com.lokalapps.sdk.core.buildtools.CommonMainDependency
import com.lokalapps.sdk.core.buildtools.BundledResource
import com.lokalapps.sdk.core.buildtools.InfoPlistEntries
import com.lokalapps.sdk.core.buildtools.ModuleContribution
import com.lokalapps.sdk.core.buildtools.PrebuildStep
import com.lokalapps.sdk.core.buildtools.SourceTarget
import com.lokalapps.sdk.core.buildtools.VendorPackage
import com.lokalapps.sdk.core.buildtools.record.CORE_SOURCE

/** Typed requirements collected across selected modules. */
internal data class HostRequirements(
    val packages: List<VendorPackage>,
    val sources: List<SourceTarget>,
    val infoPlist: InfoPlistEntries,
    val resources: List<String>,
    val steps: List<PrebuildStep>,
    val dependencies: List<CommonMainDependency> = emptyList(),
    val origins: ContributionSources = ContributionSources(),
    /** Core's optional modules the selected modules list; see [OptionalCoreModule]. */
    val optionalModules: List<OptionalCoreModule> = emptyList(),
    /**
     * Usage descriptions that modules worded differently, by key: each module that set it, with its text. They're left
     * out of [infoPlist]: no SDK's wording fits another's use, so the app has to write its own (see syncIosHostFiles).
     */
    val descriptionConflicts: Map<String, List<Pair<String, String>>> = emptyMap(),
)

/** Which module asked for each thing the plugin adds to the app's own files: the first to ask, when several do. */
internal data class ContributionSources(
    val plistArrays: Map<String, Map<String, String>> = emptyMap(),
    val plistStrings: Map<String, String> = emptyMap(),
    val resources: Map<String, String> = emptyMap(),
)

internal fun collectHostRequirements(modules: List<ModuleContribution>): HostRequirements {
    val moduleIds = mutableSetOf<String>()
    val packages = mutableListOf<VendorPackage>()
    val sources = mutableListOf<SourceTarget>()
    val plistArrays = linkedMapOf<String, MutableList<String>>()
    val plistStrings = linkedMapOf<String, Pair<String, String>>() // key to (value, module that set it)
    val resources = mutableListOf<String>()
    val arraySources = linkedMapOf<String, MutableMap<String, String>>()
    val resourceSources = linkedMapOf<String, String>()
    val steps = mutableListOf<PrebuildStep>()
    val dependencies = mutableListOf<CommonMainDependency>()
    // An optional module's usage description that SDKs word differently doesn't fail here: the app's own text settles
    // it, and only the Info.plist sync can see that.
    val descriptionKeys = optionalCoreModules.flatMap { it.infoPlistStrings.keys }.toSet()
    val stringSetters = linkedMapOf<String, MutableMap<String, String>>() // key to (module to its text)
    val conflicted = linkedSetOf<String>()
    modules.forEach { module ->
        require(moduleIds.add(module.id)) { "Duplicate host module '${module.id}'" }
        module.contributions.forEach { contribution ->
            when (contribution) {
                is CommonMainDependency -> dependencies += contribution
                is VendorPackage -> packages += contribution
                is SourceTarget -> sources += contribution
                is InfoPlistEntries -> {
                    contribution.arrays.forEach { (key, values) ->
                        plistArrays.getOrPut(key) { mutableListOf() } += values
                        values.forEach { arraySources.getOrPut(key) { linkedMapOf() }.putIfAbsent(it, module.id) }
                    }
                    contribution.strings.forEach { (key, value) ->
                        stringSetters.getOrPut(key) { linkedMapOf() }[module.id] = value
                        val previous = plistStrings.putIfAbsent(key, value to module.id)
                        if (previous == null || previous.first == value) return@forEach
                        require(key in descriptionKeys) {
                            "Modules '${previous.second}' and '${module.id}' set Info.plist key '$key' to different values"
                        }
                        conflicted += key
                    }
                }
                is BundledResource -> {
                    resources += contribution.path
                    resourceSources.putIfAbsent(contribution.path, module.id)
                }
                is PrebuildStep -> steps += contribution
            }
        }
    }
    conflicted.forEach { plistStrings.remove(it) }
    // Each optional Core module listed brings its Info.plist description. A module's own text, set above, wins.
    val optionalModules = dependencies.mapNotNull { it.optionalCoreModule() }.distinct()
    optionalModules.forEach { optional ->
        optional.infoPlistStrings.forEach { (key, value) -> if (key !in conflicted) plistStrings.putIfAbsent(key, value to CORE_SOURCE) }
    }
    val both = plistArrays.keys.intersect(plistStrings.keys)
    require(both.isEmpty()) { "Info.plist key(s) $both are contributed both as an array and as a string" }
    val infoPlist = InfoPlistEntries(plistArrays.mapValues { it.value.distinct() }, plistStrings.mapValues { it.value.first })
    val origins = ContributionSources(arraySources, plistStrings.mapValues { it.value.second }, resourceSources)
    val conflicts = conflicted.associateWith { stringSetters.getValue(it).toList() }
    return HostRequirements(packages, sources, infoPlist, resources.distinct(), steps, dependencies.distinct(), origins, optionalModules, conflicts)
}
