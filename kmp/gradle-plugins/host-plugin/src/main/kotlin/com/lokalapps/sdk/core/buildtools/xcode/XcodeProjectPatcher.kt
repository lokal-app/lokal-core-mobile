package com.lokalapps.sdk.core.buildtools.xcode

import com.lokalapps.sdk.core.buildtools.record.CreatedArray
import com.lokalapps.sdk.core.buildtools.record.PackageRecord
import com.lokalapps.sdk.core.buildtools.record.ResourceXcode
import com.lokalapps.sdk.core.buildtools.resolvePbxproj
import com.lokalapps.sdk.core.buildtools.spm.generatedPackageDir

import org.gradle.api.GradleException
import org.gradle.api.Project
import java.io.File
import java.nio.file.Paths
import java.security.MessageDigest

/** The objects a sync created for the local package: their ids, and the arrays it had to create to hold them. */
internal class PackageObjects(
    val target: String,
    val relativePath: String,
    val buildFile: String,
    val packageReference: String,
    val productDependency: String,
    val createdArrays: List<CreatedArray>,
)

/**
 * What a sync did for one resource. [fileReference] is the reference the resource uses, created now or not;
 * [buildFile] is the build file put into the app's Resources phase now, null when it was already there.
 */
internal class ResourceWiring(
    val target: String,
    val fileReference: String,
    val createdFileReference: Boolean,
    val groupEntry: Boolean,
    val buildFile: String?,
    val createdBuildFile: Boolean,
) {
    val changed get() = createdFileReference || groupEntry || buildFile != null
}

/** What a sync did to the Xcode project. [localPackage] is null when the package was already wired. */
class XcodeProjectPatch internal constructor(
    internal val pbxproj: File? = null,
    internal val localPackage: PackageObjects? = null,
    internal val resources: Map<File, ResourceWiring> = emptyMap(),
)

fun patchXcodeProjectIfConfigured(
    project: Project,
    iosXcodeProject: String?,
    umbrellaProductName: String,
    bundledResources: List<String> = emptyList(),
): XcodeProjectPatch {
    val path = iosXcodeProject ?: return XcodeProjectPatch()
    val pbxproj = resolvePbxproj(project, path)
    val packageDir = generatedPackageDir(project)
    val wiring = wireLocalPackage(pbxproj, packageDir, umbrellaProductName)
    if (wiring.changed) {
        project.logger.lifecycle(
            "LokalCoreSDK: wired local package '$umbrellaProductName' into $pbxproj",
        )
    }
    val resources = linkedMapOf<File, ResourceWiring>()
    // Add supplied resources to the app target so bundle lookups can find them at runtime.
    bundledResources.forEach { resourcePath ->
        val resource = project.file(resourcePath)
        if (!resource.isFile) {
            throw GradleException(
                "LokalCoreSDK: bundled resource '$resourcePath' does not exist. " +
                    "Generate the file before requesting Xcode resource wiring.",
            )
        }
        val wired = wireResourceFile(pbxproj, resource)
        resources[resource] = wired
        if (wired.changed) {
            project.logger.lifecycle(
                "LokalCoreSDK: wired resource '${resource.name}' into $pbxproj",
            )
        }
    }
    return XcodeProjectPatch(pbxproj, wiring.created, resources)
}

internal fun applicationTargetIdentifiers(pbxproj: File): Set<String> {
    val text = runCatching { pbxproj.readText() }.getOrNull() ?: return emptySet()
    val section = Regex(
        """/\* Begin PBXNativeTarget section \*/(.*?)/\* End PBXNativeTarget section \*/""",
        RegexOption.DOT_MATCHES_ALL,
    ).find(text)?.groupValues?.get(1) ?: return emptySet()

    return Regex(
        """\t\t([0-9A-Fa-f]{24}) /\* .*? \*/ = \{.*?\n\t\t\};""",
        RegexOption.DOT_MATCHES_ALL,
    ).findAll(section)
        .filter { it.value.contains("com.apple.product-type.application") }
        .flatMap { match ->
            val name = Regex("""\n\t\t\tname = ([^;]+);""").find(match.value)
                ?.groupValues?.get(1)?.trim()?.trim('"')
            listOfNotNull(match.groupValues[1], name)
        }
        .toSet()
}

private fun wireResourceFile(pbxproj: File, resource: File): ResourceWiring {
    val original = pbxproj.readText()
    var text = original
    // Same anchor as wireLocalPackage's relativePath: the dir CONTAINING the .xcodeproj, which
    // is what a pathless mainGroup with sourceTree "<group>" resolves against.
    val projectSrcRoot = pbxproj.parentFile.parentFile
        ?: error("$pbxproj is not inside an .xcodeproj bundle")
    val relPath = projectSrcRoot.toPath().toAbsolutePath().normalize()
        .relativize(resource.toPath().toAbsolutePath().normalize()).toString()
    val name = resource.name
    val mainGroupId = Regex("""mainGroup = ([0-9A-Fa-f]{24})""").find(text)?.groupValues?.get(1)
        ?: throw GradleException("$pbxproj has no mainGroup to add '$name' to.")
    val objects = pbxObjects(text)
    // Already referenced (by us on a previous sync, or by hand in Xcode): reuse it, and only check it's in the
    // app's Resources phase, which the user may have taken it out of.
    val existingReference = resourceReference(objects, mainGroupId, projectSrcRoot, resource, pbxproj)
    val fileRefId = existingReference ?: pbxId("$relPath|fileref", text)
    if (existingReference == null) {
        val fileType = if (resource.extension.equals("json", ignoreCase = true)) "text.json" else "text"
        val fileRefObject = "\t\t$fileRefId /* $name */ = {isa = PBXFileReference; " +
            "lastKnownFileType = $fileType; path = ${pbxValue(relPath)}; sourceTree = SOURCE_ROOT; };\n"
        text = addObjectToSection(text, "PBXFileReference", fileRefObject)
    }
    val groupEntry = objects.values.none { fileRefId in pbxArrayIds(it, "children") }
    if (groupEntry) {
        text = insertIntoArrayById(text, mainGroupId, "children", "\t\t\t\t$fileRefId /* $name */,\n", pbxproj)
    }

    val (appTargetBlock, _) = singleApplicationTarget(pbxproj, text)
    val resourcesPhaseId = Regex("""([0-9A-Fa-f]{24}) /\* Resources \*/""")
        .find(appTargetBlock)?.groupValues?.get(1)
        ?: throw GradleException(
            "app target in $pbxproj has no Resources build phase to add '$name' to. Add one in " +
                "Xcode, or add the file to your app target by hand and leave " +
                "lokalSdkHost { ios { xcodeProject } } unset.",
        )
    val appFiles = pbxArrayIds(objects[resourcesPhaseId].orEmpty(), "files")
    val buildFiles = objects.filterValues { body ->
        pbxProperty(body, "isa") == "PBXBuildFile" &&
            Regex("""\bfileRef\s*=\s*$fileRefId\b""").containsMatchIn(body)
    }.keys
    var addedBuildFile: String? = null
    var createdBuildFile = false
    if (buildFiles.none { it in appFiles }) {
        // A build-file entry owned by another target stays there; an unused entry can be reused.
        val usedFiles = objects.values.flatMap { pbxArrayIds(it, "files") }.toSet()
        val unusedBuildFile = buildFiles.firstOrNull { it !in usedFiles }
        val buildFileId = unusedBuildFile ?: pbxId("$relPath|resourcebuildfile", text)
        addedBuildFile = buildFileId
        createdBuildFile = unusedBuildFile == null
        if (unusedBuildFile == null) {
            val buildFileObject = "\t\t$buildFileId /* $name in Resources */ = " +
                "{isa = PBXBuildFile; fileRef = $fileRefId /* $name */; };\n"
            text = addObjectToSection(text, "PBXBuildFile", buildFileObject)
        }
        text = insertIntoArrayById(
            text, resourcesPhaseId, "files", "\t\t\t\t$buildFileId /* $name in Resources */,\n", pbxproj,
        )
    }
    if (text != original) pbxproj.writeText(text)
    return ResourceWiring(targetName(appTargetBlock), fileRefId, existingReference == null, groupEntry, addedBuildFile, createdBuildFile)
}

/**
 * Takes out what [record] says was added for a resource. A file reference something else still uses stays, with its
 * place in the navigator; so does anything that no longer looks like what was recorded. True when the project changed.
 */
internal fun unwireResourceFile(pbxproj: File, record: ResourceXcode): Boolean {
    if (!pbxproj.isFile) return false
    val original = pbxproj.readText()
    var text = original
    val reference = record.fileReference
    record.buildFile?.let { buildFile ->
        val body = pbxObjects(text)[buildFile] ?: return@let
        if (pbxProperty(body, "isa") != "PBXBuildFile" || !Regex("""\bfileRef\s*=\s*$reference\b""").containsMatchIn(body)) return@let
        text = removeArrayEntries(text, buildFile)
        if (record.createdBuildFile) text = removeObject(text, buildFile)
    }
    if (pbxProperty(pbxObjects(text)[reference].orEmpty(), "isa") == "PBXFileReference") {
        val groupEntries = arrayEntry(reference).findAll(text).count()
        val uses = Regex("""\b$reference\b""").findAll(text).count() - 1 - groupEntries // all but its definition and navigator entries
        if (uses == 0) {
            if (record.groupEntry || record.createdFileReference) text = removeArrayEntries(text, reference)
            if (record.createdFileReference) text = removeObject(text, reference)
        }
    }
    text = removeEmptySection(removeEmptySection(text, "PBXBuildFile"), "PBXFileReference")
    if (text == original) return false
    pbxproj.writeText(text)
    return true
}

/**
 * Takes the local package out again: the three objects [record] names, the lines that point at them, and the arrays
 * and sections created for them once they are empty. An object that no longer looks like what was recorded stays.
 * True when the project changed.
 */
internal fun unwireLocalPackage(pbxproj: File, record: PackageRecord): Boolean {
    if (!pbxproj.isFile) return false
    val original = pbxproj.readText()
    var text = original
    val objects = pbxObjects(text)
    listOf(
        record.buildFile to "PBXBuildFile",
        record.productDependency to "XCSwiftPackageProductDependency",
        record.packageReference to "XCLocalSwiftPackageReference",
    ).forEach { (id, isa) ->
        if (pbxProperty(objects[id].orEmpty(), "isa") != isa) return@forEach
        text = removeObject(removeArrayEntries(text, id), id)
    }
    record.createdArrays.forEach { text = removeEmptyArray(text, it.owner, it.key) }
    listOf("PBXBuildFile", "XCLocalSwiftPackageReference", "XCSwiftPackageProductDependency").forEach { text = removeEmptySection(text, it) }
    if (text == original) return false
    pbxproj.writeText(text)
    return true
}

private fun arrayEntry(id: String) = Regex("""^[ \t]*$id(?: /\*[^\n]*?\*/)?,\r?\n""", RegexOption.MULTILINE)

/** Removes every array line that points at [id]. */
private fun removeArrayEntries(text: String, id: String): String = arrayEntry(id).replace(text, "")

private fun removeObject(text: String, id: String): String =
    Regex("""^\t\t$id(?: /\* [^\n]*? \*/)? = \{(?:[^\n]*\};|\n.*?\n\t\t\};)\n""", setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))
        .replaceFirst(text, "")

private fun removeEmptySection(text: String, sectionName: String): String =
    text.replace("\n/* Begin $sectionName section */\n/* End $sectionName section */\n", "")

private fun removeEmptyArray(text: String, objectId: String, key: String): String {
    val block = objectBlock(text, objectId) ?: return text
    return text.replace(block, block.replaceFirst("\t\t\t$key = (\n\t\t\t);\n", ""))
}

private fun objectBlock(text: String, objectId: String): String? = Regex(
    """^\t\t$objectId(?: /\* [^\n]*? \*/)? = \{.*?\n\t\t\};""",
    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.MULTILINE),
).find(text)?.value

private fun hasArray(text: String, objectId: String, key: String): Boolean = objectBlock(text, objectId)?.contains("$key = (\n") == true

/**
 * The file reference that already points at [resource], or null. Only a reference with the resource's file name can
 * point at it, so only those are resolved: through their groups to a folder on disk. One that can't be resolved, or
 * two that point at the resource, fail the build: guessing could copy the file twice or not at all.
 */
private fun resourceReference(
    objects: Map<String, String>,
    mainGroupId: String,
    sourceRoot: File,
    resource: File,
    pbxproj: File,
): String? {
    val parents = mutableMapOf<String, MutableList<String>>()
    objects.forEach { (id, body) ->
        if (pbxProperty(body, "isa") in setOf("PBXGroup", "PBXVariantGroup")) {
            pbxArrayIds(body, "children").forEach { child -> parents.getOrPut(child) { mutableListOf() } += id }
        }
    }
    fun resolve(id: String, visited: Set<String> = emptySet()): java.nio.file.Path {
        require(id !in visited) { "cyclic group ownership for $id" }
        val body = objects.getValue(id)
        val path = pbxProperty(body, "path").orEmpty()
        require('$' !in path) { "unresolved build-setting path '$path'" }
        val base = when (val tree = pbxProperty(body, "sourceTree") ?: "<group>") {
            "SOURCE_ROOT" -> sourceRoot.toPath()
            "<absolute>" -> {
                require(Paths.get(path).isAbsolute) { "non-absolute path '$path' with <absolute> sourceTree" }
                sourceRoot.toPath()
            }
            // The main group has no path: it stands for the folder holding the .xcodeproj.
            "<group>" -> if (id == mainGroupId) sourceRoot.toPath() else {
                val owners = parents[id].orEmpty()
                require(owners.size == 1) { "expected one parent group for $id, found ${owners.joinToString()}" }
                resolve(owners.single(), visited + id)
            }
            else -> throw IllegalArgumentException("unsupported sourceTree '$tree'")
        }
        return base.resolve(path).toAbsolutePath().normalize()
    }
    val expected = resource.toPath().toAbsolutePath().normalize()
    val matches = objects.filter { (id, body) ->
        try {
            if (pbxProperty(body, "isa") != "PBXFileReference") return@filter false
            val path = pbxProperty(body, "path")
            val sameName = path?.let { File(it).name == resource.name } == true || pbxProperty(body, "name") == resource.name
            if (!sameName) return@filter false
            require(path != null) { "file reference has no path" }
            resolve(id) == expected
        } catch (failure: IllegalArgumentException) {
            throw GradleException("$pbxproj: cannot resolve resource '$resource' against file reference $id: ${failure.message}", failure)
        }
    }.keys
    if (matches.size > 1) throw GradleException("$pbxproj: resource '$resource' has ambiguous file references ${matches.joinToString()}")
    return matches.singleOrNull()
}

private fun pbxObjects(text: String): Map<String, String> =
    Regex("""^\t\t([0-9A-Fa-f]{24})(?: /\* [^\n]*? \*/)? = \{(.*?)\};""",
        setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL))
        .findAll(text).associate { it.groupValues[1] to it.groupValues[2] }

private fun pbxProperty(body: String, name: String): String? {
    val value = Regex("""(?:^|[;\n])\s*${Regex.escape(name)}\s*=\s*("(?:\\.|[^"\\])*"|[^;]*);""")
        .find(body)?.groupValues?.get(1)?.trim() ?: return null
    if (!value.startsWith('"')) return value
    return Regex("""\\(.)""").replace(value.substring(1, value.length - 1)) { match ->
        require(match.groupValues[1] in listOf("\\", "\"")) { "unsupported escape in PBX value '$value'" }
        match.groupValues[1]
    }
}

private fun pbxArrayIds(body: String, name: String): Set<String> {
    val contents = Regex("""\b${Regex.escape(name)}\s*=\s*\((.*?)\);""", RegexOption.DOT_MATCHES_ALL)
        .find(body)?.groupValues?.get(1) ?: return emptySet()
    val withoutComments = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL).replace(contents, "")
    return Regex("""\b[0-9A-Fa-f]{24}\b""").findAll(withoutComments).map { it.value }.toSet()
}

internal class PackageWiring(val changed: Boolean, val created: PackageObjects? = null)

private fun wireLocalPackage(pbxproj: File, packageDir: File, umbrellaProductName: String): PackageWiring {
    var text = pbxproj.readText()

    // relativePath is resolved by Xcode against the directory that CONTAINS the .xcodeproj
    // bundle (pbxproj → .xcodeproj → that dir), matching the demo's ../composeApp/... value.
    val projectSrcRoot = pbxproj.parentFile.parentFile
        ?: error("$pbxproj is not inside an .xcodeproj bundle")
    val relativePath = projectSrcRoot.toPath().toAbsolutePath().normalize()
        .relativize(packageDir.toPath().toAbsolutePath().normalize())
        .toString()
    val relPathValue = pbxValue(relativePath)

    // Idempotency: a reference already pointing at our package → nothing to do.
    // Xcode may add or remove quotes when it rewrites project files, so compare
    // normalized path values instead of their serialized PBX spelling.
    if (hasLocalPackageReference(text, relativePath)) return PackageWiring(updatePackageProduct(pbxproj, text, relativePath, umbrellaProductName))

    text = ensureLocalPackageObjectVersion(pbxproj, text)

    // The one application target and its Frameworks build phase. Scoping every array edit to
    // these specific object IDs is what keeps the patch surgical on multi-target projects.
    val (appTargetBlock, appTargetId) = singleApplicationTarget(pbxproj, text)
    val frameworksPhaseId = Regex("""([0-9A-Fa-f]{24}) /\* Frameworks \*/""")
        .find(appTargetBlock)?.groupValues?.get(1)
        ?: throw GradleException(
            "app target in $pbxproj has no Frameworks build phase to link the package " +
                "product into. Add one in Xcode, or wire the local package by hand.",
        )

    // Deterministic 24-hex object IDs (role-salted), guaranteed absent from the file.
    val localRefId = pbxId("$relativePath|localref", text)
    val productDepId = pbxId("$relativePath|$umbrellaProductName|productdep", text)
    val buildFileId = pbxId("$relativePath|$umbrellaProductName|buildfile", text)

    val localRefComment = "XCLocalSwiftPackageReference \"${packageDir.name}\""

    // 1. PBXBuildFile object (one-liner, exactly Xcode's shape) + its Frameworks files entry.
    // Newer Xcode projects (file-system-synchronized groups) can lack a PBXBuildFile section
    // entirely, so create it if absent — same as the two package sections added below.
    val buildFileObject = "\t\t$buildFileId /* $umbrellaProductName in Frameworks */ = " +
        "{isa = PBXBuildFile; productRef = $productDepId /* $umbrellaProductName */; };\n"
    text = addObjectToSection(text, "PBXBuildFile", buildFileObject)
    val createdArrays = mutableListOf<CreatedArray>()
    fun noteArray(owner: String, key: String) { if (!hasArray(text, owner, key)) createdArrays += CreatedArray(owner, key) }
    noteArray(frameworksPhaseId, "files")
    text = insertIntoArrayById(
        text, frameworksPhaseId, "files",
        "\t\t\t\t$buildFileId /* $umbrellaProductName in Frameworks */,\n", pbxproj,
    )

    // 2. XCLocalSwiftPackageReference object + the project's packageReferences entry. Added
    //    before the XCSwiftPackageProductDependency section below so, when both sections are
    //    freshly created, they land in Xcode's conventional alphabetical section order — no
    //    spurious reorder diff the first time the project is opened and saved in Xcode.
    val localRefObject =
        "\t\t$localRefId /* $localRefComment */ = {\n" +
        "\t\t\tisa = XCLocalSwiftPackageReference;\n" +
        "\t\t\trelativePath = $relPathValue;\n" +
        "\t\t};\n"
    text = addObjectToSection(text, "XCLocalSwiftPackageReference", localRefObject)
    val projectId = Regex("""([0-9A-Fa-f]{24}) /\* Project object \*/""")
        .find(text)?.groupValues?.get(1)
        ?: throw GradleException("$pbxproj has no PBXProject object to add packageReferences to.")
    noteArray(projectId, "packageReferences")
    text = insertIntoArrayById(
        text, projectId, "packageReferences",
        "\t\t\t\t$localRefId /* $localRefComment */,\n", pbxproj,
    )

    // 3. XCSwiftPackageProductDependency object + the target's packageProductDependencies entry.
    val productDepObject =
        "\t\t$productDepId /* $umbrellaProductName */ = {\n" +
        "\t\t\tisa = XCSwiftPackageProductDependency;\n" +
        "\t\t\tpackage = $localRefId /* $localRefComment */;\n" +
        "\t\t\tproductName = ${pbxValue(umbrellaProductName)};\n" +
        "\t\t};\n"
    text = addObjectToSection(text, "XCSwiftPackageProductDependency", productDepObject)
    noteArray(appTargetId, "packageProductDependencies")
    text = insertIntoArrayById(
        text, appTargetId, "packageProductDependencies",
        "\t\t\t\t$productDepId /* $umbrellaProductName */,\n", pbxproj,
    )

    pbxproj.writeText(text)
    return PackageWiring(true, PackageObjects(targetName(appTargetBlock), relativePath, buildFileId, localRefId, productDepId, createdArrays))
}

/** The `name` of a PBXNativeTarget object, as Xcode shows it. */
private fun targetName(targetBlock: String): String =
    Regex("""\n\t\t\tname = ([^;]+);""").find(targetBlock)?.groupValues?.get(1)?.trim()?.trim('"').orEmpty()

private val localPackageRelativePathPattern =
    Regex("""relativePath\s*=\s*(?:"([^"]*)"|([^;]+));""")

internal fun hasLocalPackageReference(text: String, relativePath: String): Boolean {
    val expected = normalizePbxPath(relativePath)
    return localPackageRelativePathPattern.findAll(text).any { match ->
        val serializedPath = match.groups[1]?.value ?: match.groups[2]?.value.orEmpty().trim()
        normalizePbxPath(serializedPath) == expected
    }
}

private fun normalizePbxPath(path: String): String =
    runCatching { Paths.get(path).normalize().toString() }
        .getOrDefault(path)
        .replace('\\', '/')

internal fun ensureLocalPackageObjectVersion(pbxproj: File, text: String): String {
    val objectVersion = Regex("""objectVersion = (\d+);""").find(text)
        ?.groupValues?.get(1)?.toIntOrNull()
    if (objectVersion == null) {
        throw GradleException(
            "$pbxproj has no numeric objectVersion; cannot safely add a local Swift package " +
                "reference. Repair the project in Xcode, or wire the local package by hand and " +
                "leave lokalSdkHost { ios { xcodeProject } } unset.",
        )
    }
    return if (objectVersion < 56) {
        text.replaceFirst(Regex("""objectVersion = \d+;"""), "objectVersion = 56;")
    } else {
        text
    }
}

private fun singleApplicationTarget(pbxproj: File, text: String): Pair<String, String> {
    val section = Regex(
        """/\* Begin PBXNativeTarget section \*/(.*?)/\* End PBXNativeTarget section \*/""",
        RegexOption.DOT_MATCHES_ALL,
    ).find(text)?.groupValues?.get(1)
        ?: throw GradleException("$pbxproj has no PBXNativeTarget section — not an app project?")

    val blocks = Regex(
        """\t\t([0-9A-Fa-f]{24}) /\* .*? \*/ = \{.*?\n\t\t\};""",
        RegexOption.DOT_MATCHES_ALL,
    ).findAll(section)
        .filter { it.value.contains("com.apple.product-type.application") }
        .map { it.value to it.groupValues[1] }
        .toList()

    return when (blocks.size) {
        1 -> blocks.single()
        0 -> throw GradleException(
            "$pbxproj has no application target to wire the package into.",
        )
        else -> throw GradleException(
            "$pbxproj has ${blocks.size} application targets; can't tell which to wire. " +
                "Wire the local package by hand and leave lokalSdkHost { ios { xcodeProject } } unset.",
        )
    }
}

private fun insertIntoArrayById(
    text: String,
    objectId: String,
    key: String,
    entry: String,
    pbxproj: File,
): String {
    val block = Regex(
        """^\t\t$objectId(?: /\* [^\n]*? \*/)? = \{.*?\n\t\t\};""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.MULTILINE),
    ).find(text)?.value
        ?: throw GradleException("$pbxproj: object $objectId not found while adding $key.")

    val opening = "$key = (\n"
    val newBlock = if (block.contains(opening)) {
        block.replaceFirst(opening, opening + entry)
    } else {
        // Create the array. Anchor before the first key Xcode keeps after it, so the new
        // array lands in a natural spot; fall back to the object's closing brace.
        val arrayDecl = "\t\t\t$key = (\n$entry\t\t\t);\n"
        val anchor = when {
            block.contains("\t\t\tproductName = ") -> "\t\t\tproductName = "
            block.contains("\t\t\tproductRefGroup = ") -> "\t\t\tproductRefGroup = "
            else -> null
        }
        if (anchor != null) block.replaceFirst(anchor, arrayDecl + anchor)
        else block.replaceFirst("\n\t\t};", "\n$arrayDecl\t\t};")
    }
    return text.replace(block, newBlock)
}

private fun addObjectToSection(text: String, sectionName: String, objectText: String): String {
    val begin = "/* Begin $sectionName section */"
    val end = "/* End $sectionName section */"
    return if (text.contains(begin)) {
        text.replace(end, objectText + end)
    } else {
        val section = "\n$begin\n$objectText$end\n"
        text.replace("\t};\n\trootObject = ", section + "\t};\n\trootObject = ")
    }
}

private fun pbxValue(value: String): String =
    if (value.matches(Regex("[A-Za-z0-9._/-]+"))) value
    else "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

private fun pbxId(seed: String, existing: String): String {
    fun hex(s: String) = MessageDigest.getInstance("SHA-1")
        .digest(s.toByteArray(Charsets.UTF_8))
        .take(12).joinToString("") { "%02X".format(it.toInt() and 0xFF) }
    var salt = 0
    var id = hex(seed)
    while (existing.contains(id)) id = hex("$seed#${salt++}")
    return id
}


/** A generated package keeps its path when its umbrella name changes. Update that binding in place. */
private fun updatePackageProduct(pbxproj: File, text: String, relativePath: String, product: String): Boolean {
    val objects = Regex("""([0-9A-Fa-f]{24}) /\*.*?\*/ = \{([^{}]*)\};""", RegexOption.DOT_MATCHES_ALL)
    val reference = objects.findAll(text).firstOrNull {
        it.groupValues[2].contains("isa = XCLocalSwiftPackageReference;") && hasLocalPackageReference(it.value, relativePath)
    } ?: error("$pbxproj: could not locate the existing local package binding")
    val products = objects.findAll(text).filter {
        it.groupValues[2].contains("isa = XCSwiftPackageProductDependency;") &&
            Regex("""package = ${reference.groupValues[1]}\b""").containsMatchIn(it.value)
    }.toList()
    require(products.size == 1) { "$pbxproj: expected one umbrella product for the generated package, found ${products.size}" }
    val binding = products.single()
    val name = Regex("""productName = (?:"([^"]*)"|([^;]+));""").find(binding.value)
        ?: error("$pbxproj: package product has no productName")
    val previous = name.groups[1]?.value ?: name.groupValues[2].trim()
    if (previous == product) return false
    val updated = binding.value.replaceRange(name.range, "productName = ${pbxValue(product)};")
    pbxproj.writeText(text.replaceRange(binding.range, updated)
        .replace("/* $previous */", "/* $product */")
        .replace("/* $previous in Frameworks */", "/* $product in Frameworks */"))
    return true
}
