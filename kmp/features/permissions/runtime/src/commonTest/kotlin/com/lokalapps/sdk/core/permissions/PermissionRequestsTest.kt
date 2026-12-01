package com.lokalapps.sdk.core.permissions

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// runCurrent lets the test answer a dialog or page while flows wait.
@OptIn(ExperimentalCoroutinesApi::class)
class PermissionRequestsTest {
    /** The OS: a state per permission, and dialogs or settings pages that stay open until the test answers them. */
    private class FakeSystem : SystemPermissions {
        override var checkable = true
        val states = mutableMapOf<PermissionKind, SystemPermissionState>().withDefault { SystemPermissionState.CAN_ASK }
        val targets = mutableMapOf<PermissionKind, SettingsTarget>()
        val shown = mutableListOf<String>()
        var answer = CompletableDeferred<SystemPermissionState>()

        override suspend fun state(permission: PermissionKind) = states.getValue(permission)
        override suspend fun request(permission: PermissionKind) = show("dialog $permission", permission)
        override suspend fun openSettings(permission: PermissionKind) = show("settings $permission", permission)
        override suspend fun settingsTarget(permission: PermissionKind) = targets[permission]

        private suspend fun show(what: String, permission: PermissionKind): SystemPermissionState {
            shown += what
            return answer.await().also { states[permission] = it; answer = CompletableDeferred() }
        }
    }

    private val system = FakeSystem()
    private val requests = PermissionRequests(system)

    private val mic = Permission.Microphone
    private val full = Permission.FullScreen

    // Steps as Any: assertEquals can't infer one type for steps of different permissions.
    private fun dialog(permission: Permission<*>): Any = PermissionStep.ShowDialog(permission)

    private fun settings(permission: Permission<AppSettings>): Any = PermissionStep.OpenSettings(permission, AppSettings)

    private fun settings(setting: FullScreenSetting): Any = PermissionStep.OpenSettings(full, setting)

    /** A request that answers its step with [goAhead], and records the step it got. */
    private suspend fun request(permission: Permission<*>, steps: MutableList<PermissionStep<*>>, goAhead: Boolean) =
        requests.request(permission) { step -> steps += step; goAhead }

    @Test fun eachStateHasItsStep() = runTest {
        assertEquals<Any?>(dialog(mic), requests.nextStep(mic))
        system.states[PermissionKind.MICROPHONE] = SystemPermissionState.BLOCKED
        assertEquals<Any?>(settings(mic), requests.nextStep(mic))
        system.states[PermissionKind.MICROPHONE] = SystemPermissionState.GRANTED
        assertNull(requests.nextStep(mic))
        system.states[PermissionKind.MICROPHONE] = SystemPermissionState.UNAVAILABLE
        assertNull(requests.nextStep(mic))

        system.states[PermissionKind.FULL_SCREEN] = SystemPermissionState.BLOCKED
        system.targets[PermissionKind.FULL_SCREEN] = SettingsTarget(FullScreenSetting.XIAOMI_SHOW_ON_LOCK_SCREEN, read = true)
        assertEquals<Any?>(settings(FullScreenSetting.XIAOMI_SHOW_ON_LOCK_SCREEN), requests.nextStep(full))
        // Granted, but a maker's switch Core couldn't read may still be off: its page is offered too.
        system.states[PermissionKind.FULL_SCREEN] = SystemPermissionState.GRANTED
        system.targets[PermissionKind.FULL_SCREEN] = SettingsTarget(FullScreenSetting.XIAOMI_SHOW_ON_LOCK_SCREEN, read = false)
        assertEquals<Any?>(settings(FullScreenSetting.XIAOMI_SHOW_ON_LOCK_SCREEN), requests.nextStep(full))
        // Read as on: nothing's left.
        system.targets.remove(PermissionKind.FULL_SCREEN)
        assertNull(requests.nextStep(full))
        assertEquals(emptyList(), system.shown)
    }

    @Test fun withoutCoresStartupHookNothingCanBeAsked() = runTest {
        system.checkable = false
        assertNull(requests.nextStep(mic))
        val steps = mutableListOf<PermissionStep<*>>()
        assertEquals(SystemPermissionState.UNAVAILABLE, request(mic, steps, true))
        assertEquals(emptyList(), steps)
    }

    @Test fun nothingToDoShowsNothing() = runTest {
        val steps = mutableListOf<PermissionStep<*>>()
        system.states[PermissionKind.MICROPHONE] = SystemPermissionState.GRANTED
        assertEquals(SystemPermissionState.GRANTED, request(mic, steps, true))
        system.states[PermissionKind.MICROPHONE] = SystemPermissionState.UNAVAILABLE
        assertEquals(SystemPermissionState.UNAVAILABLE, request(mic, steps, true))
        assertEquals(emptyList(), steps)
        assertEquals(emptyList(), system.shown)
    }

    @Test fun leavingTheStepShowsNothing() = runTest {
        val steps = mutableListOf<PermissionStep<*>>()
        assertEquals(SystemPermissionState.CAN_ASK, request(mic, steps, false))
        assertEquals(listOf(dialog(mic)), steps)
        assertEquals(emptyList(), system.shown)
    }

    @Test fun aRequestTakesOneStepAndTheNextRequestTakesTheNext() = runTest {
        val steps = mutableListOf<PermissionStep<*>>()
        val first = async { request(mic, steps, true) }
        runCurrent()
        system.answer.complete(SystemPermissionState.BLOCKED)
        // Refused for good: the request ends there, without opening the settings page.
        assertEquals(SystemPermissionState.BLOCKED, first.await())
        assertEquals(listOf("dialog MICROPHONE"), system.shown)

        val second = async { request(mic, steps, true) }
        runCurrent()
        system.answer.complete(SystemPermissionState.GRANTED)
        assertEquals(SystemPermissionState.GRANTED, second.await())
        assertEquals(listOf(dialog(mic), settings(mic)), steps)
        assertEquals(listOf("dialog MICROPHONE", "settings MICROPHONE"), system.shown)
    }

    @Test fun aStepLeftAsItWasIsOfferedAgainByTheNextRequest() = runTest {
        system.states[PermissionKind.MICROPHONE] = SystemPermissionState.BLOCKED
        val steps = mutableListOf<PermissionStep<*>>()
        repeat(2) {
            val flow = async { request(mic, steps, true) }
            runCurrent()
            system.answer.complete(SystemPermissionState.BLOCKED)
            assertEquals(SystemPermissionState.BLOCKED, flow.await())
        }
        assertEquals(listOf(settings(mic), settings(mic)), steps)
        assertEquals(listOf("settings MICROPHONE", "settings MICROPHONE"), system.shown)
    }

    @Test fun eachRequestOpensOneSettingWhenSeveralAreOff() = runTest {
        system.states[PermissionKind.FULL_SCREEN] = SystemPermissionState.BLOCKED
        system.targets[PermissionKind.FULL_SCREEN] = SettingsTarget(FullScreenSetting.ANDROID_FULL_SCREEN_INTENTS, read = true)
        val steps = mutableListOf<PermissionStep<*>>()
        val first = async { request(full, steps, true) }
        runCurrent()
        // Android's setting is on now; the maker's switch is still off.
        system.targets[PermissionKind.FULL_SCREEN] = SettingsTarget(FullScreenSetting.XIAOMI_SHOW_ON_LOCK_SCREEN, read = true)
        system.answer.complete(SystemPermissionState.BLOCKED)
        assertEquals(SystemPermissionState.BLOCKED, first.await())
        assertEquals(listOf("settings FULL_SCREEN"), system.shown)

        val second = async { request(full, steps, true) }
        runCurrent()
        system.targets.remove(PermissionKind.FULL_SCREEN)
        system.answer.complete(SystemPermissionState.GRANTED)
        assertEquals(SystemPermissionState.GRANTED, second.await())
        assertEquals(
            listOf(settings(FullScreenSetting.ANDROID_FULL_SCREEN_INTENTS), settings(FullScreenSetting.XIAOMI_SHOW_ON_LOCK_SCREEN)),
            steps,
        )
    }

    @Test fun aStepThatChangedIsNotTaken() = runTest {
        system.states[PermissionKind.MICROPHONE] = SystemPermissionState.BLOCKED
        // The app explained the dialog, but the permission is blocked now: nothing shows, and the next request offers the settings page.
        assertEquals(SystemPermissionState.BLOCKED, requests.takeStep(PermissionStep.ShowDialog(mic)))
        assertEquals(emptyList(), system.shown)
    }

    @Test fun requestsAskingTogetherShareOneDialog() = runTest {
        val a = async { request(mic, mutableListOf(), true) }
        val b = async { request(mic, mutableListOf(), true) }
        runCurrent()
        system.answer.complete(SystemPermissionState.CAN_ASK)
        // The one that waited got the refusal too, instead of a second dialog.
        assertEquals(SystemPermissionState.CAN_ASK, a.await())
        assertEquals(SystemPermissionState.CAN_ASK, b.await())
        assertEquals(listOf("dialog MICROPHONE"), system.shown)
    }

    @Test fun onlyOneThingShowsAtATimeAcrossPermissions() = runTest {
        val microphone = async { request(mic, mutableListOf(), true) }
        val notifications = async { request(Permission.Notifications, mutableListOf(), true) }
        runCurrent()
        assertEquals(listOf("dialog MICROPHONE"), system.shown)
        system.answer.complete(SystemPermissionState.GRANTED)
        runCurrent()
        assertEquals(listOf("dialog MICROPHONE", "dialog NOTIFICATIONS"), system.shown)
        system.answer.complete(SystemPermissionState.BLOCKED)
        assertEquals(SystemPermissionState.GRANTED, microphone.await())
        assertEquals(SystemPermissionState.BLOCKED, notifications.await())
    }

    /** CORE-103: a reload cancels the request while its dialog shows. The next one mustn't open a second dialog on top. */
    @Test fun aCancelledRequestsDialogStaysAndTheNextRequestGetsItsAnswer() = runTest {
        val first = launch { request(mic, mutableListOf(), true) }
        runCurrent()
        first.cancel()
        val second = async { request(mic, mutableListOf(), true) }
        runCurrent()
        assertEquals(listOf("dialog MICROPHONE"), system.shown)
        system.answer.complete(SystemPermissionState.BLOCKED)
        assertEquals(SystemPermissionState.BLOCKED, second.await())
        assertTrue(first.isCancelled)
        assertEquals(listOf("dialog MICROPHONE"), system.shown)
    }

    /** Compiles only while a step carries just its own permission's settings: no `else`, and no other permission's values. */
    @Test fun aStepCarriesOnlyItsOwnPermissionsSettings() = runTest {
        system.states[PermissionKind.FULL_SCREEN] = SystemPermissionState.BLOCKED
        system.targets[PermissionKind.FULL_SCREEN] = SettingsTarget(FullScreenSetting.VIVO_LOCK_SCREEN_DISPLAY, read = true)
        var named = ""
        requests.request(full) { step ->
            named = when (step) {
                is PermissionStep.ShowDialog -> "dialog"
                is PermissionStep.OpenSettings -> when (step.setting) {
                    FullScreenSetting.ANDROID_FULL_SCREEN_INTENTS -> "android"
                    FullScreenSetting.XIAOMI_SHOW_ON_LOCK_SCREEN -> "xiaomi"
                    FullScreenSetting.VIVO_LOCK_SCREEN_DISPLAY -> "vivo"
                }
            }
            false
        }
        assertEquals("vivo", named)

        system.states[PermissionKind.MICROPHONE] = SystemPermissionState.BLOCKED
        var setting: AppSettings? = null
        requests.request(mic) { step -> setting = (step as PermissionStep.OpenSettings).setting; false }
        assertEquals(AppSettings, setting)
    }

    @Test fun everyPermissionIsListedByItsName() {
        assertEquals(listOf("MICROPHONE", "NOTIFICATIONS", "FULL_SCREEN"), Permission.entries.map { it.name })
    }

    @Test fun appsSeeDeniedWhetherTheDialogOrSettingsComesNext() {
        assertEquals(PermissionState.GRANTED, SystemPermissionState.GRANTED.forApps())
        assertEquals(PermissionState.DENIED, SystemPermissionState.CAN_ASK.forApps())
        assertEquals(PermissionState.DENIED, SystemPermissionState.BLOCKED.forApps())
        assertEquals(PermissionState.UNAVAILABLE, SystemPermissionState.UNAVAILABLE.forApps())
    }

    @Test fun aDecisionCountsItsFirstAnswer() = runTest {
        val decision = StepDecision()
        decision.stop()
        decision.proceed()
        assertEquals(false, decision.await())
    }
}
