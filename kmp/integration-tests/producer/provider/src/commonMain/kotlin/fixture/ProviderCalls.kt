package fixture
import com.lokalapps.sdk.core.logging.Log as CoreLog
import com.lokalapps.sdk.core.settings.Secret
import com.lokalapps.sdk.core.settings.SdkFile
import com.lokalapps.sdk.core.settings.SdkFiles
import com.lokalapps.sdk.core.settings.SdkSecrets
import com.lokalapps.sdk.core.settings.SdkSettings

fun providerMessage() { CoreLog.i { "provider" } }
fun readInProvider(key: String): String? = SdkSettings.string(key)
fun everyTypeInProvider(): List<Any?> =
    listOf(SdkSettings.boolean("flag"), SdkSettings.int("count"), SdkSettings.long("big"), SdkSettings.double("ratio"))
fun keysInProvider(): Set<String> = SdkSettings.keys()
suspend fun secretInProvider(key: String): Secret = SdkSecrets.string(key)
suspend fun secretKeysInProvider(): Set<String> = SdkSecrets.keys()
suspend fun fileInProvider(folder: String, name: String): SdkFile = SdkFiles.read(folder, name)
suspend fun fileNamesInProvider(folder: String): Set<String> = SdkFiles.names(folder)

/** Marks what only this SDK's modules use. The filter in build.gradle.kts leaves it out of both API files. */
annotation class ProviderModuleApi

@ProviderModuleApi fun onlyForThisSdksModules() = Unit
