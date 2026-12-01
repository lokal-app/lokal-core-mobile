import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

// core-permissions-microphone: iOS's microphone, for core-permissions. Not part of core-runtime: only an SDK that
// records audio brings it, and Core's host plugin adds the Info.plist's NSMicrophoneUsageDescription with it. It has
// an Android target too, where install() does nothing, so an SDK or host can depend on it from commonMain.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    `maven-publish`
}

kotlin {
    jvmToolchain(17)
    // The public API is kept in api/ and checked by `check`. After a deliberate change, run updateKotlinAbi and review the diff.
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation {}
    compilerOptions {
        languageVersion.set(KotlinVersion.KOTLIN_2_1)
        apiVersion.set(KotlinVersion.KOTLIN_2_1)
    }
    android {
        namespace = "com.lokalapps.sdk.core.permissions.microphone"
        compileSdk = 36
        minSdk = 24
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
    }
    iosX64()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlin.stdlib)
            implementation(project(":runtime:core-permissions"))
        }
        iosMain.dependencies {
            implementation(libs.coroutines.core)
            implementation(project(":runtime:core-logging"))
        }
    }
}
