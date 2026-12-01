package com.lokalapps.sdk.core.buildtools.files

import java.io.File

fun writeIfChanged(file: File, content: String): Boolean {
    if (!file.exists() || file.readText() != content) {
        file.writeText(content)
        return true
    }
    return false
}
