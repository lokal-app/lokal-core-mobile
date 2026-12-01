package com.lokalapps.sdk.core.app

/**
 * The app an SDK runs inside. Core keeps it up to date from app start, so SDKs never ask the app
 * for it. Each platform adds what SDKs need there: the visible Activity on Android,
 * the top view controller on iOS.
 */
expect object HostApp
