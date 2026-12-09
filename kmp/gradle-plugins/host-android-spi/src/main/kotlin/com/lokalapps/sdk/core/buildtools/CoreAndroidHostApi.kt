package com.lokalapps.sdk.core.buildtools

/**
 * What Core's Android host plugin uses from this module. Not for SDKs or apps: it isn't part of the API Core keeps
 * within a major version, and can change in any release. Core's plugins are always used at one version, so they
 * change together.
 */
@RequiresOptIn(level = RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
annotation class CoreAndroidHostApi
