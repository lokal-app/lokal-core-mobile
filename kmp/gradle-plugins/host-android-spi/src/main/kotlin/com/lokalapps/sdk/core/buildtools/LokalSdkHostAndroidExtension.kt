package com.lokalapps.sdk.core.buildtools

open class LokalSdkHostAndroidExtension {
    private val registrations = linkedMapOf<String, AndroidHostRegistration>()

    fun register(group: String, contributors: List<SdkHostAndroidContributor>) {
        require(group.isNotBlank()) { "An Android host registration requires an SDK Maven group" }
        require(group !in registrations) { "Android SDK group '$group' is already registered" }
        registrations[group] = AndroidHostRegistration(group, contributors)
    }

    @CoreAndroidHostApi
    fun registrations(): List<AndroidHostRegistration> = registrations.values.toList()
}
