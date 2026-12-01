package com.lokalapps.sdk.core.buildtools

import org.gradle.api.initialization.Settings

/** Setup required before dependency graphs exist: repositories and plugin defaults. */
interface SdkSettingsContributor {
    fun contribute(settings: Settings)
}
