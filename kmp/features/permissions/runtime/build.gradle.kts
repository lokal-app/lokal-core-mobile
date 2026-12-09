import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

// core-permissions: Permissions, for every SDK and the app. Part of core-runtime. Permissions whose iOS API needs an
// Info.plist purpose string are answered there by optional modules beside it (features/permissions/<name>), which
// only the SDK that needs one brings.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    `maven-publish`
}

kotlin {
    jvmToolchain(17)
    // The public API is kept in api/ and checked by `check`. After a deliberate change, run updateKotlinAbi and review the diff.
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation {
        // What only Core's own modules use isn't kept: see the marker. The Android list leaves it out in the root build.
        filters { exclude { annotatedWith.add("com.lokalapps.sdk.core.permissions.CoreModuleApi") } }
    }
    compilerOptions {
        languageVersion.set(KotlinVersion.KOTLIN_2_1)
        apiVersion.set(KotlinVersion.KOTLIN_2_1)
        // Core's own code answers with SystemPermissionState, which apps and SDKs don't see.
        optIn.add("com.lokalapps.sdk.core.permissions.CoreModuleApi")
    }
    android {
        namespace = "com.lokalapps.sdk.core.permissions"
        compileSdk = 36
        minSdk = 24
        compilerOptions { jvmTarget.set(JvmTarget.JVM_11) }
        withHostTest {}
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlin.stdlib)
            // Permissions' functions suspend.
            implementation(libs.coroutines.core)
            implementation(project(":runtime:core-logging"))
            // HostApp: the app's screen to ask from; SettingsLauncher on Android.
            implementation(project(":runtime:core-app"))
        }
        androidMain.dependencies {
            // Dispatchers.Main, where Permissions runs.
            implementation(libs.coroutines.android)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
    }
}
