package com.lokalapps.sdk.core.buildtools.dependencies

import com.lokalapps.sdk.core.buildtools.CommonMainDependency
import com.lokalapps.sdk.core.buildtools.DependencyVisibility
import org.gradle.api.artifacts.Configuration
import org.gradle.api.internal.project.ProjectInternal
import org.gradle.testfixtures.ProjectBuilder
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.mpp.Framework
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class KotlinDependencyIntegrationTest {
    @Test fun `selection stays lazy and works on a host without Apple targets`() {
        val project = ProjectBuilder.builder().build()
        var calls = 0
        var selected = emptyList<CommonMainDependency>()
        KotlinDependencyIntegration(project).addToCommonMain(project.provider { calls++; selected })
        project.pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        project.extensions.getByType(KotlinMultiplatformExtension::class.java).jvm()
        assertEquals(0, calls)
        selected = listOf(
            CommonMainDependency("example:core:1", DependencyVisibility.API, exportToApple = true),
            CommonMainDependency("example:internal:1"),
        )
        assertEquals(listOf("core"), project.configurations.getByName("commonMainApi").dependencies.map { it.name })
        assertTrue(project.configurations.getByName("commonMainImplementation").dependencies.any { it.name == "internal" })
        KotlinDependencyIntegration(project).exportToAppleFrameworks(selected)
    }

    @Test fun `runtime bundle exposes every public runtime API without caller declarations`() {
        val project = ProjectBuilder.builder().build()
        project.pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        project.extensions.getByType(KotlinMultiplatformExtension::class.java).jvm()
        KotlinDependencyIntegration(project).addToCommonMain(project.provider {
            listOf(CommonMainDependency("com.lokalapps.sdk.core:core-runtime:0.7.0", DependencyVisibility.API, exportToApple = true))
        })
        val dependencies = project.configurations.getByName("commonMainApi").dependencies
        assertEquals(setOf("core-runtime", "core-app", "core-identity", "core-images", "core-logging", "core-permissions", "core-settings"), dependencies.map { it.name }.toSet())
        assertTrue(dependencies.toList().all { it.version == "0.7.0" && it.group == "com.lokalapps.sdk.core" })
    }

    @Test fun `framework export requires public dependency visibility`() {
        assertFailsWith<IllegalArgumentException> {
            CommonMainDependency("example:internal:1", exportToApple = true)
        }
    }
    @Test fun `a framework exports each module at the version its compile classpath selected`() {
        val repo = Files.createTempDirectory("core-repo").toFile()
        publishPom(repo, "example", "shared", "1")
        publishPom(repo, "example", "shared", "2")
        publishPom(repo, "example", "newer-sdk", "1", dependsOn = "example:shared:2")
        val project = ProjectBuilder.builder().build()
        project.extensions.extraProperties.set("kotlin.stdlib.default.dependency", "false")
        project.repositories.maven { it.url = repo.toURI() }
        project.pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        val target = project.extensions.getByType(KotlinMultiplatformExtension::class.java).iosArm64()
        target.binaries.framework { baseName = "Host" }
        val selected = listOf(
            CommonMainDependency("example:shared:1", DependencyVisibility.API, exportToApple = true),
            CommonMainDependency("example:newer-sdk:1"),
        )
        val integration = KotlinDependencyIntegration(project)
        integration.addToCommonMain(project.provider { selected })
        integration.exportToAppleFrameworks(selected)
        (project as ProjectInternal).evaluate()

        fun Configuration.sharedVersion() = incoming.resolutionResult.allComponents.mapNotNull { it.moduleVersion }
            .single { it.name == "shared" }.version
        val framework = target.binaries.withType(Framework::class.java).first()
        val compile = project.configurations.getByName(framework.compilation.compileDependencyConfigurationName)
        assertEquals("2", compile.sharedVersion(), "the SDK built on the newer module decides, as on Android")
        assertEquals("2", project.configurations.getByName(framework.exportConfigurationName).sharedVersion())
    }

    private fun publishPom(repo: File, group: String, name: String, version: String, dependsOn: String? = null) {
        val dependency = dependsOn?.split(':')?.let { (depGroup, depName, depVersion) ->
            "<dependencies><dependency><groupId>$depGroup</groupId><artifactId>$depName</artifactId>" +
                "<version>$depVersion</version><scope>compile</scope></dependency></dependencies>"
        }.orEmpty()
        val dir = File(repo, "${group.replace('.', '/')}/$name/$version").apply { mkdirs() }
        File(dir, "$name-$version.pom").writeText(
            "<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion>" +
                "<groupId>$group</groupId><artifactId>$name</artifactId><version>$version</version>" +
                "<packaging>pom</packaging>$dependency</project>",
        )
    }
}
