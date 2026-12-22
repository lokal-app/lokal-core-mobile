package com.lokalapps.sdk.core.buildtools

/** Declarative requirements for the host module and its native integration. */
sealed interface HostContribution

data class VendorPackage(val url: String, val exactVersion: String, val packageName: String, val productName: String) : HostContribution

/**
 * Swift source compiled into the app's generated package, as a target of its own.
 *
 * [packages] holds the `packageName` of each [VendorPackage] the Swift imports, such as a bridge over a vendor's
 * Swift-only SDK. The names only point at those packages: the URL, version and product stay in the `VendorPackage`,
 * which this module or another must contribute. A name that no module contributes fails the build.
 *
 * `@JvmOverloads` keeps the three-argument constructor, so a plugin built on an earlier Core that gives all three
 * still loads. One that left out [linkedFrameworks], or calls `copy`, must be built again on this Core: Kotlin
 * compiled those calls to methods whose signatures now include [packages].
 */
data class SourceTarget @JvmOverloads constructor(
    val name: String,
    val sourceDir: String,
    val linkedFrameworks: List<String> = emptyList(),
    val packages: List<String> = emptyList(),
) : HostContribution

/**
 * Keys a module needs in the app's Info.plist. They are merged at build time when the host sets
 * `lokalSdkHost { ios { infoPlist = "..." } }`; otherwise the app adds them by hand.
 *
 * - [arrays]: string arrays, such as `UIBackgroundModes`. Missing values are added; the app's own values stay.
 * - [strings]: single strings. Set only when the app has no value for the key; the app's own value always wins.
 */
data class InfoPlistEntries(
    val arrays: Map<String, List<String>> = emptyMap(),
    val strings: Map<String, String> = emptyMap(),
) : HostContribution {
    /** The URL schemes the app may query, under `LSApplicationQueriesSchemes`. */
    constructor(queriesSchemes: List<String>) : this(arrays = mapOf(QUERIES_SCHEMES_KEY to queriesSchemes))

    companion object {
        const val QUERIES_SCHEMES_KEY = "LSApplicationQueriesSchemes"
    }
}

/**
 * A file to put in the app bundle. With `lokalSdkHost { ios { xcodeProject } }` set, the host plugin adds it to the app
 * target's resources; otherwise the host lists it in its own project spec.
 *
 * The module that lists the file owns it: it writes the file (usually into the app's folder) and may overwrite it on
 * every sync. Once no module lists it any more, the host plugin takes it out of the Xcode project and deletes the file.
 * So never list a file the app's developer wrote.
 */
data class BundledResource(val path: String) : HostContribution

/** A selected module. Its identity must be qualified by the registering contributor's identity. */
data class ModuleContribution(
    val id: String,
    val contributions: List<HostContribution>,
)

/** A commonMain dependency, optionally exposed through the host's Apple frameworks. */
data class CommonMainDependency(
    val coordinates: String,
    val visibility: DependencyVisibility = DependencyVisibility.IMPLEMENTATION,
    val exportToApple: Boolean = false,
) : HostContribution {
    init {
        require(!exportToApple || visibility == DependencyVisibility.API) {
            "Dependencies exported to Apple frameworks must use API visibility"
        }
    }
}

enum class DependencyVisibility(val configurationName: String) {
    API("commonMainApi"),
    IMPLEMENTATION("commonMainImplementation"),
}
