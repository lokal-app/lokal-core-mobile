package com.lokalapps.sdk.core.buildtools.spm

import com.lokalapps.sdk.core.buildtools.SourceTarget
import com.lokalapps.sdk.core.buildtools.VendorPackage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PackageSwiftWriterTest {

    @Test
    fun `vendor packages are deduplicated by package identity`() {
        val packageDeclaration = VendorPackage(
            url = "https://example.com/vendor.git",
            exactVersion = "1.0.0",
            packageName = "vendor",
            productName = "VendorProduct",
        )

        assertEquals(
            listOf(packageDeclaration),
            listOf(packageDeclaration, packageDeclaration.copy()).deduplicatedVendorPackages(),
        )
    }

    @Test
    fun `conflicting vendor package declarations fail`() {
        val packageDeclaration = VendorPackage(
            url = "https://example.com/vendor.git",
            exactVersion = "1.0.0",
            packageName = "vendor",
            productName = "VendorProduct",
        )

        assertFailsWith<IllegalArgumentException> {
            listOf(packageDeclaration, packageDeclaration.copy(exactVersion = "2.0.0"))
                .deduplicatedVendorPackages()
        }
    }

    @Test
    fun `source targets are deduplicated by target name and conflicts fail`() {
        val sourceTarget = SourceTarget(
            name = "NativeBridge",
            sourceDir = "/generated/bridge",
            linkedFrameworks = listOf("StoreKit"),
        )

        assertEquals(
            listOf(sourceTarget),
            listOf(sourceTarget, sourceTarget.copy()).deduplicatedSourceTargets(),
        )
        assertFailsWith<IllegalArgumentException> {
            listOf(sourceTarget, sourceTarget.copy(sourceDir = "/other/bridge"))
                .deduplicatedSourceTargets()
        }
    }
}
