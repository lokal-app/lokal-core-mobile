package com.lokalapps.sdk.core.buildtools

import com.lokalapps.sdk.core.buildtools.xcode.AppDeploymentTarget
import com.lokalapps.sdk.core.buildtools.xcode.appDeploymentTarget
import com.lokalapps.sdk.core.buildtools.xcode.compareIosVersions
import com.lokalapps.sdk.core.buildtools.xcode.isIosVersion

import org.gradle.api.GradleException
import org.gradle.api.Project

/**
 * The app's iOS deployment target: what the host set, or else what its Xcode project says, or else Core's minimum.
 * Checked against Core's minimum ([requireSupportedIos]). A project that sets it to something Core can't read as a
 * version fails, asking the host to set it: a guess could be lower or higher than what the app builds for.
 */
internal fun appIosVersion(project: Project, configuration: IosHostConfiguration): String {
    configuration.minimumVersion?.let {
        if (!isIosVersion(it)) {
            throw GradleException("lokalSdkHost { ios { minimumVersion = \"$it\" } } isn't a version. Write the app's iOS deployment target, such as \"$CORE_IOS_MINIMUM\".")
        }
        return requireSupportedIos(it, fromHost = true)
    }
    val pbxproj = configuration.xcodeProject?.let { resolvePbxproj(project, it) } ?: return CORE_IOS_MINIMUM
    return when (val read = appDeploymentTarget(pbxproj)) {
        is AppDeploymentTarget.Version -> requireSupportedIos(read.value)
        AppDeploymentTarget.NotSet -> CORE_IOS_MINIMUM
        is AppDeploymentTarget.Unreadable -> throw GradleException(
            "Can't read the app's iOS deployment target from $pbxproj: it's set to \"${read.setting}\", not a version. " +
                "Tell Core what it is: lokalSdkHost { ios { minimumVersion = \"$CORE_IOS_MINIMUM\" } }, with the app's own target.",
        )
    }
}

/**
 * [target] when Core runs on it. Fails otherwise, saying where to raise it. In a React Native app, Expo would leave
 * Core's pod out of an app below its minimum, without a word, and the app would fail when it starts.
 */
internal fun requireSupportedIos(target: String, fromHost: Boolean = false): String {
    if (compareIosVersions(target, CORE_IOS_MINIMUM) >= 0) return target
    val where = if (fromHost) {
        "It's set by lokalSdkHost { ios { minimumVersion = \"$target\" } }: raise the app's deployment target and that line to $CORE_IOS_MINIMUM."
    } else {
        "Raise the app target's deployment target to $CORE_IOS_MINIMUM: in Xcode under General > Minimum Deployments, or in an Expo app " +
            "with the expo-build-properties plugin, [\"expo-build-properties\", { \"ios\": { \"deploymentTarget\": \"$CORE_IOS_MINIMUM\" } }]."
    }
    throw GradleException("The app's iOS deployment target is $target, and Lokal Core needs iOS $CORE_IOS_MINIMUM or later. $where")
}
