package com.lokalapps.sdk.core.permissions

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import com.lokalapps.sdk.core.logging.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Phone makers whose own switches can stop a full-screen screen even when Android allows it. */
internal enum class FullScreenVendor {
    /** MIUI and HyperOS, on Xiaomi, Redmi and POCO phones. */
    XIAOMI,
    /** Funtouch OS and OriginOS, on vivo and iQOO phones. */
    VIVO,
    OTHER,
}

/** A maker's lock-screen switch that Core reads, by the name it's reported under. */
internal enum class UnreadableSwitch(val vendor: FullScreenVendor, val key: String) {
    XIAOMI_SHOW_WHEN_LOCKED(FullScreenVendor.XIAOMI, "app_op_10020"),
    VIVO_LOCK_SCREEN(FullScreenVendor.VIVO, "control_locked_screen_action"),
}

/** The maker of a phone whose `Build.MANUFACTURER` is [manufacturer]. */
internal fun fullScreenVendor(manufacturer: String): FullScreenVendor = when (manufacturer.trim().lowercase()) {
    "xiaomi", "redmi", "poco" -> FullScreenVendor.XIAOMI
    "vivo", "iqoo" -> FullScreenVendor.VIVO
    else -> FullScreenVendor.OTHER
}

/**
 * Whether a maker's switches allow full screen: false only when one of them reads as off. A switch that can't be read
 * (another ROM version, a phone without it, a refused read) doesn't block, so Android's answer stands.
 */
internal fun vendorSwitchesAllow(vararg switches: Boolean?): Boolean = switches.none { it == false }

/**
 * A maker's switch as the phone has it: [read] when it could be read. One that couldn't (null) is unknown on a phone
 * with the maker's app that holds it, and isn't there at all on a phone without that app, such as vivo's international
 * builds and Xiaomi's phones without MIUI: nothing can turn it off there, so it's as good as on.
 */
internal fun switchOnPhone(read: Boolean?, makerAppInstalled: () -> Boolean): Boolean? =
    read ?: if (makerAppInstalled()) null else true

/**
 * The switch Xiaomi and vivo add for showing a screen over the lock screen, which a full-screen screen such as an
 * incoming call needs. Their background pop-up switch isn't checked: a full-screen notification on an unlocked phone
 * shows as a heads-up instead. Neither maker documents the switch: Xiaomi's is an app op with its own code, read
 * through a hidden AppOpsManager method; vivo's is a row in its permission manager's provider. Each read falls back to
 * "unknown" rather than failing, and an unknown switch doesn't block, so Core may say GRANTED while the switch is off:
 * each unreadable switch is reported ([reportUnreadable]) to show which phones and ROM versions that happens on.
 *
 * Not every phone of theirs has the switch. It's kept by an app of the maker's (MIUI's Security, vivo's permission
 * manager or i Manager), and on a phone without that app there's no switch and no page for it: [read] says on, and
 * nothing is reported.
 */
internal object VendorFullScreen {
    val vendor: FullScreenVendor by lazy { fullScreenVendor(Build.MANUFACTURER.orEmpty()) }

    /** The maker's switch, as a [PermissionStep] names it. Null on other phones. */
    val setting: FullScreenSetting? get() = when (vendor) {
        FullScreenVendor.XIAOMI -> FullScreenSetting.XIAOMI_SHOW_ON_LOCK_SCREEN
        FullScreenVendor.VIVO -> FullScreenSetting.VIVO_LOCK_SCREEN_DISPLAY
        FullScreenVendor.OTHER -> null
    }

    /** Whether the maker's switches allow full screen. True on other phones, and when a switch can't be read. */
    fun allows(context: Context): Boolean = vendorSwitchesAllow(read(context))
        .also { if (!it) Log.i { "Full screen is off in ${vendor.name.lowercase()}'s own permission settings" } }

    /**
     * Whether the user has been sent to the page of the maker's switch, which Core can't read, on this ROM build: from
     * then on Core takes it as checked and stops asking. A ROM update can reset the maker's settings, so it's asked
     * again then.
     */
    fun checked(context: Context): Boolean = try {
        checkedFile(context)?.takeIf { it.exists() }?.readText() == Build.VERSION.INCREMENTAL.orEmpty()
    } catch (e: Exception) {
        Log.w { "Can't read whether the lock-screen switch was checked: $e" }
        false
    }

    /** Records that the user has been sent to the page of the maker's switch on this ROM build. */
    fun markChecked(context: Context) {
        val file = checkedFile(context) ?: return
        try {
            file.writeText(Build.VERSION.INCREMENTAL.orEmpty())
            Log.i { "The user was sent to check ${vendor.name.lowercase()}'s lock-screen switch, which Core can't read" }
        } catch (e: Exception) {
            Log.w { "Can't save that the lock-screen switch was checked: $e" }
        }
    }

    /** An app file outside backups (a restore to another phone mustn't carry it), per switch. */
    private fun checkedFile(context: Context): File? {
        val switch = when (vendor) {
            FullScreenVendor.XIAOMI -> UnreadableSwitch.XIAOMI_SHOW_WHEN_LOCKED
            FullScreenVendor.VIVO -> UnreadableSwitch.VIVO_LOCK_SCREEN
            FullScreenVendor.OTHER -> return null
        }
        return File(context.noBackupFilesDir, "com.lokalapps.sdk.core.full_screen_checked.${switch.key}")
    }

    /**
     * The maker's switch: on, off, or null when it can't be read. True on other phones, and on a phone of the maker's
     * that doesn't have the switch ([switchOnPhone]).
     */
    fun read(context: Context): Boolean? {
        val (switch, read) = when (vendor) {
            FullScreenVendor.XIAOMI -> UnreadableSwitch.XIAOMI_SHOW_WHEN_LOCKED to xiaomiOp(context, XIAOMI_SHOW_WHEN_LOCKED)
            FullScreenVendor.VIVO -> UnreadableSwitch.VIVO_LOCK_SCREEN to vivoSwitch(context, VIVO_LOCK_SCREEN)
            FullScreenVendor.OTHER -> return true
        }
        return switchOnPhone(read.on) { makerAppInstalled(context) }.also { onPhone ->
            when {
                read.on != null -> Unit
                onPhone == null -> reportUnreadable(switch, read.why, read.cause)
                absent.add(switch) -> Log.i {
                    "This ${vendor.name.lowercase()} phone has no lock-screen switch (${switch.key}): the app that keeps it isn't installed"
                }
            }
        }
    }

    /**
     * Whether an app that keeps the maker's switch is on the phone: one of those its pages are in. Core's manifest
     * lists them in <queries>, so Android 11 and newer answer. An answer that fails counts as installed, which leaves
     * the switch unknown.
     */
    private fun makerAppInstalled(context: Context): Boolean =
        settingsIntents(context.packageName).mapNotNull { it.component?.packageName }.distinct().any { maker ->
            try {
                context.packageManager.getPackageInfo(maker, 0)
                true
            } catch (e: PackageManager.NameNotFoundException) {
                false
            } catch (e: Exception) {
                Log.w { "Can't tell whether $maker is installed: $e" }
                true
            }
        }

    /** The maker's pages for its switches, the likeliest first. Empty on other phones. */
    fun settingsIntents(packageName: String): List<Intent> = when (vendor) {
        FullScreenVendor.XIAOMI -> listOf(
            Intent("miui.intent.action.APP_PERM_EDITOR")
                .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                .putExtra("extra_pkgname", packageName),
            Intent("miui.intent.action.APP_PERM_EDITOR")
                .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.AppPermissionsEditorActivity")
                .putExtra("extra_pkgname", packageName),
        )
        FullScreenVendor.VIVO -> listOf(
            Intent().setClassName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.SoftPermissionDetailActivity")
                .putExtra("packagename", packageName),
            Intent().setClassName("com.iqoo.secure", "com.iqoo.secure.safeguard.SoftPermissionDetailActivity")
                .putExtra("packagename", packageName),
        )
        FullScreenVendor.OTHER -> emptyList()
    }

    /** What reading a switch gave: [on], or null with [why] it couldn't be read. */
    private class Read(val on: Boolean?, val why: String = "", val cause: Throwable? = null)

    /** Xiaomi's app op [op] for this app: on, off, or why it can't be read. */
    private fun xiaomiOp(context: Context, op: Int): Read = try {
        val ops = context.getSystemService(AppOpsManager::class.java)
        if (ops == null) {
            Read(null, "no_app_ops")
        } else {
            val check = AppOpsManager::class.java.getMethod(
                "checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java,
            )
            Read((check.invoke(ops, op, Process.myUid(), context.packageName) as Int) == AppOpsManager.MODE_ALLOWED)
        }
    } catch (e: Exception) {
        // NoSuchMethodException when Android blocks the hidden method; anything else is the ROM's.
        Read(null, if (e is NoSuchMethodException) "method_blocked" else "failed", e)
    }

    /** vivo's switch in [table] for this app: on, off, or why it can't be read. */
    private fun vivoSwitch(context: Context, table: String): Read = try {
        val rows = context.contentResolver.query(
            Uri.parse("content://$VIVO_PROVIDER/$table"), null, "pkgname = ?", arrayOf(context.packageName), null,
        )
        if (rows == null) {
            Read(null, "no_provider")
        } else {
            rows.use {
                val column = it.getColumnIndex("currentstate")
                when {
                    column < 0 -> Read(null, "no_column")
                    !it.moveToFirst() -> Read(null, "no_row")
                    // 0 is allowed; anything else is off.
                    else -> Read(it.getInt(column) == 0)
                }
            }
        }
    } catch (e: Exception) {
        // A SecurityException when vivo's provider refuses the read. On a phone without vivo's permission manager,
        // another app may answer at its address and not know the table.
        Read(null, if (e is SecurityException) "refused" else "failed", e)
    }

    /** The switches reported unreadable in this run, and those found not to be on the phone. */
    private val reported: MutableSet<UnreadableSwitch> = ConcurrentHashMap.newKeySet()
    private val absent: MutableSet<UnreadableSwitch> = ConcurrentHashMap.newKeySet()

    /**
     * Reports [switch] as unreadable, [why] (`no_app_ops`, `method_blocked`, `no_provider`, `no_column`, `no_row`,
     * `refused` or `failed`): `full_screen_vendor_unreadable`, a non-fatal, with the phone's maker, model and ROM build,
     * so failures can be told apart by ROM version. Once per switch in a run, since every later read fails the same way.
     */
    internal fun reportUnreadable(
        switch: UnreadableSwitch,
        why: String,
        cause: Throwable? = null,
        device: () -> Map<String, String> = ::deviceKeys,
    ) {
        val message = "Can't read ${switch.vendor.name.lowercase()}'s lock-screen switch (${switch.key}): $why. Full screen may be off."
        if (!reported.add(switch)) return Log.w { "$message ${cause ?: ""}" }
        Log.unexpected(
            "full_screen_vendor_unreadable",
            mapOf("vendor" to switch.vendor.name.lowercase(), "switch" to switch.key, "why" to why) + device(),
            cause,
        ) { message }
    }

    /**
     * Reports that none of the maker's pages for its switch opened, on a phone that has the maker's app: the pages
     * have other names on this ROM build. `full_screen_vendor_page_missing`, a non-fatal, with the phone's maker,
     * model and ROM build.
     */
    internal fun reportPageMissing(device: () -> Map<String, String> = ::deviceKeys) {
        Log.unexpected("full_screen_vendor_page_missing", mapOf("vendor" to vendor.name.lowercase()) + device()) {
            "None of ${vendor.name.lowercase()}'s pages for its lock-screen switch opened. The user got the app's own page."
        }
    }

    /** Tests reset them. */
    internal fun resetReported() {
        reported.clear()
        absent.clear()
    }

    /** The phone and its ROM build, from public fields: Xiaomi's and vivo's builds name their ROM version. */
    private fun deviceKeys(): Map<String, String> = mapOf(
        "manufacturer" to Build.MANUFACTURER.orEmpty(),
        "model" to Build.MODEL.orEmpty(),
        "rom_build" to Build.DISPLAY.orEmpty(),
        "rom_incremental" to Build.VERSION.INCREMENTAL.orEmpty(),
        "sdk" to Build.VERSION.SDK_INT.toString(),
    )

    // MIUI's own app op: "Show on Lock screen".
    private const val XIAOMI_SHOW_WHEN_LOCKED = 10020

    // vivo's permission manager: "Lock screen display".
    // Core's manifest lists the provider in <queries>, so Android 11 and newer let it be found.
    private const val VIVO_PROVIDER = "com.vivo.permissionmanager.provider.permission"
    private const val VIVO_LOCK_SCREEN = "control_locked_screen_action"
}
