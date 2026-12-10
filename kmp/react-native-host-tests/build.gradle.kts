import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The Kotlin that the React Native package puts in an app's host project (react-native/lokal-core-expo-sdk/kmp-host),
// compiled against this build's Core, with its tests. The package itself builds only inside an app, against a released
// Core from Maven, so nothing else runs these tests, or says that a change to Core breaks that Kotlin, before a
// release. Not published, and not part of the public API.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

val packageSources = rootDir.resolve("../react-native/lokal-core-expo-sdk/kmp-host/src")

kotlin {
    jvmToolchain(17)
    android {
        namespace = "com.lokalapps.sdk.core.reactnative.kmphost.tests"
        compileSdk = 36
        minSdk = 24
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
        withHostTest {}
    }
    iosSimulatorArm64()

    sourceSets {
        commonMain {
            kotlin.srcDir(packageSources.resolve("commonMain/kotlin"))
            // What the package's host project gives this Kotlin (kmp-host/build.gradle.kts).
            dependencies {
                api(project(":runtime:core-runtime"))
                api(libs.serialization.json)
            }
        }
        commonTest {
            kotlin.srcDir(packageSources.resolve("commonTest/kotlin"))
            dependencies { implementation(kotlin("test")) }
        }
    }
}
