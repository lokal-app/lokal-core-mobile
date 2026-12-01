import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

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
        // PlatformImage is an expect class: Bitmap on Android, UIImage on iOS.
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }
    android {
        namespace = "com.lokalapps.sdk.core.images"
        compileSdk = 36
        minSdk = 24
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
        // Unit tests reach Android's LruCache and BitmapFactory through RemoteImages; stubs return null there.
        withHostTest { isReturnDefaultValues = true }
    }
    iosX64()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlin.stdlib)
            // RemoteImages.load suspends.
            implementation(libs.coroutines.core)
            implementation(project(":runtime:core-logging"))
        }
        androidMain.dependencies {
            // HostApp.application, to empty the cache when memory runs low.
            implementation(project(":runtime:core-app"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
    }
}
