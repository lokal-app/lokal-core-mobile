package fixture
import com.lokalapps.sdk.core.logging.Log
import com.lokalapps.sdk.core.settings.SdkFiles
import com.lokalapps.sdk.core.settings.SdkSecrets
import com.lokalapps.sdk.core.settings.SdkSettings

fun coreMessage() { Log.d { "core" } }
fun taggedMessage() { Log.i(tag = "setup") { "tagged" } }
fun namedArguments() { Log.e(tag = "original", forceLog = true) { "error" } }
fun fatal(error: Throwable) { Log.nonFatal(error, mapOf("detail" to "kept")) { "nonFatal" } }
fun lazyMessage() { Log.i { error("Filtered message was evaluated") } }
fun lambdaReference(): (Boolean, () -> String) -> Unit = { force, message -> Log.w(forceLog = force, message = message) }
fun saveInCore(key: String, value: String?) = SdkSettings.setString(key, value)
fun saveEveryTypeInCore() {
    SdkSettings.setBoolean("flag", true)
    SdkSettings.setInt("count", 3)
    SdkSettings.setLong("big", 4L)
    SdkSettings.setDouble("ratio", 0.5)
}
fun clearInCore() = SdkSettings.clear()
suspend fun saveSecretInCore(key: String, value: String?): Boolean = SdkSecrets.setString(key, value)
suspend fun clearSecretsInCore(): Boolean = SdkSecrets.clear()
suspend fun saveFileInCore(folder: String, name: String, text: String): Boolean = SdkFiles.write(folder, name, text)
suspend fun deleteFileInCore(folder: String, name: String): Boolean = SdkFiles.delete(folder, name)
suspend fun clearFilesInCore(folder: String): Boolean = SdkFiles.clear(folder)
