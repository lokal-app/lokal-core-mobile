package com.lokalapps.sdk.core.reactnative.kmphost

import com.lokalapps.sdk.core.permissions.AppSettings
import com.lokalapps.sdk.core.permissions.CoreModuleApi
import com.lokalapps.sdk.core.permissions.FullScreenSetting
import com.lokalapps.sdk.core.permissions.Permission
import com.lokalapps.sdk.core.permissions.PermissionSetting
import com.lokalapps.sdk.core.permissions.PermissionStep
import com.lokalapps.sdk.core.permissions.Permissions
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Core's [Permissions] by name, for Lokal's React Native packages: JS names a permission, such as "MICROPHONE", and
 * gets the state's name back, such as "GRANTED", or a step as JSON text. One mapping for Android's module and iOS's
 * Swift. JS can't pass a suspending function, so it does [Permissions.request]'s three parts itself: [nextStep], then
 * the app's answer, then [takeStep] on a "go ahead".
 */
@OptIn(CoreModuleApi::class)
public object LokalBridgePermissions {
    @Throws(IllegalArgumentException::class, CancellationException::class)
    public suspend fun state(permission: String): String = Permissions.state(named(permission)).name

    /** The step a request would take, as JSON text, or null when there's nothing the user can do. */
    @Throws(IllegalArgumentException::class, CancellationException::class)
    public suspend fun nextStep(permission: String): String? = Permissions.nextStep(named(permission))?.let(::stepJson)

    /** Takes the step in [step] (JSON text, as [nextStep] gave it) and returns the state's name afterwards. */
    @Throws(IllegalArgumentException::class, CancellationException::class)
    public suspend fun takeStep(step: String): String = Permissions.takeStep(stepFrom(step)).name

    /** The permission named [name]. Throws IllegalArgumentException, listing the names, for any other. */
    internal fun named(name: String): Permission<PermissionSetting> = Permission.entries.firstOrNull { it.name == name }
        ?: throw IllegalArgumentException("Unknown permission: $name. Use one of ${Permission.entries.joinToString()}.")

    /** A step as JS has it: "action" says which kind, and only an OPEN_SETTINGS step has a "setting". */
    internal fun stepJson(step: PermissionStep<*>): String = buildJsonObject {
        put("permission", step.permission.name)
        when (step) {
            is PermissionStep.ShowDialog -> put("action", SHOW_DIALOG)
            is PermissionStep.OpenSettings -> {
                put("action", OPEN_SETTINGS)
                put("setting", when (val setting: PermissionSetting = step.setting) {
                    AppSettings -> APP_SETTINGS
                    is FullScreenSetting -> setting.name
                })
            }
        }
    }.toString()

    /** The step in [json]. Throws IllegalArgumentException, saying what's wrong, for anything else. */
    internal fun stepFrom(json: String): PermissionStep<*> = try {
        val fields: JsonObject = Json.parseToJsonElement(json).jsonObject
        fun text(key: String) = fields[key]?.jsonPrimitive?.takeIf { it.isString }?.content
            ?: throw IllegalArgumentException("No $key")
        val permission = named(text("permission"))
        when (val action = text("action")) {
            SHOW_DIALOG -> PermissionStep.ShowDialog(permission)
            OPEN_SETTINGS -> openSettings(permission, text("setting"))
            else -> throw IllegalArgumentException("Unknown action: $action")
        }
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("Not a permission step: $json. ${e.message}", e)
    }

    /** A settings step for [permission], whose setting must be one of that permission's own. */
    private fun openSettings(permission: Permission<*>, setting: String): PermissionStep<*> = when (permission) {
        Permission.Microphone -> PermissionStep.OpenSettings(Permission.Microphone, appSettings(setting))
        Permission.Notifications -> PermissionStep.OpenSettings(Permission.Notifications, appSettings(setting))
        Permission.FullScreen -> PermissionStep.OpenSettings(Permission.FullScreen, FullScreenSetting.valueOf(setting))
    }

    private fun appSettings(setting: String): AppSettings =
        if (setting == APP_SETTINGS) AppSettings else throw IllegalArgumentException("Unknown setting: $setting")

    private const val SHOW_DIALOG = "SHOW_DIALOG"
    private const val OPEN_SETTINGS = "OPEN_SETTINGS"
    private const val APP_SETTINGS = "APP_SETTINGS"
}
