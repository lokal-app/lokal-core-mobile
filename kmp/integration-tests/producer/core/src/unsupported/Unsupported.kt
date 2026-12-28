package fixture
import com.lokalapps.sdk.core.logging.Log
val unsupported: (String?, Boolean, () -> String) -> Unit = Log::w
