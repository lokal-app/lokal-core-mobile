package com.lokalapps.sdk.core.buildtools

/** An SDK adapter supplies its Maven group and its discovered module contributors. */
@CoreAndroidHostApi
data class AndroidHostRegistration(
    val group: String,
    val contributors: List<SdkHostAndroidContributor>,
)
