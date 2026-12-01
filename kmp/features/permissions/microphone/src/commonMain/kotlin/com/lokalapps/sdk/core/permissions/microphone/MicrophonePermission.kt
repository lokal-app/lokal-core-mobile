package com.lokalapps.sdk.core.permissions.microphone

/**
 * The microphone for Lokal Core's `Permissions` on iOS. It's in a module of its own because App Store Connect asks
 * every app whose binary calls the microphone's API for `NSMicrophoneUsageDescription`, even an app that never asks.
 * So only the SDK that records audio brings it, together with that purpose string.
 */
object MicrophonePermission {
    /**
     * Gives Core the microphone on iOS. Call it at startup, before anything checks or asks for `Permission.Microphone`:
     * until then, Core says UNAVAILABLE and asking shows nothing. Calling it again does no harm. Does nothing on Android,
     * where Core has the microphone itself. Any thread.
     */
    fun install(): Unit = installPlatformMicrophone()
}

internal expect fun installPlatformMicrophone()
