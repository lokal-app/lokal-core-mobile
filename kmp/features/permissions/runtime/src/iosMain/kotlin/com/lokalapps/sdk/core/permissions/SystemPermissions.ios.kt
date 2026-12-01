package com.lokalapps.sdk.core.permissions

import com.lokalapps.sdk.core.app.HostApp
import com.lokalapps.sdk.core.logging.Log
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusDenied
import platform.UserNotifications.UNAuthorizationStatusNotDetermined
import platform.UserNotifications.UNUserNotificationCenter
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.suspendCancellableCoroutine

internal actual val systemPermissions: SystemPermissions get() = IosPermissions

/**
 * iOS's permissions. iOS shows each prompt only once, so a refusal is BLOCKED until the user changes it in Settings.
 * A permission whose API needs an Info.plist purpose string is answered by its module ([iosModule], [permissionModules]):
 * any code that calls such an API, even code that never runs, makes App Store Connect ask the app for that string.
 */
internal object IosPermissions : SystemPermissions {
    private val notifications get() = UNUserNotificationCenter.currentNotificationCenter()

    override suspend fun state(permission: PermissionKind): SystemPermissionState = when (permission) {
        PermissionKind.NOTIFICATIONS -> suspendCancellableCoroutine { answer ->
            notifications.getNotificationSettingsWithCompletionHandler { settings ->
                // Authorized, provisional and ephemeral all let the app notify.
                answer.resume(
                    when (settings?.authorizationStatus) {
                        UNAuthorizationStatusNotDetermined -> SystemPermissionState.CAN_ASK
                        UNAuthorizationStatusDenied -> SystemPermissionState.BLOCKED
                        else -> SystemPermissionState.GRANTED
                    },
                )
            }
        }
        PermissionKind.FULL_SCREEN -> SystemPermissionState.GRANTED
        else -> permissionModules.getValue(permission).state()
    }

    override suspend fun request(permission: PermissionKind): SystemPermissionState = when (permission) {
        PermissionKind.NOTIFICATIONS -> {
            suspendCancellableCoroutine { answer ->
                notifications.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound or UNAuthorizationOptionBadge) { _, error ->
                    error?.let { Log.w { "Notification authorization failed: $it" } }
                    answer.resume(Unit)
                }
            }
            state(permission)
        }
        PermissionKind.FULL_SCREEN -> SystemPermissionState.GRANTED
        else -> permissionModules.getValue(permission).request()
    }

    override val checkable: Boolean get() = true

    /** iOS has no switch for Core to name: [openSettings] opens the app's page in Settings, which lists them all. */
    override suspend fun settingsTarget(permission: PermissionKind): SettingsTarget? = null

    /**
     * Opens the app's page in Settings and returns once the user is back, through [HostApp.onReturnAfterLeaving]:
     * the app has to leave first, since the permission alert just dismissed also makes it active again.
     */
    override suspend fun openSettings(permission: PermissionKind): SystemPermissionState {
        if (permission == PermissionKind.FULL_SCREEN) return SystemPermissionState.GRANTED
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return state(permission)
        suspendCancellableCoroutine { back ->
            // Settings opens over the app at once. If the app never leaves, don't wait for ever.
            val watch = HostApp.onReturnAfterLeaving(SETTINGS_OPEN_WAIT) { left ->
                if (!left) Log.w { "Settings didn't open over the app for $permission within $SETTINGS_OPEN_WAIT" }
                if (back.isActive) back.resume(Unit)
            }
            back.invokeOnCancellation { watch.cancel() }
            UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>()) { opened ->
                if (!opened) {
                    Log.unexpected("permission_settings_failed", mapOf("permission" to permission.name)) { "Can't open Settings for $permission" }
                    watch.cancel()
                    if (back.isActive) back.resume(Unit)
                }
            }
        }
        return state(permission)
    }

    private val SETTINGS_OPEN_WAIT = 5.seconds
}
