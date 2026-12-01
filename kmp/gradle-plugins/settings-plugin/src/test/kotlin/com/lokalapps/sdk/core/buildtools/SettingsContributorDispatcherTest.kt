package com.lokalapps.sdk.core.buildtools

import org.gradle.api.initialization.Settings
import java.lang.reflect.Proxy
import java.net.URLClassLoader
import java.nio.file.Files
import kotlin.test.*

class SettingsContributorDispatcherTest {
    @Test fun `discovers every settings contributor unconditionally`() {
        val directory = Files.createTempDirectory("lokal-settings-discovery").toFile()
        try {
            val service = directory.resolve("META-INF/services/${SdkSettingsContributor::class.java.name}")
            service.parentFile.mkdirs()
            service.writeText("${FirstSettingsContributor::class.java.name}\n${SecondSettingsContributor::class.java.name}\n")
            settingsCalls.clear()
            val settings = Proxy.newProxyInstance(Settings::class.java.classLoader, arrayOf(Settings::class.java)) { _, _, _ ->
                error("Fixture contributors do not query Gradle settings")
            } as Settings
            URLClassLoader(arrayOf(directory.toURI().toURL()), javaClass.classLoader).use { loader ->
                SettingsContributorDispatcher().contribute(settings, loader)
            }
            assertEquals(listOf("first", "second"), settingsCalls)
        } finally {
            directory.deleteRecursively()
        }
    }
}

private val settingsCalls = mutableListOf<String>()
class FirstSettingsContributor : SdkSettingsContributor {
    override fun contribute(settings: Settings) { settingsCalls += "first" }
}
class SecondSettingsContributor : SdkSettingsContributor {
    override fun contribute(settings: Settings) { settingsCalls += "second" }
}
