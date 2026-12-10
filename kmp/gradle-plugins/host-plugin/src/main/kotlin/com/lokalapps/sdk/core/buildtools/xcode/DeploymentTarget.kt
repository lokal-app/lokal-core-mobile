package com.lokalapps.sdk.core.buildtools.xcode

import com.lokalapps.sdk.core.buildtools.CORE_IOS_MINIMUM

import org.gradle.api.GradleException
import java.io.File

/** What a project file says the app's iOS deployment target is. */
internal sealed interface AppDeploymentTarget {
    data class Version(val value: String) : AppDeploymentTarget
    /** Set, but to something other than a version, such as `$(MIN_IOS)`: a build setting defined elsewhere. */
    data class Unreadable(val setting: String) : AppDeploymentTarget
    /** Not set: the file can't be read, or neither it nor the configuration files it names set one. */
    data object NotSet : AppDeploymentTarget
}

/**
 * The iOS deployment target of the app in [pbxproj]: what its application targets build for. A target's own setting
 * stands over the project's, which is only what a target without one falls back to. So an app that raised its target
 * (Expo's `expo-build-properties` sets it on the app target and leaves the project's default) reads as what it was
 * raised to. Of several, across configurations or application targets, it's the lowest, so that the Swift package
 * fits each. A setting that isn't a plain version is [AppDeploymentTarget.Unreadable], not skipped: the project's
 * default isn't what such a target builds for.
 *
 * Each level is read as Xcode reads it: the setting written in the project file, or else the one in the configuration
 * file (.xcconfig) that level is based on, when it's where the project says. CocoaPods bases an app target on one of
 * its own, which sets none.
 */
internal fun appDeploymentTarget(pbxproj: File): AppDeploymentTarget {
    val text = runCatching { pbxproj.readText() }.getOrNull() ?: return AppDeploymentTarget.NotSet
    val configurations = objects(text, "XCBuildConfiguration")
    val lists = objects(text, "XCConfigurationList")
    // The configurations a list names, by name: Debug, Release. Each one's setting is read when it's asked for, so a
    // configuration nothing falls back to never has its configuration files opened.
    fun targetsOf(listId: String?): Map<String, Lazy<String?>> = lists[listId].orEmpty().let { list ->
        val ids = Regex("""buildConfigurations = \((.*?)\);""", RegexOption.DOT_MATCHES_ALL).find(list)?.groupValues?.get(1).orEmpty()
        OBJECT_ID.findAll(ids).mapNotNull { configurations[it.value] }.associate { body ->
            setting(body, "name").orEmpty() to lazy { inlineSetting(body) ?: configurationFileSetting(text, body, pbxproj) }
        }
    }
    fun listOf(body: String) = Regex("""buildConfigurationList = ($ID)""").find(body)?.groupValues?.get(1)
    val projectDefaults = targetsOf(objects(text, "PBXProject").values.firstOrNull()?.let(::listOf))
    val settings = objects(text, "PBXNativeTarget").values
        // The whole product type: a watch app's and an App Clip's only start with it.
        .filter { setting(it, "productType") == "com.apple.product-type.application" }
        .flatMap { target -> targetsOf(listOf(target)).map { (name, own) -> own.value ?: projectDefaults[name]?.value } }
        .filterNotNull()
    settings.firstOrNull { !it.matches(IOS_VERSION) }?.let { return AppDeploymentTarget.Unreadable(it) }
    return settings.minWithOrNull(::compareIosVersions)?.let(AppDeploymentTarget::Version) ?: AppDeploymentTarget.NotSet
}

/** Whether [text] is a plain version, of one to three numbers. */
internal fun isIosVersion(text: String): Boolean = text.matches(IOS_VERSION)

/** Orders iOS versions as numbers, part by part: 15.10 is later than 15.2, and 16 is 16.0. */
internal fun compareIosVersions(a: String, b: String): Int {
    val x = a.split('.').map { it.toIntOrNull() ?: 0 }
    val y = b.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(x.size, y.size)) {
        val difference = (x.getOrNull(i) ?: 0) - (y.getOrNull(i) ?: 0)
        if (difference != 0) return difference
    }
    return 0
}

/**
 * The deployment target in the configuration file that the build configuration [body] is based on. Null when it's
 * based on none, the file isn't where the project says it is, or the file and those it includes don't set one.
 */
private fun configurationFileSetting(text: String, body: String, pbxproj: File): String? {
    val id = Regex("""baseConfigurationReference = ($ID)""").find(body)?.groupValues?.get(1) ?: return null
    // The folder that holds the .xcodeproj: what the project's own paths start from.
    val root = pbxproj.parentFile?.parentFile ?: return null
    val file = referencedFile(text, id, root)?.takeIf { it.isFile } ?: return null
    val read = ConfigurationFile(configuration = setting(body, "name").orEmpty()).also { it.read(file) }
    return read.conditional ?: read.plain
}

/**
 * The file the reference [id] names, found as Xcode finds it: from the folder of the group it's listed in, each
 * group adding its own folder to the one above, or from the project's folder. Null when the project bases it on
 * something else, such as the SDK's folder. Never a file that only has the same name.
 */
private fun referencedFile(text: String, id: String, root: File): File? {
    // A file reference is written on one line: ID /* name */ = {isa = PBXFileReference; ...; path = "..."; ...};
    val reference = Regex("""$id(?: /\*.*?\*/)? = \{([^\n]*?)\};""").find(text)?.groupValues?.get(1) ?: return null
    fun field(key: String) = Regex("""[ ;]$key = ("[^"]*"|[^;]+);""").find(reference)?.groupValues?.get(1)?.trim('"')
    val path = field("path") ?: return null
    return based(field("sourceTree"), path, root) { folderHolding(objects(text, "PBXGroup"), id, root, GROUP_DEPTH) }
}

/** [path] from what [sourceTree] names: the group's folder, the project's, or nothing for an absolute path. */
private fun based(sourceTree: String?, path: String?, root: File, group: () -> File?): File? = when (sourceTree) {
    "<group>" -> group()?.let { if (path == null) it else File(it, path) }
    "SOURCE_ROOT" -> if (path == null) root else File(root, path)
    "<absolute>" -> path?.let(::File)
    else -> null
}

/** The folder of the group that lists [id]: the project's own, for what no group lists. */
private fun folderHolding(groups: Map<String, String>, id: String, root: File, depth: Int): File? {
    if (depth == 0) return null
    val (parent, body) = groups.entries.firstOrNull { (_, body) ->
        val children = Regex("""children = \((.*?)\);""", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1).orEmpty()
        OBJECT_ID.findAll(children).any { it.value == id }
    } ?: return root
    return based(setting(body, "sourceTree"), setting(body, "path"), root) { folderHolding(groups, parent, root, depth - 1) }
}

/**
 * What a configuration file, with the files it includes, sets the deployment target to for one build [configuration].
 * A line can be for some builds only, `IPHONEOS_DEPLOYMENT_TARGET[config=Release] = 16.0`, and such a line stands
 * over a plain one wherever it's written. One for another configuration is passed over. One that depends on more
 * than the configuration, such as the SDK, is kept as written, which isn't a version: the caller can't say which
 * builds it's for, and reports it as unreadable.
 */
private class ConfigurationFile(private val configuration: String) {
    var plain: String? = null
    var conditional: String? = null

    /** How many files were read: a file included from several places counts each time. */
    private var files = 0

    /**
     * Reads [file] and what it includes, however deep. [including] are the files being read above it. Past
     * [MOST_CONFIGURATION_FILES] it fails, and doesn't answer from what it read so far: an app has a handful.
     */
    fun read(file: File, including: Set<File> = emptySet()) {
        if (++files > MOST_CONFIGURATION_FILES) {
            throw GradleException(
                "Can't read the app's iOS deployment target: its configuration files include more than $MOST_CONFIGURATION_FILES " +
                    "others, the last of them $file. Tell Core what it is: lokalSdkHost { ios { minimumVersion = " +
                    "\"$CORE_IOS_MINIMUM\" } }, with the app's own target.",
            )
        }
        val chain = including + (runCatching { file.canonicalFile }.getOrNull() ?: file.absoluteFile)
        runCatching { file.readLines() }.getOrNull().orEmpty().forEach { line ->
            val included = INCLUDE.find(line)?.groupValues?.get(1)
            if (included != null) {
                // Beside the including file, unless it's written as an absolute path. The extension may be left off.
                val named = File(included).takeIf { it.isAbsolute } ?: File(file.parentFile, included)
                val found = named.takeIf { it.isFile } ?: File("${named.path}.xcconfig").takeIf { named.extension.isEmpty() && it.isFile }
                // A file that includes itself, directly or through others, is read once: Xcode refuses such a project.
                if (found != null && (runCatching { found.canonicalFile }.getOrNull() ?: found.absoluteFile) !in chain) read(found, chain)
                return@forEach
            }
            val (conditions, written) = ASSIGNMENT.find(line)?.destructured ?: return@forEach
            val value = written.trim().trimEnd(';').trim()
            val each = CONDITION.findAll(conditions).map { it.groupValues[1].trim() to it.groupValues[2].trim() }.toList()
            when {
                each.isEmpty() -> plain = value
                each.any { (key, wanted) -> key == "config" && !matches(wanted, configuration) } -> Unit
                each.all { (key, _) -> key == "config" } -> conditional = value
                else -> conditional = "IPHONEOS_DEPLOYMENT_TARGET$conditions"
            }
        }
    }

    /** Whether [name] is what a condition asks for: `*` stands for any run of characters. */
    private fun matches(wanted: String, name: String) =
        Regex(wanted.split('*').joinToString(".*") { Regex.escape(it) }).matches(name)

    private companion object {
        val INCLUDE = Regex("""^\s*#include\??\s*"([^"]+)"""")
        val ASSIGNMENT = Regex("""^\s*IPHONEOS_DEPLOYMENT_TARGET((?:\[[^\]]*\])*)\s*=\s*(.*?)\s*(?://.*)?$""")
        val CONDITION = Regex("""\[([^=\]]*)=([^\]]*)\]""")
    }
}

/** The objects of one kind in a project file, by ID: each one's text between its braces. */
private fun objects(text: String, isa: String): Map<String, String> {
    val section = Regex("""/\* Begin $isa section \*/(.*?)/\* End $isa section \*/""", RegexOption.DOT_MATCHES_ALL)
        .find(text)?.groupValues?.get(1) ?: return emptyMap()
    return Regex("""\t\t($ID)(?: /\*.*?\*/)? = \{(.*?)\n\t\t\};""", RegexOption.DOT_MATCHES_ALL)
        .findAll(section).associate { it.groupValues[1] to it.groupValues[2] }
}

/**
 * The deployment target written in a build configuration. One written for some builds only, such as
 * `"IPHONEOS_DEPLOYMENT_TARGET[sdk=iphoneos*]"`, is given as its name, which isn't a version: it's unreadable.
 */
private fun inlineSetting(body: String): String? =
    Regex("""\n\s*"(IPHONEOS_DEPLOYMENT_TARGET\[[^"]*)" = """).find(body)?.groupValues?.get(1) ?: setting(body, "IPHONEOS_DEPLOYMENT_TARGET")

/** A setting's value in an object's text, without its quotes. */
private fun setting(body: String, key: String): String? =
    Regex("""\n\s*$key = ([^;]+);""").find(body)?.groupValues?.get(1)?.trim()?.trim('"')

private const val GROUP_DEPTH = 20
private const val MOST_CONFIGURATION_FILES = 100
private const val ID = "[0-9A-Fa-f]{24}"
private val OBJECT_ID = Regex(ID)
private val IOS_VERSION = Regex("[0-9]+(\\.[0-9]+){0,2}")
