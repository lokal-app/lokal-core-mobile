// Used only when this project builds on its own (the iOS framework build).
// On Android, the app's settings.gradle includes this project, and the app's settings apply instead.
// lokalMavenRepositories lists the Maven folders inside each SDK's npm package, comma-separated.
// Maven Local, when asked for, answers only for Lokal's own groups: whatever else is in ~/.m2 is never used.
// Lokal's Maven repository, where Core and the Lokal SDKs are published, comes after both and answers only for those groups too.
pluginManagement {
    repositories {
        providers.gradleProperty("lokalMavenRepositories").orNull.orEmpty().split(',').filter(String::isNotBlank).forEach { folder -> maven { url = java.io.File(folder).toURI() } }
        if (providers.gradleProperty("lokalUseMavenLocal").orNull?.toBooleanStrictOrNull() == true) mavenLocal { content { includeGroupByRegex("com\\.lokalapps(\\..*)?") } }
        maven { url = java.net.URI("https://lokal-app.github.io/maven"); content { includeGroupByRegex("com\\.lokalapps(\\..*)?") } }
        google()
        mavenCentral()
        gradlePluginPortal()
    }

    plugins {
        id("org.jetbrains.kotlin.multiplatform") version "2.4.10"
        id("com.android.library") version "8.13.2"
    }
}

// Core's settings plugin and each Lokal SDK's. Naming an SDK here puts its jar on the settings classpath, where Core's
// host plugin (build.gradle.kts) finds the SDK's hooks and nests the SDK's block into lokalSdkHost. Core's config plugin
// writes these lines at prebuild; on Android it writes the same lines into the app's android/settings.gradle.
plugins {
    // lokal: SDK settings plugins
}

dependencyResolutionManagement {
    repositories {
        providers.gradleProperty("lokalMavenRepositories").orNull.orEmpty().split(',').filter(String::isNotBlank).forEach { folder -> maven { url = java.io.File(folder).toURI() } }
        if (providers.gradleProperty("lokalUseMavenLocal").orNull?.toBooleanStrictOrNull() == true) mavenLocal { content { includeGroupByRegex("com\\.lokalapps(\\..*)?") } }
        maven { url = java.net.URI("https://lokal-app.github.io/maven"); content { includeGroupByRegex("com\\.lokalapps(\\..*)?") } }
        google()
        mavenCentral()
    }
}

rootProject.name = "lokal-kmp-host"
