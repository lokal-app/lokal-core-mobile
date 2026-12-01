package com.lokalapps.sdk.core.app

import android.app.Application
import android.content.Context
import androidx.startup.Initializer

/**
 * Core's one startup hook. AndroidX App Startup runs it before the app's own
 * `Application.onCreate`, so [HostApp] is up to date before any app or SDK code runs.
 */
class HostAppInitializer : Initializer<Unit> {
    override fun create(context: Context) {
        (context.applicationContext as? Application)?.let(HostApp::install)
    }
    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()
}
