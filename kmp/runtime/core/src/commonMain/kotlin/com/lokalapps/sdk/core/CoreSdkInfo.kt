package com.lokalapps.sdk.core

import com.lokalapps.sdk.core.identity.SdkIdentity

/** Identity of the Core runtime itself. Feature APIs are exposed by the runtime bundle. */
object CoreSdkInfo {
    val identity: SdkIdentity = SdkIdentity("com.lokalapps.sdk.core", "core")
}
