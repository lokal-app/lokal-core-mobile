package com.lokalapps.sdk.core.permissions

import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidPermissionStatesTest {
    @Test fun notificationsOnAreGranted() {
        assertEquals(SystemPermissionState.GRANTED, notificationState(enabled = true, promptable = true, declared = true) { SystemPermissionState.CAN_ASK })
        assertEquals(SystemPermissionState.GRANTED, notificationState(enabled = true, promptable = false, declared = true) { null })
    }

    @Test fun notificationsOffBeforeAndroid13AreBlocked() {
        assertEquals(SystemPermissionState.BLOCKED, notificationState(enabled = false, promptable = false, declared = true) { null })
    }

    @Test fun notificationsOffFromAndroid13FollowThePermission() {
        assertEquals(SystemPermissionState.CAN_ASK, notificationState(enabled = false, promptable = true, declared = true) { SystemPermissionState.CAN_ASK })
        assertEquals(SystemPermissionState.BLOCKED, notificationState(enabled = false, promptable = true, declared = true) { SystemPermissionState.BLOCKED })
        // Granted, but turned off in the app's notification settings.
        assertEquals(SystemPermissionState.BLOCKED, notificationState(enabled = false, promptable = true, declared = true) { SystemPermissionState.GRANTED })
    }

    @Test fun notificationsOffFromAndroid13WithoutTheManifestEntryAreUnavailable() {
        assertEquals(SystemPermissionState.UNAVAILABLE, notificationState(enabled = false, promptable = true, declared = false) { SystemPermissionState.CAN_ASK })
        // On, they're granted whatever the manifest says (an app targeting Android 12 or older on Android 13).
        assertEquals(SystemPermissionState.GRANTED, notificationState(enabled = true, promptable = true, declared = false) { null })
    }

    @Test fun fullScreenFollowsTheAndroidVersionTheManifestAndTheSetting() {
        fun state(sdk: Int, declared: Boolean, allowed: Boolean) =
            fullScreenState(sdk, declared, allowed = { allowed }, vendorAllows = { true })
        assertEquals(SystemPermissionState.GRANTED, state(sdk = 28, declared = false, allowed = false))
        assertEquals(SystemPermissionState.UNAVAILABLE, state(sdk = 33, declared = false, allowed = true))
        assertEquals(SystemPermissionState.UNAVAILABLE, state(sdk = 34, declared = false, allowed = true))
        assertEquals(SystemPermissionState.GRANTED, state(sdk = 33, declared = true, allowed = false))
        assertEquals(SystemPermissionState.GRANTED, state(sdk = 34, declared = true, allowed = true))
        assertEquals(SystemPermissionState.BLOCKED, state(sdk = 34, declared = true, allowed = false))
    }

    @Test fun aPhoneMakersSwitchOffBlocksFullScreenAndroidAllows() {
        // Android 12 on MIUI: declared, so Android allows it, but MIUI's own switch is off.
        assertEquals(SystemPermissionState.BLOCKED, fullScreenState(31, declared = true, allowed = { true }, vendorAllows = { false }))
        assertEquals(SystemPermissionState.BLOCKED, fullScreenState(28, declared = false, allowed = { true }, vendorAllows = { false }))
        assertEquals(SystemPermissionState.BLOCKED, fullScreenState(34, declared = true, allowed = { true }, vendorAllows = { false }))
        assertEquals(SystemPermissionState.GRANTED, fullScreenState(31, declared = true, allowed = { true }, vendorAllows = { true }))
    }

    @Test fun theMakersSwitchesAreNotReadWhenAndroidBlocks() {
        val unlisted = fullScreenState(31, declared = false, allowed = { true }, vendorAllows = { error("read") })
        assertEquals(SystemPermissionState.UNAVAILABLE, unlisted)
        val switchedOff = fullScreenState(34, declared = true, allowed = { false }, vendorAllows = { error("read") })
        assertEquals(SystemPermissionState.BLOCKED, switchedOff)
    }

    @Test fun theSwitchLeftToCheckIsAndroidsFirstThenTheMakers() {
        fun target(
            declared: Boolean = true,
            android: Boolean = true,
            vendor: FullScreenSetting? = FullScreenSetting.XIAOMI_SHOW_ON_LOCK_SCREEN,
            reads: Boolean?,
            checked: Boolean = false,
        ) = fullScreenTarget(34, { declared }, { android }, vendor, { reads }, { checked })?.let { it.setting to it.read }
        assertEquals(FullScreenSetting.ANDROID_FULL_SCREEN_INTENTS to true, target(android = false, reads = false))
        assertEquals(FullScreenSetting.XIAOMI_SHOW_ON_LOCK_SCREEN to true, target(reads = false))
        assertEquals(null, target(reads = true))
        // Unlisted in the manifest: no switch helps.
        assertEquals(null, target(declared = false, android = false, reads = false))
        // Another maker: nothing once Android allows it.
        assertEquals(null, target(vendor = null, reads = true))
        assertEquals(FullScreenSetting.ANDROID_FULL_SCREEN_INTENTS to true, target(vendor = null, android = false, reads = true))
    }

    @Test fun aMakersSwitchCoreCantReadIsCheckedOnce() {
        fun target(checked: Boolean) = fullScreenTarget(
            31, { true }, { true }, FullScreenSetting.VIVO_LOCK_SCREEN_DISPLAY, { null }, { checked },
        )?.let { it.setting to it.read }
        // May be off: the user is asked to check it, until they've been to its page.
        assertEquals(FullScreenSetting.VIVO_LOCK_SCREEN_DISPLAY to false, target(checked = false))
        assertEquals(null, target(checked = true))
    }

    @Test fun xiaomiAndVivoAreKnownByTheirManufacturer() {
        assertEquals(FullScreenVendor.XIAOMI, fullScreenVendor("Xiaomi"))
        assertEquals(FullScreenVendor.XIAOMI, fullScreenVendor("POCO"))
        assertEquals(FullScreenVendor.XIAOMI, fullScreenVendor("Redmi"))
        assertEquals(FullScreenVendor.VIVO, fullScreenVendor("vivo"))
        assertEquals(FullScreenVendor.VIVO, fullScreenVendor("iQOO"))
        assertEquals(FullScreenVendor.OTHER, fullScreenVendor("samsung"))
        assertEquals(FullScreenVendor.OTHER, fullScreenVendor(""))
    }

    @Test fun onlyASwitchReadAsOffBlocks() {
        assertEquals(true, vendorSwitchesAllow(true, true))
        assertEquals(true, vendorSwitchesAllow(null, null))
        assertEquals(true, vendorSwitchesAllow(true, null))
        assertEquals(false, vendorSwitchesAllow(true, false))
        assertEquals(false, vendorSwitchesAllow(null, false))
    }

    @Test fun aSwitchThatCantBeReadIsUnknownOnlyWhereTheMakersAppIs() {
        // Read: the app isn't asked about.
        assertEquals(true, switchOnPhone(true) { error("not asked") })
        assertEquals(false, switchOnPhone(false) { error("not asked") })
        // Not read, on a phone with the maker's app: unknown.
        assertEquals(null, switchOnPhone(null) { true })
        // Not read, on a phone without it: there's no switch, so nothing is off.
        assertEquals(true, switchOnPhone(null) { false })
    }
}
