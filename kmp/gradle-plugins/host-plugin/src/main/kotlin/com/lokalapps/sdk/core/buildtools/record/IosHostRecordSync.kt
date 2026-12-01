package com.lokalapps.sdk.core.buildtools.record

import com.lokalapps.sdk.core.buildtools.InfoPlistEntries
import com.lokalapps.sdk.core.buildtools.IosHostConfiguration
import com.lokalapps.sdk.core.buildtools.contributions.ContributionSources
import com.lokalapps.sdk.core.buildtools.contributions.HostRequirements
import com.lokalapps.sdk.core.buildtools.hostPluginVersion
import com.lokalapps.sdk.core.buildtools.resolvePbxproj
import com.lokalapps.sdk.core.buildtools.xcode.appOwnedInfoPlistKeys
import com.lokalapps.sdk.core.buildtools.xcode.configuredInfoPlist
import com.lokalapps.sdk.core.buildtools.xcode.hasLocalPackageReference
import com.lokalapps.sdk.core.buildtools.xcode.hasPreAction
import com.lokalapps.sdk.core.buildtools.xcode.infoPlistKeys
import com.lokalapps.sdk.core.buildtools.xcode.patchXcodeProjectIfConfigured
import com.lokalapps.sdk.core.buildtools.xcode.patchXcodeSchemesIfConfigured
import com.lokalapps.sdk.core.buildtools.xcode.removePreAction
import com.lokalapps.sdk.core.buildtools.xcode.syncInfoPlist
import com.lokalapps.sdk.core.buildtools.xcode.unwireLocalPackage
import com.lokalapps.sdk.core.buildtools.xcode.unwireResourceFile
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File

internal const val CLEAN_TASK_NAME = "lokalCleanIosHost"
private const val RECORD_SEARCH_DEPTH = 3

/**
 * Where the record goes: beside the files it describes, so it is committed, moved and deleted with them. That is the
 * folder holding the `.xcodeproj`; without one, the Info.plist's folder; without that, the folder holding the first
 * listed scheme's project; without that, `../iosApp` when it exists. The first is where it is written; a record an earlier configuration left in
 * a later one, or a few folders above, is still read, and moved. Empty when the host has the plugin touch none of its files.
 */
internal fun recordDirectories(project: Project, configuration: IosHostConfiguration): List<File> = listOfNotNull(
    configuration.xcodeProject?.let { resolvePbxproj(project, it).parentFile.parentFile },
    configuration.infoPlist?.let { project.file(it).parentFile },
    // scheme → xcschemes → xcshareddata → the .xcodeproj or .xcworkspace → the folder holding it.
    configuration.schemes?.firstOrNull()?.let { project.file(it).parentFile?.parentFile?.parentFile?.parentFile },
    // The conventional app folder, where modules write the files they bundle when the host sets no path.
    project.file("../iosApp").takeIf { it.isDirectory },
).map { it.absoluteFile.normalize() }.distinct()

/**
 * Applies what the selected modules need to the app's own iOS files, takes out what an earlier sync added and nothing
 * asks for any more, and writes down what is there now.
 */
internal fun syncIosHostFiles(
    project: Project,
    configuration: IosHostConfiguration,
    product: String,
    requirements: HostRequirements,
    prebuildScript: File?,
    version: String = hostPluginVersion,
) {
    val directories = recordDirectories(project, configuration)
    val found = directories.firstNotNullOfOrNull { directory -> readHostRecord(directory)?.let { directory to it } }
        // The .xcodeproj usually sits a folder or two above the Info.plist, so a record written beside it is still
        // found there after the host stops setting `xcodeProject`. Only this module's own record counts.
        ?: directories.flatMap { generateSequence(it.parentFile) { parent -> parent.parentFile }.take(RECORD_SEARCH_DEPTH).toList() }.distinct()
            .firstNotNullOfOrNull { directory -> readHostRecord(directory)?.takeIf { it.host == project.path }?.let { directory to it } }
    val previous = found?.second
    if (previous != null && previous.host != project.path) {
        throw GradleException(
            "${recordFile(found.first)} belongs to the Gradle module '${previous.host}', and '${project.path}' is set up to " +
                "change the same iOS files. Only one module can own an iOS app's files. If the module was renamed, " +
                "change \"host\" in that file to '${project.path}'.",
        )
    }
    val log = { message: String -> project.logger.lifecycle("LokalCoreSDK: $message") }
    fun recorded(path: String): File = File(path).let { if (it.isAbsolute) it else File(found!!.first, path) }.normalize()

    // Info.plist.
    val plistFile = configuration.infoPlist?.let { configuredInfoPlist(project, it).absoluteFile.normalize() }
    // The plugin changes one Info.plist; one recorded elsewhere is from an earlier configuration, and is cleaned.
    val previousPlists = previous?.infoPlists.orEmpty()
    val samePlist = previousPlists.firstOrNull { recorded(it.path) == plistFile }
    // Usage descriptions SDKs word differently: the app's own text settles them. Without it the build stops here,
    // before any file changes. Without a managed Info.plist the app adds them by hand, so it's only a warning.
    if (requirements.descriptionConflicts.isNotEmpty()) {
        val appOwned = plistFile?.let { appOwnedInfoPlistKeys(it, samePlist).keys }.orEmpty()
        unsettledDescriptions(requirements.descriptionConflicts, appOwned)?.let { message ->
            if (plistFile != null) throw GradleException(message)
            project.logger.warn("LokalCoreSDK: $message")
        }
    }
    previousPlists.filter { it !== samePlist }.forEach { cleanInfoPlist(recorded(it.path), it, log) }
    val plistRecord = plistFile?.let { file ->
        // Core's default descriptions this sync adds: App Store review may want wording that names the app's own uses.
        val defaultsAdded = requirements.origins.plistStrings.filterValues { it == CORE_SOURCE }.keys - infoPlistKeys(file)
        val sync = syncInfoPlist(file, "", requirements.infoPlist, requirements.origins, samePlist, version)
        if (sync.added > 0) log("merged ${sync.added} Info.plist value(s) into $file")
        defaultsAdded.forEach { key ->
            log("added Core's default $key to $file. App Store review wants it to say why this app needs it: replace it with your own.")
        }
        sync.removed.forEach { log("removed '$it' from $file: nothing asks for it any more") }
        sync.record?.let { file to it }
    }

    // Xcode project: the local package and bundled resources.
    val patch = patchXcodeProjectIfConfigured(project, configuration.xcodeProject, product, requirements.resources)
    val pbxproj = patch.pbxproj?.absoluteFile?.normalize()
    // Likewise one Xcode project: one recorded elsewhere is cleaned, with what was recorded for it.
    val previousProjects = previous?.xcodeProjects.orEmpty()
    val sameProjectRecord = pbxproj?.let { file -> previousProjects.firstOrNull { recorded(it.path) == file.parentFile } }
    val sameProject = sameProjectRecord != null
    previousProjects.filter { it !== sameProjectRecord }.forEach { cleanXcodeProject(found!!.first, it, previous!!.resources, log) }
    fun ResourceRecord.inThisProject() = xcode.filter { sameProject && recorded(it.project) == pbxproj!!.parentFile }
    var packages = emptyList<PackageRecord>()
    if (pbxproj != null) {
        val previousPackages = sameProjectRecord?.packages.orEmpty()
        val created = patch.localPackage
        packages = if (created != null) {
            // Wired at a new path: what was recorded points at the old one.
            previousPackages.forEach { if (unwireLocalPackage(pbxproj, it)) log("removed the local package at ${it.relativePath} from $pbxproj") }
            listOf(PackageRecord(created.target, created.relativePath, product, CORE_SOURCE, version, created.buildFile, created.packageReference, created.productDependency, created.createdArrays))
        } else {
            // The product may have been renamed in place; the record follows.
            previousPackages.filter { hasLocalPackageReference(pbxproj.readText(), it.relativePath) }.map { it.copy(product = product) }
        }
    }

    // Bundled resources. The module that lists one owns the file, so one nothing lists any more is taken out of the
    // Xcode project and deleted. They are recorded with or without an Xcode project, so a host that wires its project
    // itself (XcodeGen, Tuist) still gets the files cleaned up.
    val wanted = requirements.resources.associate { project.file(it).absoluteFile.normalize() to (requirements.origins.resources[it] ?: "unknown") }
    val previousResources = previous?.resources.orEmpty().associateBy { recorded(it.path) }
    previousResources.filterKeys { it !in wanted }.forEach { (file, record) ->
        // A changed project was cleaned above, with everything recorded for it.
        val unwired = record.inThisProject().map { unwireResourceFile(pbxproj!!, it) }.any { it }
        val deleted = file.isFile && file.delete()
        val what = listOfNotNull("took it out of $pbxproj".takeIf { unwired }, "deleted $file".takeIf { deleted })
        if (what.isNotEmpty()) log("removed resource '${file.name}' (${what.joinToString(", ")}): nothing asks for it any more")
    }
    val wirings = patch.resources.mapKeys { it.key.absoluteFile.normalize() }
    val resources = wanted.mapNotNull { (file, from) ->
        val before = previousResources[file]
        val beforeXcode = before?.inThisProject()?.firstOrNull()
        val wiring = wirings[file]
        val xcode = when {
            wiring == null -> null
            beforeXcode != null -> ResourceXcode(
                project = pbxproj!!.parentFile.path,
                target = wiring.target,
                fileReference = wiring.fileReference,
                createdFileReference = wiring.createdFileReference || (beforeXcode.createdFileReference && beforeXcode.fileReference == wiring.fileReference),
                groupEntry = wiring.groupEntry || beforeXcode.groupEntry,
                buildFile = wiring.buildFile ?: beforeXcode.buildFile,
                createdBuildFile = if (wiring.buildFile != null) wiring.createdBuildFile else beforeXcode.createdBuildFile,
            )
            wiring.changed -> ResourceXcode(
                pbxproj!!.parentFile.path, wiring.target, wiring.fileReference, wiring.createdFileReference, wiring.groupEntry,
                wiring.buildFile, wiring.createdBuildFile,
            )
            else -> null // Already wired before there was a record: the project entries count as the app's.
        }
        // Nothing on disk and nothing in the project: nothing to own.
        if (!file.isFile && xcode == null) null else file to ResourceRecord("", from, before?.addedBy ?: version, listOfNotNull(xcode))
    }

    // Schemes: the prebuild pre-action.
    val schemePatch = patchXcodeSchemesIfConfigured(project, configuration.xcodeProject, configuration.schemes, prebuildScript)
    val targeted = schemePatch.targeted.map { it.absoluteFile.normalize() }
    val added = schemePatch.added.mapKeys { it.key.absoluteFile.normalize() }
    val previousSchemes = previous?.schemes.orEmpty().associateBy { recorded(it.path) }
    previousSchemes.filterKeys { it !in targeted }.forEach { (file, record) -> removeSchemeActions(file, record, log) }
    val schemes = targeted.mapNotNull { file ->
        val before = previousSchemes[file]
        val kept = before?.preActions.orEmpty().filter { hasPreAction(file, it.title, it.script) }
        val new = added[file]
        val actions = kept + listOfNotNull(new?.let { PreActionRecord(it.title, it.script, CORE_SOURCE, version) })
        val createdPreActions = if (kept.isNotEmpty()) before!!.createdPreActions else new?.createdPreActions == true
        if (actions.isEmpty()) null else file to SchemeRecord("", createdPreActions, actions)
    }

    val directory = directories.firstOrNull() ?: return
    fun File.inRecord(): String = directory.toPath().relativize(toPath()).toString().replace(File.separatorChar, '/')
    val record = HostRecord(
        writtenBy = version,
        host = project.path,
        infoPlists = listOfNotNull(plistRecord?.let { (file, plist) -> plist.copy(path = file.inRecord()) }),
        xcodeProjects = listOfNotNull(
            pbxproj?.takeIf { packages.isNotEmpty() || resources.any { it.second.xcode.isNotEmpty() } }
                ?.let { XcodeProjectRecord(it.parentFile.inRecord(), packages) },
        ),
        schemes = schemes.map { (file, scheme) -> scheme.copy(path = file.inRecord()) },
        resources = resources.map { (file, entry) ->
            entry.copy(path = file.inRecord(), xcode = entry.xcode.map { it.copy(project = File(it.project).inRecord()) })
        },
    )
    // A newer plugin that changes nothing leaves the file as it is, so upgrading alone makes no diff.
    // Compared as written, so a record from before a field was added still gets it.
    val unchanged = previous != null && found.first == directory &&
        renderHostRecord(record.copy(writtenBy = previous.writtenBy)) == recordFile(directory).readText()
    if (!unchanged) writeHostRecord(directory, record)
    if (found != null && found.first != directory) recordFile(found.first).delete()
}

private fun cleanInfoPlist(file: File, record: InfoPlistRecord, log: (String) -> Unit) {
    if (!file.isFile) return
    syncInfoPlist(file, record.path, InfoPlistEntries(), ContributionSources(), record, "").removed
        .forEach { log("removed '$it' from $file") }
}

private fun cleanXcodeProject(directory: File, record: XcodeProjectRecord, resources: List<ResourceRecord>, log: (String) -> Unit) {
    fun resolve(path: String) = File(path).let { if (it.isAbsolute) it else File(directory, path) }.normalize()
    val projectDir = resolve(record.path)
    val pbxproj = File(projectDir, "project.pbxproj")
    resources.forEach { resource ->
        resource.xcode.filter { resolve(it.project) == projectDir }.forEach {
            if (unwireResourceFile(pbxproj, it)) log("removed resource '${File(resource.path).name}' from $pbxproj")
        }
    }
    record.packages.forEach { if (unwireLocalPackage(pbxproj, it)) log("removed the local package at ${it.relativePath} from $pbxproj") }
}

private fun removeSchemeActions(file: File, record: SchemeRecord, log: (String) -> Unit) {
    record.preActions.forEach { action ->
        if (removePreAction(file, action.title, action.script, record.createdPreActions)) log("removed the pre-action '${action.title}' from $file")
    }
}

/** Takes out everything the record in [directory] lists, then the record. False when there is no record. */
internal fun cleanIosHost(directory: File, log: (String) -> Unit): Boolean {
    val record = readHostRecord(directory) ?: return false
    fun recorded(path: String): File = File(path).let { if (it.isAbsolute) it else File(directory, path) }.normalize()
    record.infoPlists.forEach { cleanInfoPlist(recorded(it.path), it, log) }
    record.xcodeProjects.forEach { cleanXcodeProject(directory, it, record.resources, log) }
    record.schemes.forEach { removeSchemeActions(recorded(it.path), it, log) }
    record.resources.map { recorded(it.path) }.forEach { file ->
        if (file.isFile && file.delete()) log("deleted $file")
    }
    recordFile(directory).delete()
    return true
}

/**
 * Takes out of the app's iOS files everything the plugin added, and deletes the record. For the moment before the
 * plugin itself, or its `ios { }` paths, are removed from the build: the next sync with them in place adds it all back.
 */
@DisableCachingByDefault(because = "Edits the app's own iOS files in place")
abstract class CleanIosHost : DefaultTask() {
    @get:Internal abstract val recordDirectories: ListProperty<String>

    @TaskAction fun clean() {
        val cleaned = recordDirectories.get().count { cleanIosHost(File(it)) { message -> logger.lifecycle("LokalCoreSDK: $message") } }
        if (cleaned == 0) logger.lifecycle("LokalCoreSDK: no $RECORD_FILE_NAME found; the plugin has added nothing to clean up.")
    }
}

/**
 * The usage descriptions SDKs word differently ([conflicts]: by key, each module with its text) that the app hasn't
 * written itself ([appOwned]), as the message that stops the build; null when the app has settled them all.
 */
internal fun unsettledDescriptions(conflicts: Map<String, List<Pair<String, String>>>, appOwned: Set<String>): String? {
    val open = conflicts.filterKeys { it !in appOwned }
    if (open.isEmpty()) return null
    val each = open.entries.joinToString("\n\n") { (key, texts) ->
        "${texts.joinToString(" and ") { it.first }} word $key differently:\n" + texts.joinToString("\n") { "- ${it.first}: \"${it.second}\"" }
    }
    return "$each\n\nOnly the app knows all its uses, and App Store review wants the text to say why the app needs it. " +
        "Write your own in the app's Info.plist (app.json's ios.infoPlist for Expo), covering every use above. " +
        "Text the plugin added earlier doesn't count: change it."
}
