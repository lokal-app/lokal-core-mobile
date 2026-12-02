package fixture
import com.lokalapps.sdk.core.logging.Log as CoreLog
import com.lokalapps.sdk.core.settings.Secret
import com.lokalapps.sdk.core.settings.SdkSecrets
import com.lokalapps.sdk.core.settings.SdkSettings

fun providerMessage() { CoreLog.i { "provider" } }
fun readInProvider(key: String): String? = SdkSettings.string(key)
fun everyTypeInProvider(): List<Any?> =
    listOf(SdkSettings.boolean("flag"), SdkSettings.int("count"), SdkSettings.long("big"), SdkSettings.double("ratio"))
fun keysInProvider(): Set<String> = SdkSettings.keys()
suspend fun secretInProvider(key: String): Secret = SdkSecrets.string(key)
suspend fun secretKeysInProvider(): Set<String> = SdkSecrets.keys()
