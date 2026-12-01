package com.lokalapps.sdk.core.buildtools

import org.gradle.api.Project

/** Android app setup owned by one SDK module; the dispatcher handles selection. */
interface SdkHostAndroidContributor {
    val module: String
    fun contribute(target: Project)
}
