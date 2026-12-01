package com.lokalapps.sdk.core.permissions.microphone

import com.lokalapps.sdk.core.permissions.CoreModuleApi
import com.lokalapps.sdk.core.permissions.PermissionKind
import com.lokalapps.sdk.core.permissions.PermissionModule
import com.lokalapps.sdk.core.permissions.SystemPermissionState
import com.lokalapps.sdk.core.permissions.Permissions
import com.lokalapps.sdk.core.permissions.unavailablePermission
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionRecordPermissionDenied
import platform.AVFAudio.AVAudioSessionRecordPermissionGranted
import platform.Foundation.NSBundle
import kotlin.coroutines.resume

@OptIn(CoreModuleApi::class)
internal actual fun installPlatformMicrophone() = Permissions.provide(PermissionKind.MICROPHONE, IosMicrophone)

/**
 * iOS's microphone access. iOS shows its prompt only once, so a refusal is BLOCKED until the user changes it in
 * Settings. Asking needs `NSMicrophoneUsageDescription` in the app's Info.plist, or iOS ends the app: without it, a
 * microphone not asked for yet is UNAVAILABLE, reported as Core's `permission_unavailable`, and asking shows nothing.
 */
@OptIn(CoreModuleApi::class)
internal object IosMicrophone : PermissionModule {
    override suspend fun state(): SystemPermissionState = when (AVAudioSession.sharedInstance().recordPermission) {
        AVAudioSessionRecordPermissionGranted -> SystemPermissionState.GRANTED
        AVAudioSessionRecordPermissionDenied -> SystemPermissionState.BLOCKED
        else -> if (inInfoPlist(USAGE_KEY)) SystemPermissionState.CAN_ASK else notInInfoPlist()
    }

    override suspend fun request(): SystemPermissionState {
        state().let { if (it != SystemPermissionState.CAN_ASK) return it }
        return suspendCancellableCoroutine { answer ->
            AVAudioSession.sharedInstance().requestRecordPermission { allowed ->
                answer.resume(if (allowed) SystemPermissionState.GRANTED else SystemPermissionState.BLOCKED)
            }
        }
    }

    private fun notInInfoPlist() = unavailablePermission(PermissionKind.MICROPHONE, "not_in_info_plist", mapOf("key" to USAGE_KEY)) {
        "Can't ask for the microphone: the app's Info.plist has no $USAGE_KEY, and iOS would end the app"
    }

    /** Whether the app's Info.plist gives [key] a non-blank value. */
    private fun inInfoPlist(key: String): Boolean =
        (NSBundle.mainBundle.objectForInfoDictionaryKey(key) as? String)?.isNotBlank() == true

    private const val USAGE_KEY = "NSMicrophoneUsageDescription"
}
