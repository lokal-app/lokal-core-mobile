package com.lokalapps.sdk.core.buildtools

import org.gradle.api.initialization.Settings
import java.util.ServiceLoader

/** Same unconditional settings-phase discovery and dispatch as Payment SDK. */
class SettingsContributorDispatcher {
    fun contribute(settings: Settings, classLoader: ClassLoader) {
        ServiceLoader.load(SdkSettingsContributor::class.java, classLoader)
            .forEach { it.contribute(settings) }
    }
}
