package com.lokalapps.sdk.core.buildtools.xcode

import com.lokalapps.sdk.core.buildtools.CORE_IOS_MINIMUM
import com.lokalapps.sdk.core.buildtools.onlyCleaning
import com.lokalapps.sdk.core.buildtools.requireSupportedIos

import org.gradle.api.GradleException
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DeploymentTargetTest {
    /**
     * A project file as Xcode writes it, with one application target and one other target. Each argument is that
     * configuration's deployment target line, or nothing.
     */
    private fun pbxproj(
        appDebug: String? = null,
        appRelease: String? = null,
        projectDebug: String? = "15.1",
        projectRelease: String? = "15.1",
        widget: String? = null,
        /** The other target's product type. */
        widgetType: String = "com.apple.product-type.app-extension",
        /** A configuration file the app target's configurations are based on: its path as the project writes it. */
        appBasedOn: String? = null,
        /** Whether that configuration file is the project's Release configuration's, and not the app target's. */
        onProjectReleaseOnly: Boolean = false,
        /** The folder of the group that lists that configuration file, when it has one of its own. */
        appGroup: String? = null,
    ): File {
        fun configuration(id: String, name: String, target: String?, basedOn: String? = null) = """
		$id /* $name */ = {
			isa = XCBuildConfiguration;${basedOn?.let { "\n\t\t\tbaseConfigurationReference = DDDDDDDDDDDDDDDDDDDDDDDD /* app.xcconfig */;" }.orEmpty()}
			buildSettings = {
				CLANG_ENABLE_MODULES = YES;${target?.let { "\n\t\t\t\tIPHONEOS_DEPLOYMENT_TARGET = $it;" }.orEmpty()}
				PRODUCT_NAME = app;
			};
			name = $name;
		};"""
        val text = """// !${'$'}*UTF8*${'$'}!
{
	objects = {

/* Begin PBXFileReference section */${appBasedOn?.let { "\n\t\tDDDDDDDDDDDDDDDDDDDDDDDD /* app.xcconfig */ = {isa = PBXFileReference; lastKnownFileType = text.xcconfig; path = \"$it\"; sourceTree = \"<group>\"; };" }.orEmpty()}
/* End PBXFileReference section */
${appGroup?.let { """
/* Begin PBXGroup section */
		EEEEEEEEEEEEEEEEEEEEEEEE = {
			isa = PBXGroup;
			children = (
				FFFFFFFFFFFFFFFFFFFFFFFF /* $it */,
			);
			sourceTree = "<group>";
		};
		FFFFFFFFFFFFFFFFFFFFFFFF /* $it */ = {
			isa = PBXGroup;
			children = (
				DDDDDDDDDDDDDDDDDDDDDDDD /* app.xcconfig */,
			);
			path = $it;
			sourceTree = "<group>";
		};
/* End PBXGroup section */
""" }.orEmpty()}
/* Begin PBXNativeTarget section */
		13B07F861A680F5B00A75B9A /* app */ = {
			isa = PBXNativeTarget;
			buildConfigurationList = 13B07F931A680F5B00A75B9A /* Build configuration list for PBXNativeTarget "app" */;
			name = app;
			productType = "com.apple.product-type.application";
		};
		AAAAAAAAAAAAAAAAAAAAAAAA /* widget */ = {
			isa = PBXNativeTarget;
			buildConfigurationList = BBBBBBBBBBBBBBBBBBBBBBBB /* Build configuration list for PBXNativeTarget "widget" */;
			name = widget;
			productType = "$widgetType";
		};
/* End PBXNativeTarget section */

/* Begin PBXProject section */
		83CBB9F71A601CBA00E9B192 /* Project object */ = {
			isa = PBXProject;
			buildConfigurationList = 83CBB9FA1A601CBA00E9B192 /* Build configuration list for PBXProject "app" */;
		};
/* End PBXProject section */

/* Begin XCBuildConfiguration section */${configuration("13B07F941A680F5B00A75B9A", "Debug", appDebug, appBasedOn.takeUnless { onProjectReleaseOnly })}${configuration("13B07F951A680F5B00A75B9A", "Release", appRelease, appBasedOn.takeUnless { onProjectReleaseOnly })}${configuration("83CBBA201A601CBA00E9B192", "Debug", projectDebug)}${configuration("83CBBA211A601CBA00E9B192", "Release", projectRelease, appBasedOn.takeIf { onProjectReleaseOnly })}${configuration("CCCCCCCCCCCCCCCCCCCCCCCC", "Debug", widget)}
/* End XCBuildConfiguration section */

/* Begin XCConfigurationList section */
		13B07F931A680F5B00A75B9A /* Build configuration list for PBXNativeTarget "app" */ = {
			isa = XCConfigurationList;
			buildConfigurations = (
				13B07F941A680F5B00A75B9A /* Debug */,
				13B07F951A680F5B00A75B9A /* Release */,
			);
			defaultConfigurationName = Release;
		};
		83CBB9FA1A601CBA00E9B192 /* Build configuration list for PBXProject "app" */ = {
			isa = XCConfigurationList;
			buildConfigurations = (
				83CBBA201A601CBA00E9B192 /* Debug */,
				83CBBA211A601CBA00E9B192 /* Release */,
			);
		};
		BBBBBBBBBBBBBBBBBBBBBBBB /* Build configuration list for PBXNativeTarget "widget" */ = {
			isa = XCConfigurationList;
			buildConfigurations = (
				CCCCCCCCCCCCCCCCCCCCCCCC /* Debug */,
			);
		};
/* End XCConfigurationList section */
	};
}
"""
        // As on disk: <folder>/app.xcodeproj/project.pbxproj, with configuration files beside the .xcodeproj.
        val bundle = File(Files.createTempDirectory("lokal-pbxproj").toFile(), "app.xcodeproj").apply { mkdirs() }
        return File(bundle, "project.pbxproj").apply { writeText(text) }
    }

    /** Writes a configuration file beside the project of [pbxproj]. */
    private fun File.configurationFile(path: String, text: String) = apply {
        File(parentFile.parentFile, path).apply { parentFile.mkdirs() }.writeText(text)
    }

    @Test fun `a target raised above the project's default reads as what it was raised to`() {
        // What expo-build-properties leaves: the app target at 16.4, the project's default still 15.1.
        assertEquals(AppDeploymentTarget.Version("16.4"), appDeploymentTarget(pbxproj(appDebug = "16.4", appRelease = "16.4")))
    }

    @Test fun `a target without its own setting takes the project's`() {
        assertEquals(AppDeploymentTarget.Version("15.1"), appDeploymentTarget(pbxproj()))
        assertEquals(AppDeploymentTarget.Version("17.0"), appDeploymentTarget(pbxproj(projectDebug = "17.0", projectRelease = "17.0")))
    }

    @Test fun `the lowest of the app's configurations is the one the package must fit`() {
        assertEquals(AppDeploymentTarget.Version("15.10"), appDeploymentTarget(pbxproj(appDebug = "16.4", appRelease = "15.10")))
        assertEquals(AppDeploymentTarget.Version("15.2"), appDeploymentTarget(pbxproj(appDebug = "15.10", appRelease = "\"15.2\"")))
        // One configuration set on the target, the other falling back to the project's.
        assertEquals(AppDeploymentTarget.Version("15.1"), appDeploymentTarget(pbxproj(appDebug = "16.4")))
    }

    @Test fun `only application targets count`() {
        assertEquals(AppDeploymentTarget.Version("16.4"), appDeploymentTarget(pbxproj(appDebug = "16.4", appRelease = "16.4", widget = "14.0")))
        // A watch app's product type starts as an application's does, and it sets no iOS target of its own.
        val watch = pbxproj(appDebug = "16.4", appRelease = "16.4", widgetType = "com.apple.product-type.application.watchapp2")
        assertEquals(AppDeploymentTarget.Version("16.4"), appDeploymentTarget(watch))
    }

    @Test fun `a project that sets none reads as not set`() {
        assertEquals(AppDeploymentTarget.NotSet, appDeploymentTarget(pbxproj(projectDebug = null, projectRelease = null)))
        assertEquals(AppDeploymentTarget.NotSet, appDeploymentTarget(File("/nowhere/project.pbxproj")))
    }

    @Test fun `a setting that isn't a version is unreadable, not skipped for the project's default`() {
        // The target builds for whatever MIN_IOS is, which the project's 15.1 says nothing about.
        assertEquals(
            AppDeploymentTarget.Unreadable("$(MIN_IOS)"),
            appDeploymentTarget(pbxproj(appDebug = "\"$(MIN_IOS)\"", appRelease = "\"$(MIN_IOS)\"")),
        )
        assertEquals(AppDeploymentTarget.Unreadable("$(MIN_IOS)"), appDeploymentTarget(pbxproj(appDebug = "16.4", appRelease = "\"$(MIN_IOS)\"")))
        // The project's own default, where the target sets none.
        assertEquals(
            AppDeploymentTarget.Unreadable("$(MIN_IOS)"),
            appDeploymentTarget(pbxproj(projectDebug = "\"$(MIN_IOS)\"", projectRelease = "\"$(MIN_IOS)\"")),
        )
    }

    @Test fun `a target based on a configuration file takes the file's setting over the project's`() {
        val project = pbxproj(appBasedOn = "Config/app.xcconfig").configurationFile("Config/app.xcconfig", "// the app\nIPHONEOS_DEPLOYMENT_TARGET = 16.2\n")
        assertEquals(AppDeploymentTarget.Version("16.2"), appDeploymentTarget(project))
        // What's written in the project file for the target still stands over its configuration file.
        val inline = pbxproj(appDebug = "17.0", appRelease = "17.0", appBasedOn = "app.xcconfig").configurationFile("app.xcconfig", "IPHONEOS_DEPLOYMENT_TARGET = 16.2")
        assertEquals(AppDeploymentTarget.Version("17.0"), appDeploymentTarget(inline))
    }

    @Test fun `a configuration file that sets none leaves the project's, as CocoaPods' does`() {
        val pods = pbxproj(appBasedOn = "Pods/Target Support Files/Pods-app/Pods-app.debug.xcconfig")
            .configurationFile("Pods/Target Support Files/Pods-app/Pods-app.debug.xcconfig", "OTHER_LDFLAGS = \$(inherited) -ObjC\n")
        assertEquals(AppDeploymentTarget.Version("15.1"), appDeploymentTarget(pods))
        // Named, and not there: the project's, as before.
        assertEquals(AppDeploymentTarget.Version("15.1"), appDeploymentTarget(pbxproj(appBasedOn = "Missing.xcconfig")))
    }

    @Test fun `a configuration file's includes count, and a setting that isn't a version is unreadable`() {
        val included = pbxproj(appBasedOn = "app.xcconfig")
            .configurationFile("app.xcconfig", "#include \"Shared.xcconfig\"\nPRODUCT_NAME = app\n")
            .configurationFile("Shared.xcconfig", "IPHONEOS_DEPLOYMENT_TARGET = 16.0 // shared\n")
        assertEquals(AppDeploymentTarget.Version("16.0"), appDeploymentTarget(included))
        val overridden = pbxproj(appBasedOn = "app.xcconfig")
            .configurationFile("app.xcconfig", "#include \"Shared.xcconfig\"\nIPHONEOS_DEPLOYMENT_TARGET = 17.4\n")
            .configurationFile("Shared.xcconfig", "IPHONEOS_DEPLOYMENT_TARGET = 16.0\n")
        assertEquals(AppDeploymentTarget.Version("17.4"), appDeploymentTarget(overridden))
        // A long chain of includes is read to its end, and a name without its extension is that file.
        var chained = pbxproj(projectDebug = "16.0", projectRelease = "16.0", appBasedOn = "app.xcconfig").configurationFile("app.xcconfig", "#include \"a1\"\n")
        (1..7).forEach { chained = chained.configurationFile("a$it.xcconfig", "#include \"a${it + 1}\"\n") }
        chained.configurationFile("a8.xcconfig", "IPHONEOS_DEPLOYMENT_TARGET = 15.1\n")
        assertEquals(AppDeploymentTarget.Version("15.1"), appDeploymentTarget(chained))
        // Files that each include the next twice would be read a million times over: that stops, and says so.
        var doubled = pbxproj(appBasedOn = "app.xcconfig").configurationFile("app.xcconfig", "#include \"b1\"\n")
        (1..20).forEach { doubled = doubled.configurationFile("b$it.xcconfig", "#include \"b${it + 1}\"\n#include \"b${it + 1}\"\n") }
        doubled.configurationFile("b21.xcconfig", "IPHONEOS_DEPLOYMENT_TARGET = 16.0\n")
        val tooMany = assertFailsWith<GradleException> { appDeploymentTarget(doubled) }
        assertTrue("include more than 100 others" in tooMany.message.orEmpty() && "minimumVersion" in tooMany.message.orEmpty(), tooMany.message)
        // The same files under a project configuration that no target's configuration falls back to are never opened.
        var unused = pbxproj(appRelease = "16.4", projectRelease = null, appBasedOn = "app.xcconfig", onProjectReleaseOnly = true)
            .configurationFile("app.xcconfig", "#include \"b1\"\n")
        (1..20).forEach { unused = unused.configurationFile("b$it.xcconfig", "#include \"b${it + 1}\"\n#include \"b${it + 1}\"\n") }
        assertEquals(AppDeploymentTarget.Version("15.1"), appDeploymentTarget(unused))
        // Files that include each other end, with what they set.
        val circular = pbxproj(appBasedOn = "app.xcconfig")
            .configurationFile("app.xcconfig", "IPHONEOS_DEPLOYMENT_TARGET = 16.2\n#include \"Other.xcconfig\"\n")
            .configurationFile("Other.xcconfig", "#include \"app.xcconfig\"\n")
        assertEquals(AppDeploymentTarget.Version("16.2"), appDeploymentTarget(circular))
        // An include written as an absolute path is that file, not one under the including file's folder.
        val shared = File(Files.createTempDirectory("lokal-shared").toFile(), "Base.xcconfig").apply { writeText("IPHONEOS_DEPLOYMENT_TARGET = 16.4\n") }
        val absolute = pbxproj(appBasedOn = "app.xcconfig").configurationFile("app.xcconfig", "#include \"${shared.absolutePath}\"\n")
        assertEquals(AppDeploymentTarget.Version("16.4"), appDeploymentTarget(absolute))
        val variable = pbxproj(appBasedOn = "app.xcconfig").configurationFile("app.xcconfig", "IPHONEOS_DEPLOYMENT_TARGET = \$(MIN_IOS)\n")
        assertEquals(AppDeploymentTarget.Unreadable("\$(MIN_IOS)"), appDeploymentTarget(variable))
    }

    @Test fun `a configuration file is found through its group's folder, never by its name alone`() {
        // As CocoaPods leaves it: the group is the Pods folder, and the file's path starts there.
        val grouped = pbxproj(appBasedOn = "Target Support Files/app.xcconfig", appGroup = "Pods")
            .configurationFile("Pods/Target Support Files/app.xcconfig", "IPHONEOS_DEPLOYMENT_TARGET = 16.4\n")
            // Another of the same name, where the reference would be if it weren't in a group.
            .configurationFile("Target Support Files/app.xcconfig", "IPHONEOS_DEPLOYMENT_TARGET = 14.0\n")
        assertEquals(AppDeploymentTarget.Version("16.4"), appDeploymentTarget(grouped))
        // The file isn't where the project says: one of the same name elsewhere isn't taken for it.
        val elsewhere = pbxproj(appBasedOn = "app.xcconfig", appGroup = "Config").configurationFile("Other/app.xcconfig", "IPHONEOS_DEPLOYMENT_TARGET = 14.0\n")
        assertEquals(AppDeploymentTarget.Version("15.1"), appDeploymentTarget(elsewhere))
    }

    @Test fun `a line for one configuration counts for that one only`() {
        val perConfiguration = pbxproj(appBasedOn = "app.xcconfig")
            .configurationFile("app.xcconfig", "IPHONEOS_DEPLOYMENT_TARGET = 15.4\nIPHONEOS_DEPLOYMENT_TARGET[config=Release] = 16.0\n")
        // Debug builds for 15.4, Release for 16.0: the package must fit Debug.
        assertEquals(AppDeploymentTarget.Version("15.4"), appDeploymentTarget(perConfiguration))
        // Such a line stands over a plain one, wherever it's written, and its name can end in a star.
        val both = pbxproj(appBasedOn = "app.xcconfig").configurationFile(
            "app.xcconfig",
            "IPHONEOS_DEPLOYMENT_TARGET[config=Deb*] = 17.0\nIPHONEOS_DEPLOYMENT_TARGET[config=Release] = 16.0\nIPHONEOS_DEPLOYMENT_TARGET = 15.4\n",
        )
        assertEquals(AppDeploymentTarget.Version("16.0"), appDeploymentTarget(both))
    }

    @Test fun `a line that depends on more than the configuration is unreadable`() {
        val perSdk = pbxproj(appBasedOn = "app.xcconfig")
            .configurationFile("app.xcconfig", "IPHONEOS_DEPLOYMENT_TARGET = 15.4\nIPHONEOS_DEPLOYMENT_TARGET[sdk=iphonesimulator*] = 16.0\n")
        assertEquals(AppDeploymentTarget.Unreadable("IPHONEOS_DEPLOYMENT_TARGET[sdk=iphonesimulator*]"), appDeploymentTarget(perSdk))
        // Written in the project file itself.
        val inline = pbxproj(appDebug = "16.4;\n\t\t\t\t\"IPHONEOS_DEPLOYMENT_TARGET[sdk=iphonesimulator*]\" = 15.1", appRelease = "16.4")
        assertEquals(AppDeploymentTarget.Unreadable("IPHONEOS_DEPLOYMENT_TARGET[sdk=iphonesimulator*]"), appDeploymentTarget(inline))
    }

    @Test fun `only plain versions are versions`() {
        listOf("15", "15.1", "15.1.2").forEach { assertTrue(isIosVersion(it), it) }
        listOf("17.x", "16,4", "\$(MIN_IOS)", "", "15.1.2.3", "v15").forEach { assertTrue(!isIosVersion(it), it) }
    }

    @Test fun `versions are ordered as numbers`() {
        assertTrue(compareIosVersions("15.10", "15.2") > 0)
        assertEquals(0, compareIosVersions("16", "16.0"))
        assertTrue(compareIosVersions("15.1", "15.1.1") < 0)
    }

    @Test fun `an app below Core's minimum fails, saying where to raise it`() {
        assertEquals(CORE_IOS_MINIMUM, requireSupportedIos(CORE_IOS_MINIMUM))
        assertEquals("17.2", requireSupportedIos("17.2"))
        val read = assertFailsWith<GradleException> { requireSupportedIos("15.0") }
        assertEquals(
            "The app's iOS deployment target is 15.0, and Lokal Core needs iOS 15.1 or later. Raise the app target's " +
                "deployment target to 15.1: in Xcode under General > Minimum Deployments, or in an Expo app with the " +
                "expo-build-properties plugin, [\"expo-build-properties\", { \"ios\": { \"deploymentTarget\": \"15.1\" } }].",
            read.message,
        )
        val set = assertFailsWith<GradleException> { requireSupportedIos("14.0", fromHost = true) }
        assertTrue("minimumVersion = \"14.0\"" in set.message.orEmpty(), set.message)
    }

    @Test fun `a refused target still lets a build that only cleans go on`() {
        assertTrue(onlyCleaning(listOf("lokalCleanIosHost")))
        assertTrue(onlyCleaning(listOf(":shared:lokalCleanIosHost")))
        assertTrue(!onlyCleaning(listOf("lokalCleanIosHost", "assemble")))
        assertTrue(!onlyCleaning(emptyList()))
    }
}
