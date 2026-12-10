package com.kami.app

import org.junit.Assert.assertEquals
import org.junit.Test

class CoreTest {
    @Test
    fun sm3StandardVector() {
        assertEquals(
            "66c7f0f462eeedd9d1f2d46bdc10e4e24167c4875cf2f7a2297da02b8f4ba8e0",
            SmCrypto.hex(SmCrypto.sm3("abc".toByteArray(Charsets.UTF_8))),
        )
    }

    @Test
    fun totpRfcVector() {
        assertEquals("287082", SmCrypto.totp("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", 59L))
    }

    @Test
    fun fixedGatewayFactsAreShared() {
        assertEquals("https://madmodel.cs.tsinghua.edu.cn/v1", MadModel.BASE)
        assertEquals("DeepSeek-V4-Flash-0731", MadModel.MODEL)
    }
}
