package com.lokalapps.sdk.core.buildtools.record

import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import com.lokalapps.sdk.core.buildtools.hostPluginVersion
import java.io.File

internal const val RECORD_FILE_NAME = "lokal-sdk-host.json"
internal const val RECORD_FORMAT = 1
/**
 * Which platform's files a record describes. Each platform keeps its own record beside its own files, owned by the
 * module that changes them; this plugin reads and writes only iOS ones.
 */
internal const val RECORD_PLATFORM = "ios"
private const val NOTE = "Written by Lokal Core's build plugin. Do not edit; commit it with the project."

/**
 * What the plugin has added to the app's own iOS files and is still there: the Info.plist, the Xcode project and its
 * schemes. It sits beside those files and is committed with them, so a later sync, by this or a newer plugin, can
 * take out what is no longer wanted without touching what the app had itself. Paths are relative to the record's folder.
 */
internal data class HostRecord(
    /** The plugin version that last wrote the file. */
    val writtenBy: String,
    /** The Gradle module that owns the record. */
    val host: String,
    val infoPlists: List<InfoPlistRecord> = emptyList(),
    val xcodeProjects: List<XcodeProjectRecord> = emptyList(),
    val schemes: List<SchemeRecord> = emptyList(),
    val resources: List<ResourceRecord> = emptyList(),
) {
    val isEmpty get() = infoPlists.isEmpty() && xcodeProjects.isEmpty() && schemes.isEmpty() && resources.isEmpty()
}

internal data class InfoPlistRecord(
    val path: String,
    val arrays: Map<String, ArrayRecord> = emptyMap(),
    val strings: Map<String, ValueRecord> = emptyMap(),
) {
    val isEmpty get() = arrays.isEmpty() && strings.isEmpty()
}

/** [createdKey]: the plist had no such key before the plugin added it, so the key goes when its last value does. */
internal data class ArrayRecord(val createdKey: Boolean, val values: List<ValueRecord>)

/** [from] is the module that asks for the value now; [addedBy] is the plugin version that first added it. */
internal data class ValueRecord(val value: String, val from: String, val addedBy: String)

/**
 * Who asks for what the plugin adds itself, rather than for a module: the local package, the prebuild pre-action, and
 * the Info.plist description of an optional Core module that no module gave its own text for.
 */
internal const val CORE_SOURCE = "core"

/** The Xcode project the plugin changed. The ids of the resources it wired there are kept on each [ResourceRecord]. */
internal data class XcodeProjectRecord(val path: String, val packages: List<PackageRecord> = emptyList())

/**
 * A local Swift package wired into the app target: the three objects it needs, by their ids, and the arrays that had to
 * be created to hold them. [product] is the product the app links.
 */
internal data class PackageRecord(
    /** The app target that links the product. */
    val target: String,
    val relativePath: String,
    val product: String,
    val from: String,
    val addedBy: String,
    val buildFile: String,
    val packageReference: String,
    val productDependency: String,
    val createdArrays: List<CreatedArray> = emptyList(),
)

internal data class CreatedArray(val owner: String, val key: String)

/**
 * A file a module bundles, which that module owns: it is deleted once no module lists it. [xcode] is what the plugin
 * added for it to each Xcode project and target; empty when the host wires its project itself, or it was already wired.
 */
internal data class ResourceRecord(val path: String, val from: String, val addedBy: String, val xcode: List<ResourceXcode> = emptyList())

/**
 * What a resource got in one target of an Xcode project ([project] is the `.xcodeproj`). A reference or build file
 * that was already in the project is reused rather than created, and then it stays when the resource is taken out.
 */
internal data class ResourceXcode(
    val project: String,
    val target: String,
    val fileReference: String,
    val createdFileReference: Boolean,
    val groupEntry: Boolean,
    val buildFile: String?,
    val createdBuildFile: Boolean,
)

/**
 * A shared scheme the plugin changed, and each action it added there. [createdPreActions]: the scheme had no
 * `<PreActions>` before, so the block goes with the last of them.
 */
internal data class SchemeRecord(val path: String, val createdPreActions: Boolean, val preActions: List<PreActionRecord>)

/** A pre-action, by what identifies it in the scheme, so a later version can take it out whatever it calls its own. */
internal data class PreActionRecord(val title: String, val script: String, val from: String, val addedBy: String)

internal fun recordFile(directory: File) = File(directory, RECORD_FILE_NAME)

/** Reads the record in [directory], or null when there is none. A record this plugin can't read fails the build. */
internal fun readHostRecord(directory: File): HostRecord? {
    val file = recordFile(directory)
    if (!file.isFile) return null
    fun broken(why: String): Nothing = throw GradleException("$file is not a record this plugin can read ($why). Restore it from git.")
    val root = try { JsonSlurper().parse(file) as? Map<*, *> } catch (failure: Exception) { broken(failure.message.orEmpty()) } ?: broken("not an object")
    val format = (root["format"] as? Number)?.toInt() ?: broken("no format")
    if (format > RECORD_FORMAT) {
        throw GradleException(
            "$file was written by a newer Lokal Core plugin (${root["writtenBy"]}, format $format); this one is " +
                "$hostPluginVersion and reads up to format $RECORD_FORMAT. Use that Core plugin version or newer.",
        )
    }
    // Records written before the field existed are iOS ones.
    val platform = root["platform"] as? String ?: RECORD_PLATFORM
    if (platform != RECORD_PLATFORM) {
        throw GradleException(
            "$file describes the app's $platform files, but sits where the iOS host plugin keeps its record. " +
                "Move it back beside the $platform app's files.",
        )
    }
    fun Map<*, *>.string(key: String) = this[key] as? String ?: broken("no '$key'")
    fun Map<*, *>.flag(key: String) = this[key] as? Boolean ?: false
    fun Any?.objects() = (this as? List<*>).orEmpty().map { it as? Map<*, *> ?: broken("not an object") }
    fun Any?.fields() = (this as? Map<*, *>).orEmpty().map { (key, value) -> (key as String) to (value as? Map<*, *> ?: broken("not an object")) }
    fun Map<*, *>.value() = ValueRecord(string("value"), string("from"), string("addedBy"))
    return HostRecord(
        writtenBy = root.string("writtenBy"),
        host = root.string("host"),
        infoPlists = root["infoPlists"].objects().map { plist ->
            val arrays = linkedMapOf<String, ArrayRecord>()
            val strings = linkedMapOf<String, ValueRecord>()
            plist["keys"].objects().forEach { entry ->
                val key = entry.string("key")
                fun unsupported(what: String): Nothing = throw GradleException(
                    "$file records Info.plist key '$key' with $what, which this plugin ($hostPluginVersion) can't take out. " +
                        "It was written by a newer Lokal Core plugin; use that version or newer.",
                )
                when (val type = entry.string("type")) {
                    "array" -> arrays[key] = ArrayRecord(entry.flag("createdKey"), entry["items"].objects().map { item ->
                        ValueRecord(item["value"] as? String ?: unsupported("an array item that isn't a string"), item.string("from"), item.string("addedBy"))
                    })
                    "string" -> strings[key] = entry.value()
                    else -> unsupported("type '$type'")
                }
            }
            InfoPlistRecord(plist.string("path"), arrays, strings)
        },
        xcodeProjects = root["xcodeProjects"].objects().map { xcode ->
            XcodeProjectRecord(
                path = xcode.string("path"),
                packages = xcode["packages"].objects().map { pkg ->
                    PackageRecord(
                        pkg.string("target"), pkg.string("relativePath"), pkg.string("product"), pkg.string("from"), pkg.string("addedBy"),
                        pkg.string("buildFile"), pkg.string("packageReference"), pkg.string("productDependency"),
                        pkg["createdArrays"].objects().map { CreatedArray(it.string("owner"), it.string("key")) },
                    )
                },
            )
        },
        schemes = root["schemes"].objects().map { scheme ->
            SchemeRecord(
                scheme.string("path"), scheme.flag("createdPreActions"),
                scheme["preActions"].objects().map { PreActionRecord(it.string("title"), it.string("script"), it.string("from"), it.string("addedBy")) },
            )
        },
        resources = root["resources"].objects().map { resource ->
            ResourceRecord(
                resource.string("path"), resource.string("from"), resource.string("addedBy"),
                resource["xcode"].objects().map {
                    ResourceXcode(
                        it.string("project"), it.string("target"), it.string("fileReference"), it.flag("createdFileReference"),
                        it.flag("groupEntry"), it["buildFile"] as? String, it.flag("createdBuildFile"),
                    )
                },
            )
        },
    )
}

/** Writes [record] into [directory], or removes the file when there is nothing left to record. True when the file changed. */
internal fun writeHostRecord(directory: File, record: HostRecord): Boolean {
    val file = recordFile(directory)
    if (record.isEmpty) return file.delete()
    val text = renderHostRecord(record)
    if (file.isFile && file.readText() == text) return false
    file.writeText(text)
    return true
}

/** Sorted wherever the order carries no meaning, so the same state always gives the same file. */
internal fun renderHostRecord(record: HostRecord): String {
    fun ValueRecord.fields() = linkedMapOf<String, Any?>("value" to value, "from" to from, "addedBy" to addedBy)
    val root = linkedMapOf<String, Any?>("note" to NOTE, "format" to RECORD_FORMAT, "platform" to RECORD_PLATFORM, "writtenBy" to record.writtenBy, "host" to record.host)
    // One entry per key, with its type, so a value of another type (a boolean, a dictionary, an array of
    // dictionaries) is a new type here rather than a new section.
    root["infoPlists"] = record.infoPlists.sortedBy { it.path }.map { plist ->
        val keys = plist.arrays.map { (key, array) ->
            key to linkedMapOf<String, Any?>(
                "key" to key, "type" to "array", "createdKey" to array.createdKey,
                "items" to array.values.sortedBy { it.value }.map { it.fields() },
            )
        } + plist.strings.map { (key, value) ->
            // The plugin sets a string only when the key is missing, so it always created the key.
            key to (linkedMapOf<String, Any?>("key" to key, "type" to "string", "createdKey" to true) + value.fields())
        }
        linkedMapOf("path" to plist.path, "keys" to keys.sortedBy { it.first }.map { it.second })
    }
    root["xcodeProjects"] = record.xcodeProjects.sortedBy { it.path }.map { xcode ->
        linkedMapOf<String, Any?>(
            "path" to xcode.path,
            "packages" to xcode.packages.sortedWith(compareBy({ it.target }, { it.relativePath })).map { pkg ->
                linkedMapOf(
                    "target" to pkg.target, "relativePath" to pkg.relativePath, "product" to pkg.product, "from" to pkg.from, "addedBy" to pkg.addedBy,
                    "buildFile" to pkg.buildFile, "packageReference" to pkg.packageReference, "productDependency" to pkg.productDependency,
                    "createdArrays" to pkg.createdArrays.map { linkedMapOf("owner" to it.owner, "key" to it.key) },
                )
            },
        )
    }
    root["schemes"] = record.schemes.sortedBy { it.path }.map { scheme ->
        linkedMapOf(
            "path" to scheme.path,
            "createdPreActions" to scheme.createdPreActions,
            "preActions" to scheme.preActions.map { linkedMapOf("title" to it.title, "script" to it.script, "from" to it.from, "addedBy" to it.addedBy) },
        )
    }
    root["resources"] = record.resources.sortedBy { it.path }.map { resource ->
        linkedMapOf<String, Any?>(
            "path" to resource.path, "from" to resource.from, "addedBy" to resource.addedBy,
            "xcode" to resource.xcode.sortedWith(compareBy({ it.project }, { it.target })).map {
                linkedMapOf(
                    "project" to it.project, "target" to it.target, "fileReference" to it.fileReference,
                    "createdFileReference" to it.createdFileReference, "groupEntry" to it.groupEntry,
                    "buildFile" to it.buildFile, "createdBuildFile" to it.createdBuildFile,
                )
            },
        )
    }
    return StringBuilder().also { json(it, root, "") }.append('\n').toString()
}

private fun json(out: StringBuilder, value: Any?, indent: String) {
    val inner = "$indent  "
    when (value) {
        null -> out.append("null")
        is Boolean, is Number -> out.append(value)
        is Map<*, *> -> if (value.isEmpty()) out.append("{}") else {
            out.append("{\n")
            value.entries.forEachIndexed { index, (key, item) ->
                out.append(inner); json(out, key.toString(), inner); out.append(": "); json(out, item, inner)
                out.append(if (index < value.size - 1) ",\n" else "\n")
            }
            out.append(indent).append('}')
        }
        is List<*> -> if (value.isEmpty()) out.append("[]") else {
            out.append("[\n")
            value.forEachIndexed { index, item ->
                out.append(inner); json(out, item, inner)
                out.append(if (index < value.size - 1) ",\n" else "\n")
            }
            out.append(indent).append(']')
        }
        else -> {
            out.append('"')
            value.toString().forEach { character ->
                when {
                    character == '"' -> out.append("\\\"")
                    character == '\\' -> out.append("\\\\")
                    character == '\n' -> out.append("\\n")
                    character == '\t' -> out.append("\\t")
                    character == '\r' -> out.append("\\r")
                    character < ' ' -> out.append("\\u%04x".format(character.code))
                    else -> out.append(character)
                }
            }
            out.append('"')
        }
    }
}
