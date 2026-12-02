package fixture
import com.lokalapps.sdk.core.logging.Log as CoreLog
import com.lokalapps.sdk.core.settings.SdkSettings

fun providerMessage() { CoreLog.i { "provider" } }
fun readInProvider(key: String): String? = SdkSettings.string(key)
fun everyTypeInProvider(): List<Any?> =
    listOf(SdkSettings.boolean("flag"), SdkSettings.int("count"), SdkSettings.long("big"), SdkSettings.double("ratio"))
fun keysInProvider(): Set<String> = SdkSettings.keys()
