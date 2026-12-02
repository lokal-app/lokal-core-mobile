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
    }
    android {
        namespace = "com.lokalapps.sdk.core.settings"
        compileSdk = 36
        minSdk = 24
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
        withHostTest {}
        // The Android Keystore exists on a phone or an emulator only: ./gradlew :runtime:core-settings:connectedAndroidDeviceTest
        withDeviceTest { instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    }
    iosArm64()
    iosSimulatorArm64 {
        // scripts/test-keychain.sh only: the Keychain answers a program that has an app's identifier, which a
        // simulator app carries in these two sections of its binary. Xcode writes them for an app; nothing does for
        // a test program.
        providers.gradleProperty("keychainTestEntitlements").orNull?.let { directory ->
            binaries.getTest("debug").linkerOpts(
                "-sectcreate", "__TEXT", "__entitlements", "$directory/entitlements.plist",
                "-sectcreate", "__TEXT", "__ents_der", "$directory/entitlements.der",
            )
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlin.stdlib)
            // SdkSecrets' functions suspend.
            implementation(libs.coroutines.core)
            implementation(project(":runtime:core-app"))
            implementation(project(":runtime:core-logging"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
        getByName("androidDeviceTest").dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
            implementation(libs.androidx.test.runner)
            implementation(libs.androidx.test.junit)
        }
    }
}
