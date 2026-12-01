@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.lokalapps.sdk.core.permissions

import com.lokalapps.sdk.core.logging.Log
import kotlin.concurrent.Volatile

/**
 * The OS code for a permission that lives in a module of Core's own, which an app leaves out when no SDK needs it.
 * App Store Connect rejects an iOS app whose binary calls a privacy-protected API without the Info.plist's purpose
 * string, even when the call never runs. So that code comes in only with the SDK that needs it, which also adds the
 * purpose string.
 *
 * The module gives it to Core with [Permissions.provide] at startup. Only for Lokal Core's own modules.
 */
@CoreModuleApi
interface PermissionModule {
    /** The state now. Never asks the user. */
    suspend fun state(): SystemPermissionState
    /** Shows the OS prompt and returns the state after the user's answer, or at once when the OS won't ask. */
    suspend fun request(): SystemPermissionState
}

/** Core's API for its own optional modules, such as `core-permissions-microphone`. Not for apps or SDKs. Hidden from Swift. */
@kotlin.native.HidesFromObjC
@RequiresOptIn(level = RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class CoreModuleApi

/**
 * [permission], answered by the module that provides it once one has. Until then, or in an app without the module,
 * it's UNAVAILABLE: the module is missing, which is reported as unexpected the first time.
 */
@OptIn(CoreModuleApi::class)
internal class ModulePermission(private val permission: PermissionKind, private val module: String) {
    @Volatile var provided: PermissionModule? = null

    suspend fun state(): SystemPermissionState = provided?.state() ?: missing("check")

    suspend fun request(): SystemPermissionState = provided?.request() ?: missing("ask for")

    private fun missing(what: String) = unavailablePermission(permission, "module_missing", mapOf("module" to module)) {
        "Can't $what $permission: Lokal Core's $module module isn't in the app, or didn't install yet"
    }
}

/**
 * Reports [permission] UNAVAILABLE, and returns it. It's Core's `permission_unavailable` non-fatal, with `permission`,
 * [reason] (`module_missing`, `not_in_info_plist` or `not_in_manifest`) and [details], which name what the app's build
 * is missing (`module`, `key` or `android_permission`). Once per permission and reason: apps check states often, and
 * every later check would say the same, so later ones are only logged. Main thread, as [Permissions] runs.
 */
@CoreModuleApi
fun unavailablePermission(
    permission: PermissionKind,
    reason: String,
    details: Map<String, String>,
    message: () -> String,
): SystemPermissionState {
    if (unavailableReported.add(permission to reason)) {
        Log.unexpected(UNAVAILABLE_EVENT, mapOf("permission" to permission.name, "reason" to reason) + details, message = message)
    } else {
        Log.w(message = message)
    }
    return SystemPermissionState.UNAVAILABLE
}

internal const val UNAVAILABLE_EVENT = "permission_unavailable"

/** The permissions and reasons reported already. Tests clear it. */
internal val unavailableReported = mutableSetOf<Pair<PermissionKind, String>>()

/**
 * The module whose iOS code answers this permission, or null when Core has the code itself. A permission whose iOS API
 * needs an Info.plist purpose string gets a module; one that needs none (notifications, full screen) stays in Core.
 * Android code always stays in Core: Google Play reads permissions from the manifest, and Core's manifest declares none
 * (the SDK or app that needs one declares it). See "Which permissions get a module" in Core's README.
 *
 * Adding one: the [Permission] object and its [PermissionKind] entry, its line here, its Android code, the module, and the module's entry in the host
 * plugin's catalogue (OptionalCoreModules), which adds its purpose string and installs it.
 */
internal val PermissionKind.iosModule: String?
    get() = when (this) {
        PermissionKind.MICROPHONE -> "core-permissions-microphone"
        PermissionKind.NOTIFICATIONS, PermissionKind.FULL_SCREEN -> null
    }

/** One slot per permission a module answers on iOS, filled by [Permissions.provide]. */
internal val permissionModules: Map<PermissionKind, ModulePermission> =
    PermissionKind.entries.mapNotNull { permission -> permission.iosModule?.let { permission to ModulePermission(permission, it) } }.toMap()
