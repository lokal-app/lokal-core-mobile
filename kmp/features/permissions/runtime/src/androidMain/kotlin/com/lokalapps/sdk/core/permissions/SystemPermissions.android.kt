package com.lokalapps.sdk.core.permissions

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.lokalapps.sdk.core.app.HostApp
import com.lokalapps.sdk.core.app.SettingsLauncher
import com.lokalapps.sdk.core.logging.Log
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine

internal actual val systemPermissions: SystemPermissions get() = AndroidPermissions

/** Android's permissions. Main thread only. */
internal object AndroidPermissions : SystemPermissions {
    override val checkable: Boolean get() = HostApp.application != null

    override suspend fun state(permission: PermissionKind): SystemPermissionState = stateNow(permission)

    override suspend fun request(permission: PermissionKind): SystemPermissionState = when (permission) {
        PermissionKind.MICROPHONE -> prompt(Manifest.permission.RECORD_AUDIO, permission)
        // Before Android 13 there's no prompt: only the app's notification settings turn them on.
        PermissionKind.NOTIFICATIONS ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) prompt(Manifest.permission.POST_NOTIFICATIONS, permission)
            else stateNow(permission)
        // No dialog exists: only a settings page turns it on.
        PermissionKind.FULL_SCREEN -> stateNow(permission)
    }

    override suspend fun settingsTarget(permission: PermissionKind): SettingsTarget? {
        val app = HostApp.application ?: return null
        return if (permission == PermissionKind.FULL_SCREEN) fullScreenTarget(app) else null
    }

    private fun fullScreenTarget(app: Application): SettingsTarget? = fullScreenTarget(
        sdk = Build.VERSION.SDK_INT,
        declared = { declared(app, FULL_SCREEN_INTENT) },
        androidAllows = { androidAllowsFullScreen(app) },
        vendorSwitch = VendorFullScreen.setting,
        vendorReads = { VendorFullScreen.read(app) },
        checked = { VendorFullScreen.checked(app) },
    )

    override suspend fun openSettings(permission: PermissionKind): SystemPermissionState {
        val activity = HostApp.currentActivity ?: return stateNow(permission).also {
            Log.unexpected("permission_settings_without_screen", mapOf("permission" to permission.name)) {
                "Can't open the settings for $permission: the app has no screen in front. Open them from one of its screens."
            }
        }
        val back = CompletableDeferred<Unit>()
        // A maker's switch Core can't read: once the user has been sent to its page, Core stops asking them to check it.
        val unread = permission == PermissionKind.FULL_SCREEN && fullScreenTarget(activity.application)?.read == false
        // A maker's page can be missing on some of its ROM versions, so each page is tried in turn.
        var failure: Exception? = null
        var opened: Intent? = null
        val stop = settingsIntents(permission, activity.application).firstNotNullOfOrNull { intent ->
            try {
                SettingsLauncher.open(activity, intent) { back.complete(Unit) }.also { opened = intent }
            } catch (e: Exception) {
                Log.w { "Can't open ${intent.component?.className ?: intent.action} for $permission: $e" }
                failure = e
                null
            }
        } ?: return stateNow(permission).also {
            Log.unexpected("permission_settings_failed", mapOf("permission" to permission.name), failure) { "Can't open the settings for $permission" }
        }
        try {
            back.await()
        } finally {
            stop.close()
        }
        // Android's own full-screen page isn't the maker's: it opens when Android's setting went off after [unread] was
        // read, and the maker's switch is still to be asked about.
        if (unread && opened?.action != Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT) {
            // Only the maker's own pages name a component; Android's are opened by action. When none of the maker's
            // opened, the user got the app's page, which doesn't have the switch: that's reported, and they aren't
            // asked again either, since asking again would open the same page.
            if (opened?.component == null) VendorFullScreen.reportPageMissing()
            VendorFullScreen.markChecked(activity.application)
        }
        return stateNow(permission)
    }

    /** Whether the missing startup hook was reported. Once is enough: every later check would say the same. */
    internal val hookMissingReported = AtomicBoolean(false)

    private fun stateNow(permission: PermissionKind): SystemPermissionState {
        // Without Core's app context, nothing can be checked.
        val app = HostApp.application ?: return SystemPermissionState.CAN_ASK.also {
            if (hookMissingReported.compareAndSet(false, true)) {
                Log.unexpected("core_startup_hook_missing", mapOf("check" to permission.name)) { "Can't check $permission: Lokal Core's startup hook didn't run" }
            } else {
                Log.w { "Can't check $permission: Lokal Core's startup hook didn't run" }
            }
        }
        return when (permission) {
            PermissionKind.MICROPHONE ->
                if (!declared(app, Manifest.permission.RECORD_AUDIO)) SystemPermissionState.UNAVAILABLE
                else RuntimePermissions.state(Manifest.permission.RECORD_AUDIO) ?: SystemPermissionState.CAN_ASK
            PermissionKind.NOTIFICATIONS -> {
                val promptable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                notificationState(
                    enabled = app.notifications.areNotificationsEnabled(),
                    promptable = promptable,
                    declared = !promptable || declared(app, Manifest.permission.POST_NOTIFICATIONS),
                ) { RuntimePermissions.state(Manifest.permission.POST_NOTIFICATIONS) }
            }
            PermissionKind.FULL_SCREEN -> fullScreenState(
                sdk = Build.VERSION.SDK_INT,
                declared = declared(app, FULL_SCREEN_INTENT),
                allowed = { androidAllowsFullScreen(app) },
                vendorAllows = { VendorFullScreen.allows(app) },
            )
        }.let { if (it == SystemPermissionState.UNAVAILABLE) undeclared(permission) else it }
    }

    private suspend fun prompt(name: String, permission: PermissionKind): SystemPermissionState {
        // The answer is [permission]'s whole state, as [state] gives it, not only the runtime permission's: granted
        // notifications that are turned off in the app's settings are still BLOCKED.
        return suspendCancellableCoroutine { answer ->
            RuntimePermissions.request(name) { if (answer.isActive) answer.resume(stateNow(permission)) }
        }
    }

    /** The pages to try for [permission], best first. The app's own page, with its permissions, comes last. */
    private fun settingsIntents(permission: PermissionKind, app: Application): List<Intent> {
        val packageName = app.packageName
        val appPage = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        return when {
            permission == PermissionKind.NOTIFICATIONS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ->
                listOf(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            permission == PermissionKind.FULL_SCREEN -> buildList {
                // Android's own setting first when it's the one that's off, then the maker's switches.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !androidAllowsFullScreen(app)) {
                    add(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
                } else {
                    addAll(VendorFullScreen.settingsIntents(packageName))
                }
                add(appPage)
            }
            else -> listOf(appPage)
        }
    }

    /** Android 14's full-screen setting. Before it, declaring the permission is enough. */
    private fun androidAllowsFullScreen(app: Application): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || app.notifications.canUseFullScreenIntent()

    private val Application.notifications get() = getSystemService(NotificationManager::class.java)

    /** Reports [permission] UNAVAILABLE: the app's manifest doesn't list it, so Android refuses it without asking. */
    @OptIn(CoreModuleApi::class)
    private fun undeclared(permission: PermissionKind): SystemPermissionState {
        val name = when (permission) {
            PermissionKind.MICROPHONE -> Manifest.permission.RECORD_AUDIO
            PermissionKind.NOTIFICATIONS -> Manifest.permission.POST_NOTIFICATIONS
            PermissionKind.FULL_SCREEN -> FULL_SCREEN_INTENT
        }
        return unavailablePermission(permission, "not_in_manifest", mapOf("android_permission" to name)) {
            "Can't ask for $permission: the app's manifest doesn't list $name"
        }
    }

    /** The permissions the app's manifest, merged with its libraries', lists. They can't change while it runs. */
    private var requested: Set<String>? = null

    private fun declared(app: Application, name: String): Boolean {
        val names = requested ?: app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty().toSet().also { requested = it }
        return name in names
    }

    // USE_FULL_SCREEN_INTENT, added in Android 10.
    private const val FULL_SCREEN_INTENT = "android.permission.USE_FULL_SCREEN_INTENT"
}

/**
 * Notifications are granted when the app's notifications are on. Off, they can be asked for only on Android 13 and
 * newer ([promptable]), through the [runtime] permission's state; a granted permission with notifications still off
 * means the user turned them off in settings. There, they need `POST_NOTIFICATIONS` in the manifest ([declared]):
 * without it, nothing turns them on, so they're UNAVAILABLE.
 */
internal fun notificationState(
    enabled: Boolean,
    promptable: Boolean,
    declared: Boolean,
    runtime: () -> SystemPermissionState?,
): SystemPermissionState = when {
    enabled -> SystemPermissionState.GRANTED
    !promptable -> SystemPermissionState.BLOCKED
    !declared -> SystemPermissionState.UNAVAILABLE
    else -> when (runtime()) {
        SystemPermissionState.BLOCKED, SystemPermissionState.GRANTED -> SystemPermissionState.BLOCKED
        else -> SystemPermissionState.CAN_ASK
    }
}

/**
 * The full-screen switch left to check, the one [AndroidPermissions.openSettings] opens first: Android 14's setting
 * when it's off, or else the maker's ([vendorSwitch]) when it reads off, or when it can't be read ([vendorReads] null)
 * and the user hasn't been to its page on this ROM build yet ([checked]). None when the manifest doesn't list the
 * permission, since then no switch helps, or on a phone without a maker's switch once Android allows it.
 */
internal fun fullScreenTarget(
    sdk: Int,
    declared: () -> Boolean,
    androidAllows: () -> Boolean,
    vendorSwitch: FullScreenSetting?,
    vendorReads: () -> Boolean?,
    checked: () -> Boolean,
): SettingsTarget? = when {
    sdk >= Build.VERSION_CODES.Q && !declared() -> null
    !androidAllows() -> SettingsTarget(FullScreenSetting.ANDROID_FULL_SCREEN_INTENTS, read = true)
    vendorSwitch == null -> null
    else -> when (vendorReads()) {
        true -> null
        false -> SettingsTarget(vendorSwitch, read = true)
        null -> if (checked()) null else SettingsTarget(vendorSwitch, read = false)
    }
}

/**
 * Full screen is always allowed by Android before Android 10. Android 10 to 13 allow it when the manifest lists it
 * ([declared]); unlisted, nothing turns it on, so it's UNAVAILABLE. Android 14 and newer also need the user's setting ([allowed]). On top of Android, some phone makers
 * (Xiaomi, vivo) have their own switches ([vendorAllows]), read only when Android allows it. There's no prompt, so
 * not allowed is BLOCKED.
 */
internal fun fullScreenState(
    sdk: Int,
    declared: Boolean,
    allowed: () -> Boolean,
    vendorAllows: () -> Boolean,
): SystemPermissionState {
    val android = when {
        sdk < Build.VERSION_CODES.Q -> true
        !declared -> return SystemPermissionState.UNAVAILABLE
        else -> sdk < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || allowed()
    }
    return if (android && vendorAllows()) SystemPermissionState.GRANTED else SystemPermissionState.BLOCKED
}
