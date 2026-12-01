package com.lokalapps.sdk.core.buildtools

/** A named shell snippet executed before each Xcode build. */
data class PrebuildStep(val name: String, val script: String) : HostContribution
