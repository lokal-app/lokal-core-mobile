@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.lokalapps.sdk.core.permissions

import com.lokalapps.sdk.core.logging.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A permission Core can check and ask for, on Android and iOS: [Microphone], [Notifications] or [FullScreen].
 * [S] is the settings a step of it can open, so a step never carries another permission's setting: the microphone's
 * and notifications' steps open [AppSettings], and full screen's open one of [FullScreenSetting].
 */
sealed class Permission<out S : PermissionSetting>(internal val kind: PermissionKind) {
    /** The permission's name, such as "MICROPHONE", for logs and for bridges to other languages. */
    val name: String get() = kind.name

    /**
     * Recording audio: Android's `RECORD_AUDIO`, iOS's microphone access. On iOS, Core's `core-permissions-microphone`
     * module answers it, so apps that never record don't contain the microphone's API. The SDK that needs it brings the
     * module, which gets installed at startup; without it, the state is UNAVAILABLE.
     */
    object Microphone : Permission<AppSettings>(PermissionKind.MICROPHONE) {
        override fun setting(target: PermissionSetting?) = AppSettings
    }

    /** Showing notifications: Android's `POST_NOTIFICATIONS` (Android 13 and newer) and the app's notification setting, iOS's notification authorization. */
    object Notifications : Permission<AppSettings>(PermissionKind.NOTIFICATIONS) {
        override fun setting(target: PermissionSetting?) = AppSettings
    }

    /**
     * Opening a screen over the lock screen from a notification, such as an incoming call. Android needs the manifest to
     * list `USE_FULL_SCREEN_INTENT`, and Android 14 and newer let the user turn it off. Xiaomi and vivo phones add their
     * own "show on lock screen" switch, which Core reads too. There's no OS dialog: only settings pages turn it on.
     * Always granted on iOS.
     */
    object FullScreen : Permission<FullScreenSetting>(PermissionKind.FULL_SCREEN) {
        // Core's platform code always names the page for full screen; Android's own is the one every phone has.
        override fun setting(target: PermissionSetting?) = target as? FullScreenSetting ?: FullScreenSetting.ANDROID_FULL_SCREEN_INTENTS
    }

    /** [target], the page Core's platform code would open, as this permission's own setting. */
    internal abstract fun setting(target: PermissionSetting?): S

    override fun toString() = name

    companion object {
        /** Every permission. */
        val entries: List<Permission<PermissionSetting>> get() = listOf(Microphone, Notifications, FullScreen)
    }
}

/**
 * Core's own name for each [Permission], for its platform code and its permission modules, which don't need to know
 * a permission's settings.
 */
@CoreModuleApi
enum class PermissionKind { MICROPHONE, NOTIFICATIONS, FULL_SCREEN }

/**
 * A settings page a [PermissionStep] opens, so the app can say what to turn on, in its own words and language. Each
 * [Permission] has its own: [AppSettings] or [FullScreenSetting].
 */
sealed interface PermissionSetting

/** The OS's own page for the app, which lists its permissions together: the microphone's and notifications' are there. */
object AppSettings : PermissionSetting {
    override fun toString() = "APP_SETTINGS"
}

/** The settings [Permission.FullScreen] needs. The labels below are the English ones on the phone. */
enum class FullScreenSetting : PermissionSetting {
    /** Android 14 and newer: "Allow full screen intents", on the app's "Full screen intents" page. */
    ANDROID_FULL_SCREEN_INTENTS,
    /** Xiaomi, Redmi and POCO: "Show on Lock screen", on the app's "Other permissions" page. */
    XIAOMI_SHOW_ON_LOCK_SCREEN,
    /** vivo and iQOO: "Lock screen display", on the app's permission page in i Manager. */
    VIVO_LOCK_SCREEN_DISPLAY,
}

/**
 * The one thing the user can do next for [permission], handed to the app by [Permissions.request] before Core does
 * anything, so the app can show its own education first: a [ShowDialog] or an [OpenSettings]. [S] is the permission's
 * own settings. Steps are equal when they're the same kind, for the same permission and setting.
 */
sealed class PermissionStep<out S : PermissionSetting>(val permission: Permission<S>) {
    /** On "go ahead", Core shows the OS dialog. */
    class ShowDialog<out S : PermissionSetting>(permission: Permission<S>) : PermissionStep<S>(permission)

    /**
     * On "go ahead", Core opens the page of [setting], where the user turns it on. Core knows it's off, except for a
     * phone maker's switch it couldn't read (Xiaomi's and vivo's lock-screen switch on some ROM versions), which may
     * already be on: that one is offered until the user has been to its page once on this ROM build.
     */
    class OpenSettings<out S : PermissionSetting>(permission: Permission<S>, val setting: S) : PermissionStep<S>(permission)

    private val settingOrNull: PermissionSetting? get() = (this as? OpenSettings<*>)?.setting

    override fun equals(other: Any?) = other is PermissionStep<*> && this::class == other::class &&
        permission == other.permission && settingOrNull == other.settingOrNull
    override fun hashCode() = listOf(this is ShowDialog<*>, permission, settingOrNull).hashCode()
    override fun toString() = when (this) {
        is ShowDialog -> "ShowDialog($permission)"
        is OpenSettings -> "OpenSettings($permission, $setting)"
    }
}

/** The app's side of [Permissions.request] from Swift, which can't pass a suspending function. */
interface PermissionGuide<S : PermissionSetting> {
    /**
     * Shows the app's education for [step], then answers through [decision]: `proceed()` for Core to take the step,
     * `stop()` to leave it. Called on the main thread, once per request; answer whenever the user has decided.
     */
    fun onStep(step: PermissionStep<S>, decision: StepDecision)
}

/** The app's answer to one [PermissionStep]. The first answer counts; later ones are ignored. */
class StepDecision internal constructor() {
    private val answer = CompletableDeferred<Boolean>()

    /** Core takes the step: shows the dialog or opens the page. */
    fun proceed() { answer.complete(true) }

    /** Core leaves the step, and [Permissions.request] returns the state. */
    fun stop() { answer.complete(false) }

    internal suspend fun await(): Boolean = answer.await()
}

/** Where a permission stands. How to turn it on is [Permissions.request]'s job, one [PermissionStep] at a time. */
enum class PermissionState {
    GRANTED,
    /** Not granted, and the user can turn it on: through the OS dialog or a settings page, whichever [Permissions.request] offers. */
    DENIED,
    /**
     * Not granted, and nothing can grant it in this build of the app: no prompt shows and no setting turns it on. The app
     * isn't set up for it, which is a fix in the app's build, not something to ask the user. On Android, the app's
     * manifest doesn't list the permission. On iOS, the Core module that answers it isn't in the app (for the
     * microphone, `core-permissions-microphone`, which the SDK that needs it brings), or the app's Info.plist has no
     * purpose string for it. Core reports it as unexpected.
     */
    UNAVAILABLE,
}

/**
 * Where a permission stands for Core itself, which also needs to know whether the OS can still show its dialog, to
 * pick the next [PermissionStep]. Core's platform code and its permission modules answer with it.
 */
@CoreModuleApi
enum class SystemPermissionState {
    GRANTED,
    /** Not granted, and the OS can still show its prompt. */
    CAN_ASK,
    /** Not granted, and the OS won't ask: only a settings page can turn it on. */
    BLOCKED,
    /** Not granted, and nothing can grant it in this build of the app: [PermissionState.UNAVAILABLE]. */
    UNAVAILABLE;

    /** What apps see: they needn't know whether the dialog or a settings page comes next. */
    internal fun forApps(): PermissionState = when (this) {
        GRANTED -> PermissionState.GRANTED
        CAN_ASK, BLOCKED -> PermissionState.DENIED
        UNAVAILABLE -> PermissionState.UNAVAILABLE
    }
}

/**
 * Checks and asks for permissions, for any SDK and for the app.
 *
 * [state] says, without asking, where a permission stands. [request] takes the one step it needs next, the OS dialog
 * or a settings page, and returns the state afterwards. It can hand the app that [PermissionStep] first: the app shows
 * its own education and answers go ahead or leave it. A request never takes more than one step.
 *
 * One dialog or settings page shows at a time, for every SDK and the app. Flows waiting on the same step while it shows
 * get its answer instead of a second dialog. A flow cancelled while a dialog shows stops waiting, but the dialog stays
 * until the user answers. Each function runs on the main thread itself, so it can be called from any thread.
 */
object Permissions {
    private val requests by lazy { PermissionRequests(systemPermissions) }

    /** [permission]'s state now, without asking. */
    suspend fun state(permission: Permission<*>): PermissionState = onMain { requests.state(permission.kind).forApps() }

    /**
     * The step [request] would take, without asking: null when there's nothing the user can do, because it's granted
     * or UNAVAILABLE ([state] says which). For Core's own bridges, like [takeStep]; apps use [state] and [request].
     */
    @CoreModuleApi
    suspend fun <S : PermissionSetting> nextStep(permission: Permission<S>): PermissionStep<S>? =
        onMain { requests.nextStep(permission) }

    /**
     * Takes the one step [permission] needs next, the OS dialog or a settings page, and returns the state once the
     * user is done with it. With nothing to do (granted, or the app isn't set up for it), returns the state at once.
     * Call it after the user chose to, such as with a tap, since it can open a settings page. A permission that needs
     * more than one step, such as full screen on a Xiaomi phone, takes one per call.
     */
    suspend fun request(permission: Permission<*>): PermissionState = request(permission) { true }

    /**
     * [request], asking the app first: calls [onStep] once with the step it's about to take, and takes it only when
     * [onStep] returns true. [onStep] shows the app's education and returns the user's answer: true to go ahead, false
     * to leave it. Not called when there's nothing to do. The step's setting is one of [permission]'s own.
     *
     * Returns the state afterwards: GRANTED when everything's on, DENIED when something's still off (the next call
     * offers what's left), or UNAVAILABLE when the app isn't set up for it.
     */
    @kotlin.native.HiddenFromObjC
    suspend fun <S : PermissionSetting> request(
        permission: Permission<S>,
        onStep: suspend (PermissionStep<S>) -> Boolean,
    ): PermissionState = onMain { requests.request(permission, onStep).forApps() }

    /** [request] with the app asked first, for Swift: [guide] gets the step with a [StepDecision] to answer through. */
    suspend fun <S : PermissionSetting> request(permission: Permission<S>, guide: PermissionGuide<S>): PermissionState =
        request(permission) { step -> StepDecision().also { guide.onStep(step, it) }.await() }

    /**
     * Takes [step] if it's still [permission][PermissionStep.permission]'s step, and returns the state afterwards:
     * what [request] does after a "go ahead". A step that changed while the app explained it isn't taken. For Core's
     * own bridges, which ask the app in another language between [nextStep] and this.
     */
    @CoreModuleApi
    suspend fun takeStep(step: PermissionStep<*>): PermissionState = onMain { requests.takeStep(step).forApps() }

    /**
     * Gives Core the OS code for [permission] from the module that has it, such as `core-permissions-microphone` for MICROPHONE on
     * iOS. A later call replaces it. Any thread. Android has its own code for every permission and never asks a module.
     */
    @CoreModuleApi
    fun provide(permission: PermissionKind, module: PermissionModule) {
        val slot = requireNotNull(permissionModules[permission]) { "Core has $permission itself; no module provides it" }
        slot.provided = module
    }

    private suspend fun <T> onMain(block: suspend () -> T): T = withContext(Dispatchers.Main.immediate) { block() }
}

/** The setting Core would open for a permission, and whether Core could read it. */
internal class SettingsTarget(val setting: FullScreenSetting, val read: Boolean)

/** The OS's permissions. Tests replace them with a fake. */
internal interface SystemPermissions {
    /** Whether anything can be checked: false on Android when Core's startup hook didn't run. */
    val checkable: Boolean
    /** The state now. Never asks the user. */
    suspend fun state(permission: PermissionKind): SystemPermissionState
    /** Shows the OS dialog and returns the state after the user's answer, or at once when the OS won't ask now. */
    suspend fun request(permission: PermissionKind): SystemPermissionState
    /** Opens the permission's settings page and returns the state once the user is back. */
    suspend fun openSettings(permission: PermissionKind): SystemPermissionState
    /** The setting [openSettings] would take the user to, when Core knows it, or null when there's none left to check. */
    suspend fun settingsTarget(permission: PermissionKind): SettingsTarget?
}

/** Each platform's real permissions. */
internal expect val systemPermissions: SystemPermissions

/**
 * Works out each permission's step, and takes steps one at a time for all permissions: Android shows one dialog screen
 * at a time. A flow that waited while the same step showed gets its answer, a refusal included, instead of a second
 * dialog.
 *
 * The lock is held while a dialog or page shows, even when the flow that opened it is cancelled (a JS reload, a closed
 * screen): it's still on screen, so a second one mustn't open on top.
 */
internal class PermissionRequests(private val system: SystemPermissions) {
    private val showing = Mutex()
    /** How many times each permission and action was taken, so a flow that waited knows it was taken meanwhile. */
    private val taken = mutableMapOf<Pair<PermissionKind, Boolean>, Int>()

    suspend fun state(permission: PermissionKind): SystemPermissionState = system.state(permission)

    suspend fun <S : PermissionSetting> nextStep(permission: Permission<S>): PermissionStep<S>? {
        if (!system.checkable) return null
        val target = system.settingsTarget(permission.kind)
        return when (system.state(permission.kind)) {
            SystemPermissionState.UNAVAILABLE -> null
            SystemPermissionState.CAN_ASK -> PermissionStep.ShowDialog(permission)
            SystemPermissionState.BLOCKED -> PermissionStep.OpenSettings(permission, permission.setting(target?.setting))
            // Granted, but a maker's switch Core couldn't read may still be off.
            SystemPermissionState.GRANTED ->
                target?.takeIf { !it.read }?.let { PermissionStep.OpenSettings(permission, permission.setting(it.setting)) }
        }
    }

    /** Takes at most one step: the one the permission needs now, when [onStep] agrees to it. */
    suspend fun <S : PermissionSetting> request(
        permission: Permission<S>,
        onStep: suspend (PermissionStep<S>) -> Boolean,
    ): SystemPermissionState {
        val step = nextStep(permission)
        return if (step != null && onStep(step)) takeStep(step) else stateOrUnavailable(permission.kind)
    }

    suspend fun takeStep(step: PermissionStep<*>): SystemPermissionState {
        val kind = step.permission.kind
        val dialog = step is PermissionStep.ShowDialog<*>
        val key = kind to dialog
        val seen = taken[key] ?: 0
        showing.withLock {
            // Changed while the app explained it, or taken by another flow while this one waited (its answer is this
            // one's too): nothing more is shown.
            if (nextStep(step.permission) == step && (taken[key] ?: 0) == seen) {
                withContext(NonCancellable) {
                    Log.i { "Taking $step" }
                    val after = if (dialog) system.request(kind) else system.openSettings(kind)
                    taken[key] = seen + 1
                    Log.i { "After $step: $after" }
                }
            }
        }
        return stateOrUnavailable(kind)
    }

    private suspend fun stateOrUnavailable(permission: PermissionKind): SystemPermissionState =
        if (system.checkable) system.state(permission) else SystemPermissionState.UNAVAILABLE
}
