package fixture
import com.lokalapps.sdk.core.logging.Log
val unsupported: (Boolean, () -> String) -> Unit = Log::w
