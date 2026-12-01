package com.lokalapps.sdk.core.app

import android.app.Activity
import android.app.Application
import sun.misc.Unsafe
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

class HostAppActivityTrackingTest {
    private val activities = mutableListOf<Activity>()
    private val callbacks = HostApp::class.java.getDeclaredField("callbacks").let {
        it.isAccessible = true
        it.get(null) as Application.ActivityLifecycleCallbacks
    }

    @AfterTest fun stopActivities() {
        activities.forEach(callbacks::onActivityDestroyed)
        assertNull(HostApp.currentActivity)
    }

    @Test fun stoppingTheMostRecentWindowKeepsTheOtherVisibleActivity() {
        val first = activity()
        val second = activity()
        callbacks.onActivityStarted(first)
        callbacks.onActivityResumed(first)
        callbacks.onActivityStarted(second)
        callbacks.onActivityResumed(second)
        assertSame(second, HostApp.currentActivity)
        callbacks.onActivityStopped(second)
        assertSame(first, HostApp.currentActivity)
        callbacks.onActivityDestroyed(second)
        assertSame(first, HostApp.currentActivity)
    }

    @Test fun stoppingAnOlderWindowKeepsTheMostRecentActivity() {
        val first = activity()
        val second = activity()
        callbacks.onActivityStarted(first)
        callbacks.onActivityStarted(second)
        callbacks.onActivityStopped(first)
        assertSame(second, HostApp.currentActivity)
        callbacks.onActivityStopped(second)
        assertNull(HostApp.currentActivity)
    }

    @Test fun repeatedCallbacksRefreshRecencyWithoutDuplicateOwners() {
        val first = activity()
        val second = activity()
        callbacks.onActivityStarted(first)
        callbacks.onActivityStarted(second)
        repeat(3) { callbacks.onActivityResumed(first) }
        assertSame(first, HostApp.currentActivity)
        callbacks.onActivityDestroyed(first)
        assertSame(second, HostApp.currentActivity)
        callbacks.onActivityDestroyed(second)
        assertNull(HostApp.currentActivity)
    }

    // Only callback identity is exercised here; the android.jar stub constructor cannot run on the JVM.
    private fun activity(): Activity {
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").let {
            it.isAccessible = true
            it.get(null) as Unsafe
        }
        return (unsafe.allocateInstance(Activity::class.java) as Activity).also(activities::add)
    }
}
