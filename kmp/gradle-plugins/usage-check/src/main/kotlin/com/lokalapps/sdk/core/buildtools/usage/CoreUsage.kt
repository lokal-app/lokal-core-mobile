package com.lokalapps.sdk.core.buildtools.usage

import java.io.Closeable
import java.io.File
import java.util.zip.ZipFile

/** Core's classes all sit under this package; an SDK's reference into it is a use of Core. */
internal const val CORE_PACKAGE = "com/lokalapps/sdk/core/"

/** One library on the app's classpath: [name] is how a message names it, [classes] its jar or class folder. */
class Library(val name: String, val classes: File)

/** Something of Core's that [library] uses and the app's Core doesn't have. */
class MissingCoreApi(val library: String, val declaration: String, val usedIn: List<String>)

/**
 * The classes of an app's whole runtime classpath, read on demand. This is what the app will run with, so a class or
 * member that can't be found here can't be found on the device either.
 */
internal class Classpath(files: Collection<File>) : Closeable {
    private val zips = ArrayList<ZipFile>()
    private val sources = HashMap<String, () -> ByteArray>()
    private val parsed = HashMap<String, ClassFile?>()

    init {
        files.forEach { file -> classesOf(file) { name, bytes -> sources.putIfAbsent(name, bytes) } }
    }

    /** Calls [each] with every class in a jar or a class folder: its internal name and a reader of its bytes. */
    fun classesOf(file: File, each: (name: String, bytes: () -> ByteArray) -> Unit) {
        when {
            file.isDirectory -> file.walkTopDown().filter { it.isFile && it.name.endsWith(".class") }.forEach { entry ->
                each(entry.relativeTo(file).invariantSeparatorsPath.removeSuffix(".class")) { entry.readBytes() }
            }
            file.isFile -> {
                val zip = try { ZipFile(file) } catch (notAnArchive: java.io.IOException) { return } // not an archive: no classes
                zips += zip
                zip.entries().asSequence()
                    // A multi-release jar's versioned copies repeat classes; module-info describes no class.
                    .filter { it.name.endsWith(".class") && !it.name.startsWith("META-INF/") && !it.name.endsWith("module-info.class") }
                    .forEach { entry -> each(entry.name.removeSuffix(".class")) { zip.getInputStream(entry).use { it.readBytes() } } }
            }
        }
    }

    /** The class [name], or null when nothing on the classpath, nor the JDK, has it. */
    fun find(name: String): ClassFile? = parsed.getOrPut(name) {
        val bytes = sources[name]?.invoke()
            // java.* isn't on an app's classpath; the build's JDK stands in for what the device provides.
            ?: name.takeIf { it.startsWith("java/") }?.let { ClassLoader.getSystemResourceAsStream("$it.class")?.use { stream -> stream.readBytes() } }
        bytes?.let { ClassFile.parse(it) }
    }

    /**
     * Whether [ref] can be found the way the JVM looks for it: on its class, then up through the superclasses and
     * interfaces. Null when the search reaches a class this classpath doesn't hold, such as one of Android's own, where
     * the member could be: that isn't called missing.
     */
    fun has(ref: MemberRef): Boolean? {
        val key = ClassFile.memberKey(ref.name, ref.descriptor)
        val seen = HashSet<String>()
        var unknown = false
        fun search(name: String): Boolean {
            if (!seen.add(name)) return false
            val type = find(name) ?: run { unknown = true; return false }
            if (key in type.members) return true
            return (listOfNotNull(type.superName) + type.interfaces).any { search(it) }
        }
        return if (search(ref.owner)) true else if (unknown) null else false
    }

    override fun close() = zips.forEach { it.close() }
}

/**
 * What [libraries] use from Lokal Core that [classpath], the app's whole runtime classpath, doesn't have. An SDK
 * compiled against a Core with a function the app's Core lacks still builds into the app, and only fails when that
 * code runs; this finds it from the compiled classes alone, whatever built them.
 */
fun missingCoreApi(classpath: Collection<File>, libraries: Collection<Library>): List<MissingCoreApi> = Classpath(classpath).use { all ->
    libraries.flatMap { library ->
        val missing = sortedMapOf<String, MutableSet<String>>()
        all.classesOf(library.classes) { _, bytes ->
            val user = ClassFile.parse(bytes())
            // Core's own classes use each other at one version.
            if (user.name.startsWith(CORE_PACKAGE)) return@classesOf
            fun record(declaration: String) { missing.getOrPut(declaration) { sortedSetOf() } += sourceClass(user.name) }
            user.classRefs.filter { it.startsWith(CORE_PACKAGE) && all.find(it) == null }.forEach { record(describeClass(it)) }
            user.memberRefs.filter { it.owner.startsWith(CORE_PACKAGE) }.forEach { ref ->
                // A missing class is reported once, as the class, not again for each of its members.
                if (all.find(ref.owner) != null && all.has(ref) == false) record(describeMember(ref))
            }
        }
        missing.map { (declaration, users) -> MissingCoreApi(library.name, declaration, users.toList()) }
    }
}

/** What stops the build, or is logged: every missing declaration, grouped by the library that uses it. */
fun missingCoreApiMessage(coreVersion: String, missing: List<MissingCoreApi>): String = buildString {
    append("Lokal SDKs in this app use Lokal Core API that the app's Core, $coreVersion, doesn't have:")
    missing.groupBy { it.library }.forEach { (library, uses) ->
        append("\n- $library uses")
        uses.forEach { use ->
            // A Kotlin/Native library says what it uses, not where.
            val where = use.usedIn.firstOrNull()?.let { first -> "   (in $first" + (use.usedIn.size - 1).let { more -> if (more > 0) " and $more more" else "" } + ")" }
            append("\n    ${use.declaration}${where.orEmpty()}")
        }
    }
    append("\nThe app would crash when it reaches that code. Use a Lokal Core that has these for the app's Lokal Core " +
        "plugins, or SDK releases built for Core $coreVersion.")
}

/** `com/example/Outer$Inner` as `com.example.Outer.Inner`. */
internal fun describeClass(name: String) = name.replace('/', '.').replace('$', '.')

/** The class a developer would recognise: a lambda's or a `when` mapping's class is reported as the class it's in. */
private fun sourceClass(name: String) = describeClass(name.substringBefore('$'))

/** `Log.addListener(LogListener): Unit`-style text for a JVM field or method, with types by their simple names. */
internal fun describeMember(ref: MemberRef): String {
    val owner = describeClass(ref.owner)
    if (ref.isField) return "$owner.${ref.name}: ${describeTypes(ref.descriptor).single()}"
    val parameters = describeTypes(ref.descriptor.substring(1, ref.descriptor.indexOf(')')))
    val returns = describeTypes(ref.descriptor.substringAfter(')')).single()
    return when (ref.name) {
        "<init>" -> "$owner(${parameters.joinToString()})"
        else -> "$owner.${ref.name}(${parameters.joinToString()})" + if (returns == "void") "" else ": $returns"
    }
}

private fun describeTypes(descriptor: String): List<String> {
    val types = ArrayList<String>()
    var at = 0
    while (at < descriptor.length) {
        var arrays = 0
        while (descriptor[at] == '[') { arrays++; at++ }
        val type = when (val code = descriptor[at]) {
            'L' -> descriptor.indexOf(';', at).let { end ->
                descriptor.substring(at + 1, end).substringAfterLast('/').replace('$', '.').also { at = end }
            }
            'Z' -> "boolean"; 'B' -> "byte"; 'C' -> "char"; 'S' -> "short"; 'I' -> "int"
            'J' -> "long"; 'F' -> "float"; 'D' -> "double"; 'V' -> "void"
            else -> error("Unknown type code $code in $descriptor")
        }
        types += type + "[]".repeat(arrays)
        at++
    }
    return types
}
