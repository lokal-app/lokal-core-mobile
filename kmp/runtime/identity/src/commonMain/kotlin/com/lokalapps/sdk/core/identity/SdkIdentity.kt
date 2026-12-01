package com.lokalapps.sdk.core.identity

/**
 * Stable SDK identity and its human-readable name, independent of logging configuration.
 *
 * Not a data class: compiled SDKs would call its generated `copy` and `componentN`, so a new property would break them.
 */
class SdkIdentity(val id: String, val nickname: String) {
    init {
        require(id.isNotBlank()) { "SDK identity must not be blank." }
        require(nickname.isNotBlank()) { "SDK nickname must not be blank." }
    }

    override fun equals(other: Any?): Boolean = other is SdkIdentity && id == other.id && nickname == other.nickname

    override fun hashCode(): Int = 31 * id.hashCode() + nickname.hashCode()

    override fun toString(): String = "SdkIdentity(id=$id, nickname=$nickname)"
}
