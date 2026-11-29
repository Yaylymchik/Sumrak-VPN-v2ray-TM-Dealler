package com.v2ray.ang.util

import org.junit.Assert.assertEquals
import java.util.Base64
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NpvsImportHelperTest {

    @Test
    fun unwrap_extractsLinks_fromOpenJson() {
        val json = """
            {"servers":[{"name":"n1","link":"vless://uuid@1.2.3.4:443?security=tls#test"}]}
        """.trimIndent()
        val links = NpvsImportHelper.unwrapToShareLinks(json)
        assertNotNull(links)
        assertTrue(links!!.contains("vless://"))
    }

    @Test
    fun unwrap_extracts_npvs1Token() {
        val payload = "vless://x@1.1.1.1:443?security=tls#n"
        val b64 = Base64.getEncoder().encodeToString(payload.toByteArray())
        val raw = "npvs1:$b64"
        val links = NpvsImportHelper.unwrapToShareLinks(raw)
        assertEquals(payload, links?.trim())
    }
}