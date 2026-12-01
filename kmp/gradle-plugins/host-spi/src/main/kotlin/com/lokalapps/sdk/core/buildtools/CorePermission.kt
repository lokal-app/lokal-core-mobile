package com.lokalapps.sdk.core.buildtools

/**
 * A permission the app itself asks for whose iOS code is one of Core's optional modules, for
 * `lokalSdkHost { corePermissions(...) }`. Only these need asking for: notifications and full screen are always in
 * Core. An SDK that needs one lists its module itself, so an app names one only for its own features.
 */
enum class CorePermission(
    /** The optional module, in Core's group, that answers it on iOS. */
    val artifact: String,
) {
    /** The microphone: `core-permissions-microphone`, with `NSMicrophoneUsageDescription`. */
    MICROPHONE("core-permissions-microphone"),
}
