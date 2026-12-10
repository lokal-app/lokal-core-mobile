import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    `java-gradle-plugin`
    `maven-publish`
}

kotlin {
    jvmToolchain(17)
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
    api(project(":gradle-plugins:host-android-spi"))
    implementation(project(":gradle-plugins:usage-check"))
    testImplementation(kotlin("test-junit"))
    testImplementation(gradleApi())
    testImplementation(gradleTestKit())
}

tasks.test { jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED") }

// The plugin's version is the app's Core version; see checkCoreVersions.
val generateVersionResource by tasks.registering {
    val version = project.version.toString()
    val output = layout.buildDirectory.dir("generated/versionResource")
    inputs.property("version", version)
    outputs.dir(output)
    doLast {
        output.get().file("lokal-core-host-android.properties").asFile.apply {
            parentFile.mkdirs()
            writeText("version=$version\n")
        }
    }
}
sourceSets.main { resources.srcDir(generateVersionResource) }

gradlePlugin {
    plugins.create("lokalSdkHostAndroidPlugin") {
        id = "com.lokalapps.sdk.core.host-android"
        implementationClass = "com.lokalapps.sdk.core.buildtools.LokalSdkHostAndroidPlugin"
    }
}
