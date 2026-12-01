package fixture

import android.content.Context
import androidx.startup.Initializer
import com.lokalapps.sdk.core.app.SdkInitializer

/** An SDK's startup hook, written as Core's README shows. The fixture's lint run checks AndroidX Startup's check passes on it. */
internal class FixtureInitializer : SdkInitializer<Unit>() {
    override fun start(context: Context) = Unit
    override fun dependencies() = emptyList<Class<out Initializer<*>>>()
}
