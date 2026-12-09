package com.lokalapps.sdk.core.buildtools

/**
 * The lowest iOS Core runs on. The React Native package's pod carries the same number, as `lokalCoreSdk.iosMinimum`
 * in its package.json, for CocoaPods, which reads pods before any Gradle code runs: a test holds the two together.
 */
const val CORE_IOS_MINIMUM: String = "15.1"

/** Host-owned iOS paths and framework identity, independent of SDK selection. */
open class IosHostConfiguration {
    var xcodeProject: String? = null
    var infoPlist: String? = null
    var xcFrameworkName: String? = null
    var schemes: List<String>? = null
    /**
     * The app's iOS deployment target, which the Swift package can't exceed. Leave it unset with [xcodeProject] set:
     * Core reads it there, from the app target's own setting. Set it for a host without an Xcode project to read
     * (XcodeGen, Tuist). With neither, it's [CORE_IOS_MINIMUM]. The host plugin refuses an app below [CORE_IOS_MINIMUM].
     */
    var minimumVersion: String? = null
}
