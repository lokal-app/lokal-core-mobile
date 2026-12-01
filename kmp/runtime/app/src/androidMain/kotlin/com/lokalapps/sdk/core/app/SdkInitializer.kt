package com.lokalapps.sdk.core.app

import android.app.Application
import android.content.Context
import androidx.startup.Initializer

/**
 * Base class for an SDK module's startup hook. [HostApp] is ready when [start] runs: [create] installs it first if
 * Core's own hook hasn't run yet, whatever order App Startup picks. Declare the subclass in the module's manifest as a
 * `<meta-data>` of App Startup's provider.
 *
 * A subclass implements [start] and [dependencies], usually `emptyList()`. AndroidX Startup's lint check reads
 * `dependencies()` from the hook's own class and crashes when the class doesn't declare it, so every hook declares it.
 * The same check asks this abstract class for a manifest entry, which it can't have: `lint.xml` ignores it for this file.
 */
abstract class SdkInitializer<T : Any> : Initializer<T> {
    final override fun create(context: Context): T {
        (context.applicationContext as? Application)?.let(HostApp::install)
        return start(context)
    }

    /** The SDK's own startup, on the main thread, before the app's `Application.onCreate`. [HostApp] is ready. */
    protected abstract fun start(context: Context): T

    /** Other startup hooks this one needs to run first, usually none. Core's own isn't needed: [create] installs it. */
    abstract override fun dependencies(): List<Class<out Initializer<*>>>
}
