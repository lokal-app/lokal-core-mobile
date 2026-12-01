package com.lokalapps.sdk.core.app

import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSObjectProtocol
import platform.darwin.dispatch_after
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time
import kotlin.time.Duration

/** iOS's view of the app. Use it on the main thread, as UIKit requires. */
actual object HostApp {
    /**
     * The view controller the user sees: the top of the key window, following anything presented on it.
     * Looked up fresh each time. Null when the app has no key window, for example in the background.
     */
    fun topViewController(): UIViewController? {
        val keyWindow = UIApplication.sharedApplication.connectedScenes
            .filterIsInstance<UIWindowScene>()
            .flatMap { it.windows.filterIsInstance<UIWindow>() }
            .firstOrNull { it.isKeyWindow() }
        var top = keyWindow?.rootViewController
        while (top?.presentedViewController != null) top = top.presentedViewController
        return top
    }

    /**
     * Tells [onReturn] when control comes back after the app opened something outside itself: Settings, another
     * app's URL scheme. Call it right after `openURL`.
     *
     * The app first has to leave (`UIApplicationDidEnterBackgroundNotification`); only then does the next
     * `UIApplicationDidBecomeActiveNotification` count as the return. "Active again" alone isn't enough: a system
     * alert just dismissed, such as a permission prompt, also makes the app active without it ever going to the
     * background, which would end the wait before the user even got to the other app. If the app hasn't left within
     * [leaveTimeout], the open resolved without a real app switch, and [onReturn] fires then with `left = false`.
     *
     * Fires at most once, on the main queue, and stops observing as it does. [ReturnWatch.cancel] stops it without
     * firing. Main thread.
     */
    fun onReturnAfterLeaving(leaveTimeout: Duration, onReturn: (left: Boolean) -> Unit): ReturnWatch =
        ReturnWatch(leaveTimeout, onReturn)
}

/** A wait started by [HostApp.onReturnAfterLeaving]. [cancel] it to stop waiting without being told. Main thread. */
class ReturnWatch internal constructor(leaveTimeout: Duration, private val onReturn: (left: Boolean) -> Unit) {
    private val center = NSNotificationCenter.defaultCenter
    private var left = false
    private var settled = false
    private val observers: List<NSObjectProtocol> = listOf(
        center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) { left = true },
        center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue) { if (left) settle() },
    )

    init {
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, leaveTimeout.inWholeNanoseconds), dispatch_get_main_queue()) {
            // Settled or cancelled by now: nothing to do. Left in time: the return is still awaited.
            if (!left) settle()
        }
    }

    private fun settle() {
        if (settled) return
        val returned = left
        cancel()
        onReturn(returned)
    }

    /** Stops observing. [onReturn] won't fire, now or later. Does nothing once it fired or was cancelled. */
    fun cancel() {
        if (settled) return
        settled = true
        observers.forEach { center.removeObserver(it) }
    }
}
