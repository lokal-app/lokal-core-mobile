import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    `maven-publish`
}

kotlin {
    jvmToolchain(17)
    // SDKs' own Gradle plugins are compiled against this module, so its public API is kept in api/ and checked by
    // `check`, as the runtime modules' is. After a deliberate change, run updateKotlinAbi and review the diff.
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation {
        // What only Core's own plugin uses isn't kept: see the marker.
        filters { exclude { annotatedWith.add("com.lokalapps.sdk.core.buildtools.CoreAndroidHostApi") } }
    }
    compilerOptions {
        // Core's own plugins use what the marker keeps from SDKs.
        optIn.add("com.lokalapps.sdk.core.buildtools.CoreAndroidHostApi")
        jvmTarget.set(JvmTarget.JVM_11)
        languageVersion.set(KotlinVersion.KOTLIN_2_1)
        apiVersion.set(KotlinVersion.KOTLIN_2_1)
    }
}
java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

dependencies {
    implementation(libs.kotlin.stdlib)
    compileOnly(gradleApi())
    testImplementation(kotlin("test-junit"))
    testImplementation(gradleApi())
    testImplementation(gradleTestKit())
}

tasks.test { jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED") }
