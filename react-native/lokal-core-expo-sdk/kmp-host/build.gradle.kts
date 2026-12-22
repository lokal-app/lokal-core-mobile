import com.android.build.gradle.LibraryExtension
import com.lokalapps.sdk.core.buildtools.CommonMainDependency
import com.lokalapps.sdk.core.buildtools.CorePermission
import com.lokalapps.sdk.core.buildtools.DependencyVisibility
import com.lokalapps.sdk.core.buildtools.LokalSdkHostExtension
import com.lokalapps.sdk.core.buildtools.ModuleContribution
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework
// lokal: SDK imports

// The app's one Kotlin project. Every Lokal SDK the app uses is added here, so iOS gets one framework
// with one copy of Core. Core's host plugin adds the SDKs' dependencies.
//
// This file is a template. At prebuild, Core's config plugin copies this project into the app (<app>/.lokal-kmp/host)
// and writes each SDK's Kotlin file (kmp/lokal-sdk.gradle.kts in the SDK's npm package) at the "lokal:" lines. The
// Kotlin has to be here: a separately applied script can't see the SDK classes.
//
// No SDK plugin is applied here. Each SDK's jar is on the settings classpath (settings.gradle.kts for the iOS build,
// the app's android/settings.gradle on Android), and Core's host plugin finds the SDK's hook there and nests the
// SDK's block into lokalSdkHost. The SDK's Kotlin file configures that block.
//
// It builds two ways:
// - Android: the app's settings.gradle includes it, and the app's Gradle build builds it.
// - iOS: it builds on its own (lokalBuildMode=ios). gradlew loads the app's settings from <app>/.lokal-kmp/.

// Core's host plugin comes from this classpath. It reads the Kotlin Gradle plugin's classes, so it cannot be a settings
// plugin like the SDKs'.
buildscript {
    fun property(name: String): String = providers.gradleProperty(name).orNull?.trim().orEmpty()

    repositories {
        // The Maven folders inside each SDK's npm package, comma-separated. Core's config plugin lists them.
        providers.gradleProperty("lokalMavenRepositories").orNull.orEmpty().split(',').filter(String::isNotBlank).forEach { folder -> maven { url = java.io.File(folder).toURI() } }
        if (property("lokalUseMavenLocal") == "true") mavenLocal { content { includeGroupByRegex("com\\.lokalapps(\\..*)?") } }
        // Where Core is published. After the two above, so an SDK built on this computer is used before the published one.
        maven { url = java.net.URI("https://maven.getlokalapp.com") }
        gradlePluginPortal()
        google()
        mavenCentral()
    }
    dependencies {
        val core = property("lokalCoreVersion").ifEmpty { throw GradleException("The Lokal KMP host needs the 'lokalCoreVersion' Gradle property.") }
        classpath("com.lokalapps.sdk.core.host:com.lokalapps.sdk.core.host.gradle.plugin:$core")
        // SKIE makes Kotlin's Flows, suspend functions and sealed classes usable from Swift. iOS only.
        // The iOS build uses Kotlin 2.4.10 (settings.gradle.kts): the SDKs' klibs are built with it, and a Kotlin/Native
        // compiler can't read klibs from a newer compiler. 0.10.16 supports Kotlin 2.4.
        if (property("lokalBuildMode") == "ios") classpath("co.touchlab.skie:co.touchlab.skie.gradle.plugin:0.10.16")
    }
}

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.library") apply false
}

// Core's host plugin comes from the buildscript classpath, which a plugins block can't see. So it is applied by ID,
// and Gradle makes no DSL shortcuts: an SDK's Kotlin file reaches its block through the<LokalSdkHostExtension>().
apply(plugin = "com.lokalapps.sdk.core.host")

val isIosBuild = providers.gradleProperty("lokalBuildMode").orNull == "ios"

fun requiredProperty(name: String): String =
    providers.gradleProperty(name).orNull?.trim()?.takeIf(String::isNotEmpty)
        ?: throw GradleException("The Lokal KMP host needs the '$name' Gradle property.")

val coreVersion = requiredProperty("lokalCoreVersion")

// Build outputs go to the app, never into the installed package.
if (isIosBuild) {
    layout.buildDirectory.set(file(requiredProperty("lokalConsumerRoot")).resolve(".lokal-kmp/build"))
} else if (project != rootProject) {
    layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("lokal-kmp"))
}

// Core's runtime: the shared logger that apps set from JS, and what every SDK builds on.
// kotlinx-serialization-json: backend JSON, which SDKs take as JsonObject. Exported so Swift sees its classes
// by their own names (JsonObject, not Kotlinx_serialization_jsonJsonObject).
extensions.getByType<LokalSdkHostExtension>().register("core") {
    listOf(
        ModuleContribution(
            "core/runtime",
            listOf(
                CommonMainDependency("com.lokalapps.sdk.core:core-runtime:$coreVersion", DependencyVisibility.API, exportToApple = true),
                CommonMainDependency("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0", DependencyVisibility.API, exportToApple = true),
            ),
        ),
    )
}

// app.json's `permissions`: Core's optional modules the app asks for itself, such as MICROPHONE. Core's host plugin
// adds each one's Info.plist description and installs it, as for a module an SDK lists.
val corePermissions = providers.gradleProperty("lokalCorePermissions").orNull.orEmpty()
    .split(',').map(String::trim).filter(String::isNotEmpty).map { name ->
        // Gradle compiles build scripts as Kotlin 1.8, so values() rather than entries.
        CorePermission.values().find { it.name == name.uppercase() }
            ?: throw GradleException(
                "@lokal-dev/react-native-core: app.json's permissions has '$name'. " +
                    "Known permissions: ${CorePermission.values().joinToString { it.name.lowercase() }}.",
            )
    }
extensions.getByType<LokalSdkHostExtension>().corePermissions(*corePermissions.toTypedArray())

kotlin {
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}

// Each SDK's Kotlin file sets the SDK's block inside lokalSdkHost, reading the Gradle properties its config plugin
// wrote from app.json. Core's host plugin turns the blocks into the SDKs' modules.
// lokal: SDK settings

if (isIosBuild) {
    apply(plugin = "co.touchlab.skie")

    // SKIE's classes are on the classpath for the iOS build only, and this file compiles for Android too, so its
    // extension and what it holds are reached by name.
    val skie = extensions.getByName("skie")

    // SKIE collects usage analytics and uploads them from every build unless told not to. An app's build sends nothing
    // on Core's account.
    val skieAnalytics = skie.withGroovyBuilder { getProperty("analytics") }!!
    @Suppress("UNCHECKED_CAST")
    (skieAnalytics.withGroovyBuilder { getProperty("enabled") } as Property<Boolean>).set(false)

    // kotlinx-serialization-json is exported, and its JsonArrayBuilder has three addAll overloads that are one function
    // to Swift. SKIE renames two and warns on every build, about names that aren't Core's or an SDK's to change. The
    // warning is off for that package only: a collision in an SDK's own Kotlin is still reported.
    // In SKIE's own DSL: skie { features { group("kotlinx.serialization.json") { SuppressSkieWarning.NameCollision(true) } } }
    val skieFeatures = skie.withGroovyBuilder { getProperty("features") }!!
    val nameCollision = Class.forName("co.touchlab.skie.configuration.SuppressSkieWarning\$NameCollision", true, skie.javaClass.classLoader)
        .getField("INSTANCE").get(null)
    val suppressNameCollision: (Any) -> Unit = { group ->
        group.javaClass.methods.single { it.name == "invoke" && it.parameterCount == 2 }.invoke(group, nameCollision, true)
    }
    skieFeatures.javaClass.methods.single { it.name == "group" && it.parameterCount == 3 }
        .invoke(skieFeatures, "kotlinx.serialization.json", false, suppressNameCollision)

    val frameworkName = "LokalSdkKmp"
    val consumerRoot = file(requiredProperty("lokalConsumerRoot"))
    val iosProjectName = requiredProperty("lokalIosProjectName")

    // Core's host plugin writes the Swift package, wires it into the Xcode project and adds the build pre-action.
    extensions.getByType<LokalSdkHostExtension>().ios {
        xcFrameworkName = frameworkName
        xcodeProject = consumerRoot.resolve("ios/$iosProjectName.xcodeproj").absolutePath
        infoPlist = consumerRoot.resolve("ios/$iosProjectName/Info.plist").absolutePath
        // Unset unless app.json's ios.minimumVersion gives it: the host plugin reads the app's deployment target from
        // the Xcode project.
        minimumVersion = providers.gradleProperty("lokalIosMinimumVersion").orNull?.takeIf { it.isNotBlank() }
    }

    kotlin {
        val xcFramework = XCFramework(frameworkName)
        listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
            target.binaries.framework {
                baseName = frameworkName
                isStatic = true
                // Kotlin can't work one out from the exported packages, and warns on every build.
                binaryOption("bundleId", "com.lokalapps.sdk.$frameworkName")
                xcFramework.add(this)
            }
        }
    }
} else {
    pluginManager.apply("com.android.library")

    kotlin {
        androidTarget {
            compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        }
    }

    extensions.configure<LibraryExtension> {
        namespace = "com.lokalapps.sdk.core.reactnative.kmphost"
        compileSdk = 36
        defaultConfig { minSdk = 24 }
        compileOptions {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
    }
}
