package com.lokalapps.sdk.core.buildtools.xcode

import com.lokalapps.sdk.core.buildtools.InfoPlistEntries
import com.lokalapps.sdk.core.buildtools.contributions.ContributionSources
import com.lokalapps.sdk.core.buildtools.record.ArrayRecord
import com.lokalapps.sdk.core.buildtools.record.InfoPlistRecord
import com.lokalapps.sdk.core.buildtools.record.ValueRecord
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.File
import java.io.StringReader
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/** The Info.plist the host configured, which must exist. */
internal fun configuredInfoPlist(project: Project, path: String): File {
    val plistFile = project.file(path)
    if (!plistFile.isFile) {
        throw GradleException(
            "lokalSdkHost { ios { infoPlist = \"$path\" } does not resolve to a file " +
                "(looked at $plistFile). Point it at the committed Info.plist your app " +
                "target uses, or remove the property to add the Info.plist entries by hand.",
        )
    }
    return plistFile
}

/** What a sync did to the plist: [record] is what the plugin has in it now, null when nothing. */
internal class InfoPlistSync(val record: InfoPlistRecord?, val added: Int, val removed: List<String>)

/** Merges [entries] into [plistFile] and returns how many values it added. */
internal fun mergeInfoPlist(plistFile: File, entries: InfoPlistEntries): Int =
    syncInfoPlist(plistFile, "", entries, ContributionSources(), null, "").added

/**
 * Brings [plistFile] in line with [entries]. Array values are added when missing; strings are set only when the key
 * is absent. What [previous] says an earlier sync added, and [entries] no longer asks for, is taken out. A value the
 * app had itself, or has changed since, is never changed or removed. The file is rewritten only when something changed.
 */
internal fun syncInfoPlist(
    plistFile: File,
    recordPath: String,
    entries: InfoPlistEntries,
    sources: ContributionSources,
    previous: InfoPlistRecord?,
    version: String,
): InfoPlistSync {
    if (entries.arrays.isEmpty() && entries.strings.isEmpty() && previous == null) return InfoPlistSync(null, 0, emptyList())
    val doc = parsePlist(plistFile)
    val rootDict = rootDict(doc, plistFile)

    // dict children are indented one unit; array items one unit deeper.
    val keyIndent = leadingWhitespace(rootDict) ?: "\n\t"
    val itemIndent = keyIndent + "\t"
    var added = 0
    val removed = mutableListOf<String>()
    var updated = false

    fun keyElement(key: String): Element? = elementChildren(rootDict).firstOrNull { it.tagName == "key" && it.textContent == key }

    /** The value element right after [key]'s <key>, or null when the dict has no such key. */
    fun valueOf(key: String): Element? {
        val children = elementChildren(rootDict)
        val index = children.indexOfFirst { it.tagName == "key" && it.textContent == key }
        return if (index < 0) null else children.getOrNull(index + 1)
    }

    /** Appends a key/value pair at the end of the dict, keeping the dict's indentation. */
    fun appendPair(key: String, value: Element) {
        val dictTail = trailingWhitespace(rootDict)
        insertBeforeOrAppend(rootDict, doc.createTextNode(keyIndent), dictTail)
        insertBeforeOrAppend(rootDict, doc.createElement("key").apply { textContent = key }, dictTail)
        insertBeforeOrAppend(rootDict, doc.createTextNode(keyIndent), dictTail)
        insertBeforeOrAppend(rootDict, value, dictTail)
    }

    /** Removes [element] and the indent before it: the reverse of how values are added. */
    fun remove(element: Element) {
        element.previousSibling?.takeIf { it.nodeType == Node.TEXT_NODE && it.textContent.isBlank() }?.let { it.parentNode.removeChild(it) }
        element.parentNode.removeChild(element)
    }

    fun removePair(key: String) {
        valueOf(key)?.let(::remove)
        keyElement(key)?.let(::remove)
    }

    val arrays = linkedMapOf<String, ArrayRecord>()
    for (key in (entries.arrays.keys + previous?.arrays?.keys.orEmpty())) {
        val wanted = entries.arrays[key].orEmpty()
        val before = previous?.arrays?.get(key)
        var array = valueOf(key)
        if (array != null && array.tagName != "array") {
            if (wanted.isEmpty()) continue // The app has replaced what was recorded; it's the app's now.
            throw GradleException("$plistFile: Info.plist key '$key' is a <${array.tagName}>, not an array, so its values can't be added.")
        }
        var createdKey = before?.createdKey == true && array != null
        var removedHere = 0
        before?.values.orEmpty().filter { it.value !in wanted }.forEach { stale ->
            val item = array?.let { elementChildren(it).firstOrNull { child -> child.tagName == "string" && child.textContent == stale.value } } ?: return@forEach
            remove(item)
            removed += "$key: ${stale.value}"
            removedHere++
        }
        if (array != null && removedHere > 0 && elementChildren(array).isEmpty()) {
            if (createdKey) {
                removePair(key)
                array = null
            } else {
                // The app's own array, now empty again: drop the leftover indent so it is written as it was.
                while (array.firstChild != null) array.removeChild(array.firstChild)
            }
        }
        if (wanted.isEmpty()) continue
        if (array == null) {
            array = doc.createElement("array").also { appendPair(key, it) }
            createdKey = true
        }

        val existing = elementChildren(array).filter { it.tagName == "string" }.map { it.textContent }.toMutableSet()
        val arrayTail = trailingWhitespace(array) // the indent before </array>, if the array had entries
        val recorded = mutableListOf<ValueRecord>()
        var addedHere = 0
        for (value in wanted.distinct()) {
            val from = sources.plistArrays[key]?.get(value) ?: UNKNOWN_SOURCE
            if (!existing.add(value)) {
                // Already there: ours when an earlier sync added it, the app's own otherwise.
                before?.values?.firstOrNull { it.value == value }?.let { recorded += it.copy(from = from) }
                continue
            }
            insertBeforeOrAppend(array, doc.createTextNode(itemIndent), arrayTail)
            insertBeforeOrAppend(array, doc.createElement("string").apply { textContent = value }, arrayTail)
            recorded += ValueRecord(value, from, version)
            addedHere++
        }
        // An array that had no entries has no closing indent, so add one; otherwise </array> glues onto the last <string>.
        if (arrayTail == null && addedHere > 0) array.appendChild(doc.createTextNode(keyIndent))
        added += addedHere
        if (recorded.isNotEmpty()) arrays[key] = ArrayRecord(createdKey, recorded)
    }

    val strings = linkedMapOf<String, ValueRecord>()
    for (key in (entries.strings.keys + previous?.strings?.keys.orEmpty())) {
        val wanted = entries.strings[key]
        val before = previous?.strings?.get(key)
        val from = sources.plistStrings[key] ?: UNKNOWN_SOURCE
        val current = valueOf(key)
        when {
            current == null -> if (wanted != null) {
                appendPair(key, doc.createElement("string").apply { textContent = wanted })
                strings[key] = ValueRecord(wanted, from, version)
                added++
            }
            // The app's own value, or one it has changed since: it wins and is no longer recorded.
            before == null || current.tagName != "string" || current.textContent != before.value -> Unit
            wanted == null -> {
                removePair(key)
                removed += key
            }
            else -> {
                if (wanted != before.value) {
                    current.textContent = wanted
                    updated = true
                }
                strings[key] = ValueRecord(wanted, from, before.addedBy)
            }
        }
    }

    if (added > 0 || removed.isNotEmpty() || updated) writePlist(doc, plistFile)
    val record = InfoPlistRecord(recordPath, arrays, strings).takeUnless { it.isEmpty }
    return InfoPlistSync(record, added, removed)
}

private const val UNKNOWN_SOURCE = "unknown"

/**
 * The keys of [plistFile]'s top-level dict that the app owns: it set them itself, or changed what an earlier sync added
 * ([previous] records that). Each with its text, or null when the value isn't a `<string>`.
 */
internal fun appOwnedInfoPlistKeys(plistFile: File, previous: InfoPlistRecord?): Map<String, String?> {
    val rootDict = rootDict(parsePlist(plistFile), plistFile)
    val children = elementChildren(rootDict)
    return children.withIndex().filter { (_, child) -> child.tagName == "key" }.associate { (index, key) ->
        val value = children.getOrNull(index + 1)
        key.textContent to value?.takeIf { it.tagName == "string" }?.textContent
    }.filter { (key, text) -> text == null || previous?.strings?.get(key)?.value != text }
}

/** Every key of [plistFile]'s top-level dict. */
internal fun infoPlistKeys(plistFile: File): Set<String> =
    elementChildren(rootDict(parsePlist(plistFile), plistFile)).filter { it.tagName == "key" }.map { it.textContent }.toSet()

private fun parsePlist(plistFile: File): Document {
    val factory = DocumentBuilderFactory.newInstance().apply {
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
    }
    val builder = factory.newDocumentBuilder().apply {
        // The plist DOCTYPE points at apple.com; resolve it to nothing so parsing stays offline.
        setEntityResolver { _, _ -> InputSource(StringReader("")) }
    }
    return builder.parse(plistFile)
}

private fun rootDict(doc: Document, plistFile: File): Element =
    elementChildren(doc.documentElement).firstOrNull { it.tagName == "dict" }
        ?: error("$plistFile has no <dict> under <plist> — not a well-formed Info.plist.")

private fun writePlist(doc: Document, file: File) {
    val transformer = TransformerFactory.newInstance().newTransformer().apply {
        setOutputProperty(OutputKeys.DOCTYPE_PUBLIC, "-//Apple//DTD PLIST 1.0//EN")
        setOutputProperty(OutputKeys.DOCTYPE_SYSTEM, "http://www.apple.com/DTDs/PropertyList-1.0.dtd")
        setOutputProperty(OutputKeys.ENCODING, "UTF-8")
        // We manage whitespace by hand (above), so leave re-indenting off for a minimal diff.
        setOutputProperty(OutputKeys.INDENT, "no")
    }
    val writer = StringWriter()
    transformer.transform(DOMSource(doc), StreamResult(writer))
    // The transformer packs the prolog onto one line; restore the conventional plist layout
    // (declaration / DOCTYPE / <plist> each on their own line) so the top of the file matches
    // how Xcode writes it.
    var out = writer.toString()
        // Match Apple's declaration exactly — the transformer adds a `standalone` attribute
        // the original plist doesn't carry.
        .replace(" standalone=\"no\"?>", "?>")
        .replace("?><!DOCTYPE", "?>\n<!DOCTYPE")
        .replaceFirst(Regex("""("[^"]*PropertyList-1\.0\.dtd">)<plist"""), "$1\n<plist")
    if (!out.endsWith("\n")) out += "\n"
    file.writeText(out)
}


// Whitespace bookkeeping for the DOM edits above. A plist is attribute-free, so writing the tree
// back preserves its formatting; XcodeSchemePatcher deliberately does NOT share this approach —
// a scheme is attribute-heavy, and a DOM round-trip reflows every attribute in the file.

private fun elementChildren(node: Node): List<Element> {
    val out = ArrayList<Element>()
    val kids = node.childNodes
    for (i in 0 until kids.length) (kids.item(i) as? Element)?.let(out::add)
    return out
}

private fun leadingWhitespace(parent: Node): String? {
    val kids = parent.childNodes
    for (i in 0 until kids.length) {
        val n = kids.item(i)
        if (n is Element) {
            val prev = n.previousSibling
            return prev?.takeIf { it.nodeType == Node.TEXT_NODE && it.textContent.isBlank() }
                ?.textContent
        }
    }
    return null
}

private fun trailingWhitespace(parent: Node): Node? =
    parent.lastChild?.takeIf { it.nodeType == Node.TEXT_NODE && it.textContent.isBlank() }

private fun insertBeforeOrAppend(parent: Node, child: Node, ref: Node?) {
    if (ref != null) parent.insertBefore(child, ref) else parent.appendChild(child)
}
