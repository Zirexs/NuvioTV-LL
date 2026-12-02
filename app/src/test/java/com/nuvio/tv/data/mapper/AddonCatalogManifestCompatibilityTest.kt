package com.nuvio.tv.data.mapper

import com.nuvio.tv.data.remote.dto.AddonManifestDto
import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Test

class AddonCatalogManifestCompatibilityTest {
    @Test
    fun acceptsMissingNullAndBlankCatalogNames() {
        val json = """{"id":"test","name":"Test","version":"1.0.0","catalogs":[{"type":"movie","id":"named","name":"Movies"},{"type":"movie","id":"missing"},{"type":"movie","id":"null-name","name":null},{"type":"movie","id":"blank-name","name":" " }]}"""
        val addon = Moshi.Builder().build().adapter(AddonManifestDto::class.java)
            .fromJson(json)!!.toDomain("https://example.org")
        assertEquals(listOf("Movies", "missing", "null-name", "blank-name"), addon.catalogs.map { it.name })
    }
}
