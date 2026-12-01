package com.lokalapps.sdk.core.buildtools

/** Host-owned iOS paths and framework identity, independent of SDK selection. */
open class IosHostConfiguration {
    var xcodeProject: String? = null
    var infoPlist: String? = null
    var xcFrameworkName: String? = null
    var schemes: List<String>? = null
    var minimumVersion: String = "16.0"
}
