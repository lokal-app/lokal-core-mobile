package com.lokalapps.sdk.core.app

import android.app.Activity
import android.app.Application
import sun.misc.Unsafe
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WhenActivityVisibleTest {
    private val activities = mutableListOf<Activity>()
    private val callbacks = HostApp::class.java.getDeclaredField("callbacks").let {
        it.isAccessible = true
        it.get(null) as Application.ActivityLifecycleCallbacks
    }

    @AfterTest fun stopActivities() {
        activities.forEach(callbacks::onActivityDestroyed)
        assertNull(HostApp.currentActivity)
    }

    @Test fun runsNowWithTheVisibleActivity() {
        val activity = activity()
        callbacks.onActivityStarted(activity)
        val seen = mutableListOf<Activity>()
        HostApp.whenActivityVisible { seen += it }
        assertEquals(listOf(activity), seen)
        callbacks.onActivityResumed(activity)
        assertEquals(listOf(activity), seen)
    }

    @Test fun queuedActionsRunOnceInCallOrderWhenTheNextActivityStarts() {
        val events = mutableListOf<String>()
        HostApp.whenActivityVisible { events += "first" }
        HostApp.whenActivityVisible { events += "second" }
        assertEquals(emptyList(), events)
        val activity = activity()
        callbacks.onActivityStarted(activity)
        assertEquals(listOf("first", "second"), events)
        callbacks.onActivityResumed(activity)
        callbacks.onActivityStarted(activity())
        assertEquals(listOf("first", "second"), events)
    }

    @Test fun aQueuedActionWaitsThroughTheBackgroundForTheNextVisibleActivity() {
        val first = activity()
        callbacks.onActivityStarted(first)
        callbacks.onActivityStopped(first)
        val seen = mutableListOf<Activity>()
        HostApp.whenActivityVisible { seen += it }
        callbacks.onActivityDestroyed(first)
        assertEquals(emptyList(), seen)
        val second = activity()
        callbacks.onActivityStarted(second)
        assertEquals(listOf(second), seen)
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
