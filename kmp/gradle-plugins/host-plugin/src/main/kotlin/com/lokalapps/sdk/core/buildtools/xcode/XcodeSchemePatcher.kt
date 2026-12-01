package com.lokalapps.sdk.core.buildtools.xcode

import com.lokalapps.sdk.core.buildtools.resolvePbxproj

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

private const val PRE_ACTION_TITLE = "Lokal SDK build tools prebuild"
private const val SHELL_ACTION_TYPE =
    "Xcode.IDEStandardExecutionActionsCore.ExecutionActionType.ShellScriptAction"

private const val INDENT_UNIT = "   "

private const val SHARED_SCHEMES_PATH = "xcshareddata/xcschemes"

private val BUILD_ACTION = Regex("""<BuildAction\b[^>]*>(.*?)</BuildAction>""", RegexOption.DOT_MATCHES_ALL)

private val LEADING_INDENT = Regex("""^\r?\n[ \t]*""")

private val BUILDABLE_REFERENCE_ATTRIBUTES = listOf(
    "BuildableIdentifier",
    "BlueprintIdentifier",
    "BuildableName",
    "BlueprintName",
    "ReferencedContainer",
)

/**
 * What a sync did to the schemes. [targeted] are the schemes that should carry the pre-action; [added] are the ones
 * that got it just now, with whether their `<PreActions>` block had to be created for it.
 */
class SchemePatch(val targeted: List<File> = emptyList(), val added: Map<File, AddedPreAction> = emptyMap())

/** A pre-action a sync added: what identifies it in the scheme, and whether its `<PreActions>` block was created for it. */
class AddedPreAction(val title: String, val script: String, val createdPreActions: Boolean)

fun patchXcodeSchemesIfConfigured(
    project: Project,
    iosXcodeProject: String?,
    iosXcodeSchemes: List<String>?,
    prebuildScript: File?,
): SchemePatch {
    val configured = iosXcodeSchemes

    // Explicit opt-out. Logged rather than silent: this is the one path where the host has asked
    // for a load-bearing step to be left undone, and a later "my Kotlin edit didn't take" is much
    // easier to explain with this line in the build log.
    if (configured != null && configured.isEmpty()) {
        project.logger.lifecycle(
            "LokalCoreSDK: lokalSdkHost { ios { schemes } } is empty — leaving every " +
                "scheme alone. Register the prebuild pre-action by hand, " +
                "or Xcode will build against whichever Kotlin binary is currently staged.",
        )
        return SchemePatch()
    }

    val schemes = when {
        configured != null -> configured.map { validateConfiguredScheme(project, it) }
        iosXcodeProject != null -> discoverAppSchemes(project, iosXcodeProject)
        // Neither set: the host wires its Xcode files itself (XcodeGen/Tuist own generated
        // ones) — the same do-nothing contract as the plist and pbxproj opt-ins.
        else -> return SchemePatch()
    }

    // Without configured schemes they were discovered, so the project is set.
    if (configured == null && schemes.isEmpty() && iosXcodeProject != null) {
        val schemesDir = File(resolvePbxproj(project, iosXcodeProject).parentFile, SHARED_SCHEMES_PATH)
        project.logger.warn(
            "LokalCoreSDK: found no shared scheme building the app target under $schemesDir, " +
                "so the prebuild pre-action was not registered — Xcode will build against " +
                "whichever Kotlin binary is currently staged. Share your app scheme (Product ▸ " +
                "Scheme ▸ Manage Schemes ▸ tick Shared) and re-sync, or set " +
                "lokalSdkHost { ios { schemes = listOf(\"<path-to>.xcscheme\") } }.",
        )
        return SchemePatch()
    }

    // Validate explicitly listed schemes even when there is no dispatcher to register.
    if (prebuildScript == null) return SchemePatch()

    val added = linkedMapOf<File, AddedPreAction>()
    schemes.forEach { schemeFile ->
        added[schemeFile] = addPreAction(schemeFile, prebuildScript) ?: return@forEach
        project.logger.lifecycle(
            "LokalCoreSDK: registered the prebuild pre-action in $schemeFile",
        )
    }
    return SchemePatch(schemes, added)
}

private val EXECUTION_ACTION = Regex(
    """(?:\r?\n[ \t]*)?<ExecutionAction\b(?:(?!</ExecutionAction>).)*?</ExecutionAction>""",
    RegexOption.DOT_MATCHES_ALL,
)

/** The pre-action in [text] with this [title] and [script], whatever the scheme's attribute spacing. */
private fun findPreAction(text: String, title: String, script: String): MatchResult? {
    fun attribute(name: String, value: String) = Regex("""\b$name\s*=\s*"${Regex.escape(escapeAttribute(value))}"""")
    return EXECUTION_ACTION.findAll(text).firstOrNull { attribute("title", title).containsMatchIn(it.value) && attribute("scriptText", script).containsMatchIn(it.value) }
}

private val EMPTY_PRE_ACTIONS = Regex("""(?:\r?\n[ \t]*)?<PreActions>\s*</PreActions>""")

/** Whether [schemeFile] still carries the pre-action with this [title] and [script]. */
internal fun hasPreAction(schemeFile: File, title: String, script: String): Boolean =
    schemeFile.isFile && findPreAction(schemeFile.readText(), title, script) != null

/**
 * Takes the pre-action with this [title] and [script] out of [schemeFile], and the `<PreActions>` block with it when
 * the plugin created that block ([createdPreActions]) and nothing else is left in it. True when the scheme changed.
 * Found by what was recorded, not by the title this version writes, so a renamed action can still be taken out.
 */
internal fun removePreAction(schemeFile: File, title: String, script: String, createdPreActions: Boolean): Boolean {
    if (!schemeFile.isFile) return false
    val text = schemeFile.readText()
    val action = findPreAction(text, title, script) ?: return false
    var updated = text.removeRange(action.range)
    if (createdPreActions) updated = EMPTY_PRE_ACTIONS.replaceFirst(updated, "")
    schemeFile.writeText(updated)
    return true
}

private fun validateConfiguredScheme(project: Project, path: String): File {
    val schemeFile = project.file(path)
    if (!schemeFile.isFile || schemeFile.extension != "xcscheme") {
        throw GradleException(
            "lokalSdkHost { ios { schemes } } lists \"$path\", which does not resolve to an " +
                ".xcscheme file (looked at $schemeFile). List the shared schemes your app uses " +
                "— <YourApp>.xcodeproj/$SHARED_SCHEMES_PATH/<Scheme>.xcscheme — or drop the " +
                "property to have the SDK discover them from xcodeProject.",
        )
    }
    if (schemeFile.parentFile?.parentFile?.name != "xcshareddata") {
        throw GradleException(
            "lokalSdkHost { ios { schemes } } lists \"$path\", which is not a shared scheme " +
                "(expected it under $SHARED_SCHEMES_PATH/, found $schemeFile). Tick \"Shared\" " +
                "for the scheme in Xcode ▸ Product ▸ Scheme ▸ Manage Schemes so it gets " +
                "committed, then list that copy.",
        )
    }
    return schemeFile
}

private fun discoverAppSchemes(project: Project, iosXcodeProject: String): List<File> {
    val pbxproj = resolvePbxproj(project, iosXcodeProject)
    val schemesDir = File(pbxproj.parentFile, SHARED_SCHEMES_PATH)
    val schemes = schemesDir.listFiles()
        ?.filter { it.isFile && it.extension == "xcscheme" }
        ?.sortedBy { it.name }
        ?: return emptyList()
    val appTargets = applicationTargetIdentifiers(pbxproj)
    return schemes.filter { buildsAppTarget(it, appTargets) }
}

private fun buildsAppTarget(schemeFile: File, appTargets: Set<String>): Boolean {
    val references = buildEntryReferences(parseScheme(schemeFile))
    if (references.isEmpty()) return false
    if (appTargets.isEmpty()) return true
    return references.any {
        it.getAttribute("BlueprintIdentifier") in appTargets ||
            it.getAttribute("BlueprintName") in appTargets
    }
}

/** Null when the action is already there; otherwise what was added. */
private fun addPreAction(schemeFile: File, prebuildScript: File): AddedPreAction? {
    val text = schemeFile.readText()
    if (alreadyRegistered(text, prebuildScript)) return null

    val buildAction = BUILD_ACTION.find(text)
        ?: throw GradleException(
            "$schemeFile has no <BuildAction> to add a pre-action to — not a well-formed scheme.",
        )
    val body = buildAction.groupValues[1]
    val bodyStart = buildAction.range.first + buildAction.value.indexOf('>') + 1

    // Indentation is read off the file rather than assumed: Xcode uses 3 spaces, but that is a
    // formatting detail to follow, not to enforce.
    val childIndent = LEADING_INDENT.find(body)?.value ?: "\n${INDENT_UNIT.repeat(2)}"

    // An absolute path would get committed and break on every other clone, so the script is
    // expressed relative to the $SRCROOT the action will actually see.
    val doc = parseScheme(schemeFile)
    val relativeScript = schemeSrcRoot(schemeFile, doc).toPath().toAbsolutePath().normalize()
        .relativize(prebuildScript.toPath().toAbsolutePath().normalize())
        .toString()

    val preActionsOpen = body.indexOf(PRE_ACTIONS_OPEN)
    val actionIndent = when {
        preActionsOpen < 0 -> childIndent + INDENT_UNIT
        else -> LEADING_INDENT
            .find(body.substring(preActionsOpen + PRE_ACTIONS_OPEN.length))?.value
            ?: (childIndent + INDENT_UNIT)
    }
    val action = preActionText(relativeScript, appBuildEntryReference(doc), actionIndent)

    val newBody = if (preActionsOpen < 0) {
        // Xcode's scheme schema orders PreActions → PostActions → BuildActionEntries, so the new
        // block goes ahead of whatever the build action already holds.
        childIndent + PRE_ACTIONS_OPEN + action + childIndent + PRE_ACTIONS_CLOSE + body
    } else {
        // Append as the last action, keeping the host's own pre-actions in their existing order
        // (and running after them). Insert ahead of the indent that precedes </PreActions> so
        // that closing tag keeps its own line.
        val close = body.lastIndexOf(PRE_ACTIONS_CLOSE)
        var at = close
        while (at > 0 && body[at - 1].isWhitespace()) at--
        // A previously empty <PreActions></PreActions> has no indent before its close tag, so
        // add one or </PreActions> would glue onto the action just inserted.
        val closeIndent = if (body.substring(at, close).contains('\n')) "" else childIndent
        body.substring(0, at) + action + closeIndent + body.substring(at)
    }

    schemeFile.writeText(text.substring(0, bodyStart) + newBody + text.substring(bodyStart + body.length))
    return AddedPreAction(PRE_ACTION_TITLE, "\"\$SRCROOT/$relativeScript\"", createdPreActions = preActionsOpen < 0)
}

private const val PRE_ACTIONS_OPEN = "<PreActions>"
private const val PRE_ACTIONS_CLOSE = "</PreActions>"

private fun preActionText(relativeScript: String, reference: Element?, actionIndent: String): String {
    val contentIndent = actionIndent + INDENT_UNIT
    val environmentIndent = contentIndent + INDENT_UNIT
    val referenceIndent = environmentIndent + INDENT_UNIT
    val attributeIndent = referenceIndent + INDENT_UNIT

    return buildString {
        append(actionIndent).append("<ExecutionAction")
        append(contentIndent).append("ActionType = \"$SHELL_ACTION_TYPE\">")
        append(contentIndent).append("<ActionContent")
        append(environmentIndent).append("title = \"$PRE_ACTION_TITLE\"")
        // No trailing newline in the script text. Xcode writes one as &#10;, but the shell does
        // not need it, and it would only add noise to the attribute.
        append(environmentIndent)
            .append("scriptText = \"${escapeAttribute("\"\$SRCROOT/$relativeScript\"")}\"")
        if (reference == null) {
            append(">")
        } else {
            append(">")
            append(environmentIndent).append("<EnvironmentBuildable>")
            append(referenceIndent).append("<BuildableReference")
            val attributes = referenceAttributeNames(reference)
            attributes.forEach { name ->
                append(attributeIndent)
                    .append("$name = \"${escapeAttribute(reference.getAttribute(name))}\"")
            }
            append(">")
            append(referenceIndent).append("</BuildableReference>")
            append(environmentIndent).append("</EnvironmentBuildable>")
        }
        append(contentIndent).append("</ActionContent>")
        append(actionIndent).append("</ExecutionAction>")
    }
}

private fun referenceAttributeNames(reference: Element): List<String> {
    val present = reference.attributes
    val extras = (0 until present.length)
        .map { present.item(it).nodeName }
        .filterNot { it in BUILDABLE_REFERENCE_ATTRIBUTES }
    return BUILDABLE_REFERENCE_ATTRIBUTES.filter { reference.getAttribute(it).isNotEmpty() } + extras
}

private fun escapeAttribute(value: String): String = value
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")

private fun schemeSrcRoot(schemeFile: File, doc: Document): File {
    // scheme → xcschemes → xcshareddata → <name>.xcodeproj|.xcworkspace → the dir holding it.
    val bundle = schemeFile.parentFile?.parentFile?.parentFile
    val containerRoot = bundle?.parentFile
    if (containerRoot == null || (bundle.extension != "xcodeproj" && bundle.extension != "xcworkspace")) {
        throw GradleException(
            "$schemeFile is not inside an .xcodeproj or .xcworkspace bundle, so the \$SRCROOT " +
                "its pre-action would run with can't be determined. List a scheme under " +
                "<YourApp>.xcodeproj/$SHARED_SCHEMES_PATH/ instead.",
        )
    }
    val container = appBuildEntryReference(doc)?.getAttribute("ReferencedContainer")
        ?.removePrefix("container:")
        ?.takeIf { it.isNotBlank() }
        ?: return containerRoot
    return File(containerRoot, container).parentFile ?: containerRoot
}

private fun alreadyRegistered(text: String, prebuildScript: File): Boolean =
    Regex("""scriptText\s*=\s*"[^"]*${Regex.escape(prebuildScript.name)}""").containsMatchIn(text)

private fun appBuildEntryReference(doc: Document): Element? {
    val references = buildEntryReferences(doc)
    return references.firstOrNull { it.getAttribute("BuildableName").endsWith(".app") }
        ?: references.firstOrNull()
}

private fun buildEntryReferences(doc: Document): List<Element> {
    val entries = doc.getElementsByTagName("BuildActionEntries").item(0) as? Element
        ?: return emptyList()
    val references = entries.getElementsByTagName("BuildableReference")
    return (0 until references.length).mapNotNull { references.item(it) as? Element }
}

private fun parseScheme(schemeFile: File): Document =
    DocumentBuilderFactory.newInstance().apply {
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
    }.newDocumentBuilder().parse(schemeFile)
