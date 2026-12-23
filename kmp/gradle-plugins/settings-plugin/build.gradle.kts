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
    api(project(":gradle-plugins:settings-spi"))
    // What SDKs' own plugins are compiled against, and so bring to an app's settings classpath at the version of the
    // Core they were built on. Core's host plugins load below that classpath and get its copies, not their own: beside
    // an SDK built on an older Core they'd miss what the modules have gained since. Asked for here at this version,
    // the same as the host plugins', Gradle takes the higher. Neither module holds a plugin, or needs more than
    // Gradle's own API. OlderSdkSettingsClasspathTest holds this.
    api(project(":gradle-plugins:host-spi"))
    api(project(":gradle-plugins:host-android-spi"))
    implementation(project(":gradle-plugins:usage-check"))
    testImplementation(kotlin("test-junit"))
    testImplementation(gradleApi())
    testImplementation(gradleTestKit())
}

// OlderSdkSettingsClasspathTest builds an app that takes Core's plugins from a Maven repository, as apps do: this
// build's, published to a folder first (the root build script gives every published module that repository).
val pluginTestRepository = rootProject.layout.buildDirectory.dir("plugin-test-repository")
tasks.test {
    jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED")
    dependsOn(
        listOf("settings-spi", "settings-plugin", "usage-check", "host-spi", "host-plugin", "host-android-spi", "host-android-plugin")
            .map { ":gradle-plugins:$it:publishAllPublicationsToPluginTestRepository" },
    )
    // Not the lists of versions, which are written with the time on every run.
    inputs.files(pluginTestRepository.map { fileTree(it) { exclude("**/maven-metadata.xml*") } })
        .withPropertyName("pluginTestRepository").withPathSensitivity(PathSensitivity.RELATIVE)
    val repository = pluginTestRepository.map { it.asFile.absolutePath }
    doFirst { systemProperty("lokalPluginTestRepository", repository.get()) }
}

// The plugin's version, which the host plugins compare with their own; see LokalSdkSettingsPlugin.
val generateVersionResource by tasks.registering {
    val version = project.version.toString()
    val output = layout.buildDirectory.dir("generated/versionResource")
    inputs.property("version", version)
    outputs.dir(output)
    doLast {
        output.get().file("lokal-core-settings.properties").asFile.apply {
            parentFile.mkdirs()
            writeText("version=$version\n")
        }
    }
}
sourceSets.main { resources.srcDir(generateVersionResource) }

gradlePlugin {
    plugins.create("lokalSdkSettingsPlugin") {
        id = "com.lokalapps.sdk.core.settings"
        implementationClass = "com.lokalapps.sdk.core.buildtools.LokalSdkSettingsPlugin"
    }
}
