package com.v2ray.ang.util.npvs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NpvsV5PassphraseDetectionTest {

    @Test
    fun vpnTelekom_fixture_is_appkey_not_passphrase() {
        val raw = javaClass.classLoader!!.getResourceAsStream("vpn_telekom.npvs")!!.readBytes()
        assertTrue(NpvsV5Decryptor.isNpvsV5(raw))
        assertFalse(NpvsV5Decryptor.isPassphraseProtected(raw))
    }
}