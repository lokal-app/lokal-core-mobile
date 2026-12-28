package fixture
import com.lokalapps.sdk.core.settings.SdkFiles
val unsupportedFiles: suspend (String) -> Set<String> = SdkFiles::names
