package com.lokalapps.sdk.core.buildtools.usage

/** Core's packages in a Kotlin library signature: `com.lokalapps.sdk.core.app/Permissions.state|…`. */
private const val CORE_PACKAGE_NAME = "com.lokalapps.sdk.core"

/**
 * What Kotlin's `klib` tool says about one Kotlin/Native library, in Kotlin's own signatures: what it declares, what
 * it uses from other libraries, and each of its public classes' supertypes.
 */
class KlibSignatures(
    val declared: Set<String>,
    val imported: Set<String>,
    /** A class's qualified name, such as `com.example/Outer.Inner`, to its supertypes' qualified names. */
    val supertypes: Map<String, List<String>>,
) {
    companion object {
        /** From `klib dump-ir-signatures`: a "Declared signatures" list, then an "Imported signatures" list. */
        fun ofIrSignatures(dump: String): KlibSignatures {
            val declared = HashSet<String>()
            val imported = HashSet<String>()
            var into: MutableSet<String>? = null
            dump.lineSequence().map { it.trim() }.forEach { line ->
                when {
                    line.startsWith("// Declared signatures") -> into = declared
                    line.startsWith("// Imported signatures") -> into = imported
                    line.isNotEmpty() && !line.startsWith("//") -> into?.add(line)
                }
            }
            return KlibSignatures(declared, imported, emptyMap())
        }

        /**
         * From `klib dump-abi`: one line per public declaration, ending in `// <signature>`. A class's line names its
         * supertypes: `final enum class a/State : kotlin/Enum<a/State> { // a/State|null[0]`.
         */
        fun ofAbi(dump: String): KlibSignatures {
            val declared = HashSet<String>()
            val supertypes = HashMap<String, List<String>>()
            dump.lineSequence().forEach { line ->
                val marker = line.lastIndexOf(" // ")
                if (marker < 0 || line.trimStart().startsWith("//")) return@forEach
                val signature = line.substring(marker + 4).trim()
                declared += signature
                val declaration = line.substring(0, marker)
                if (!declaration.endsWith(" {") || !signature.endsWith(CLASS_SUFFIX)) return@forEach
                // Type parameters have ": " for their bounds; " : " only comes before the supertypes.
                val supers = declaration.removeSuffix(" {").substringAfter(" : ", "")
                supertypes[signature.removeSuffix(CLASS_SUFFIX)] = splitTypes(supers).map { it.substringBefore('<').removeSuffix("?") }
            }
            return KlibSignatures(declared, emptySet(), supertypes)
        }

        private fun splitTypes(types: String): List<String> {
            val result = ArrayList<String>()
            var depth = 0
            var start = 0
            types.forEachIndexed { at, char ->
                when (char) {
                    '<' -> depth++
                    '>' -> depth--
                    ',' -> if (depth == 0) { result += types.substring(start, at).trim(); start = at + 1 }
                }
            }
            return (result + types.substring(start).trim()).filter { it.isNotEmpty() }
        }
    }
}

internal const val CLASS_SUFFIX = "|null[0]"

/**
 * What [libraries] use of Lokal Core that isn't among [available], everything the libraries the app links declare.
 * It's the check [missingCoreApi] makes on Android, for iOS: Kotlin/Native finds this itself only when it links a
 * release binary, and a debug binary gets code that throws where the call was.
 */
fun missingCoreSignatures(available: Collection<KlibSignatures>, libraries: Map<String, KlibSignatures>): List<MissingCoreApi> {
    val declared = available.flatMapTo(HashSet()) { it.declared }
    val supertypes = HashMap<String, List<String>>().apply { available.forEach { putAll(it.supertypes) } }
    val names = declared.mapTo(HashSet()) { it.substringBefore('|') }

    /** The class a member's qualified name sits in: the longest leading part that is a class. */
    fun ownerOf(qualified: String): String? {
        var owner = qualified
        while (owner.substringAfter('/').contains('.')) {
            owner = owner.substringBeforeLast('.')
            if (owner + CLASS_SUFFIX in declared) return owner
        }
        return null
    }

    fun isMissing(signature: String): Boolean {
        if (signature in declared) return false
        val qualified = signature.substringBefore('|')
        val owner = ownerOf(qualified) ?: return true
        val member = qualified.removePrefix(owner)
        if (member in ANY_MEMBERS) return false
        // Inherited: a library names the member on the class it called it on, and only the class that declares it
        // lists it. A supertype outside these libraries, such as kotlin.Enum, could declare it, so that isn't missing.
        val seen = HashSet<String>()
        var unknown = false
        fun inherited(type: String): Boolean {
            if (!seen.add(type)) return false
            return supertypes[type].orEmpty().any { parent ->
                if (parent + CLASS_SUFFIX !in declared) { unknown = true; false } else parent + member in names || inherited(parent)
            }
        }
        return !inherited(owner) && !unknown
    }

    return libraries.flatMap { (library, signatures) ->
        val missing = signatures.imported.filter { it.substringBefore('/').let { name -> name == CORE_PACKAGE_NAME || name.startsWith("$CORE_PACKAGE_NAME.") } }
            .filter { isMissing(it) }
        // A missing class is reported once, as the class, not again for each of its members.
        val classes = missing.filter { it.endsWith(CLASS_SUFFIX) }.map { it.removeSuffix(CLASS_SUFFIX) }
        missing.filterNot { signature -> classes.any { signature.startsWith("$it.") } }
            .map { describeSignature(it) }.distinct().sorted()
            .map { MissingCoreApi(library, it, emptyList()) }
    }
}

/** `a.b/Log.info|info(kotlin.String){}[0]` as `a.b.Log.info(String)`; a property's getter as the property. */
internal fun describeSignature(signature: String): String {
    val qualified = signature.substringBefore('|').replace('/', '.').replace(Regex("""\.<[gs]et-[^>]+>$"""), "")
    val detail = signature.substringAfter('|', "")
    if (!detail.contains('(') || signature.substringBefore('|').endsWith(">")) return qualified
    val parameters = detail.substringAfter('(').substringBefore(')').split(';').filter { it.isNotEmpty() }
        .joinToString { it.substringBefore('<').substringAfterLast('.') }
    return "$qualified($parameters)"
}

private val ANY_MEMBERS = setOf(".equals", ".hashCode", ".toString")
