package com.lokalapps.sdk.core.buildtools

import org.gradle.api.Action

/**
 * What Core's host plugin knows about the applying module when it collects contributions. Handed to
 * every contributor so an SDK never has to inspect the Kotlin Multiplatform extension itself — an
 * adapter discovered from the settings classpath cannot see the Kotlin Gradle plugin's classes.
 */
class HostTargets(
    /** Whether the module builds for an Apple platform. Contributions that write Xcode-side files belong only there. */
    val hasApple: Boolean,
)

/** Declares the host once and collects lazy requirements from SDK adapters. */
open class LokalSdkHostExtension {
    val ios = IosHostConfiguration()
    private val contributors = linkedMapOf<String, HostTargets.() -> List<ModuleContribution>>()

    fun ios(action: Action<IosHostConfiguration>) = action.execute(ios)

    private val permissions = linkedSetOf<CorePermission>()

    /** The permissions the app asked for with [corePermissions], in the order it named them. */
    val corePermissions: Set<CorePermission> get() = permissions

    /**
     * Adds Core's optional modules for [permissions], for the app's own features. Each call adds to the ones before, and
     * naming one twice changes nothing. Core's host plugin then adds each module's Info.plist description and installs
     * it, as it does for a module an SDK lists. The app's own Info.plist text always wins.
     */
    fun corePermissions(vararg permissions: CorePermission) {
        this.permissions += permissions
    }

    fun register(id: String, contribute: HostTargets.() -> List<ModuleContribution>) {
        require(id.matches(Regex("[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*"))) {
            "Invalid host contributor identity '$id'"
        }
        require(id !in contributors) { "Host contributor '$id' is already registered" }
        contributors[id] = contribute
    }

    /** Called by the host plugin once the complete host configuration is available. */
    @CoreHostApi
    fun contributions(targets: HostTargets): List<ModuleContribution> =
        contributors.flatMap { (id, contribute) ->
            targets.contribute().onEach { module ->
                require(module.id.startsWith("$id/")) {
                    "Module '${module.id}' must be qualified by contributor '$id'"
                }
            }
        }
}
