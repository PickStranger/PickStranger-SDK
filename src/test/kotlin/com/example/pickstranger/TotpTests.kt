package com.example.pickstranger

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TotpTests {
    private val secret = "12345678901234567890".toByteArray()

    private fun verify(code: String, at: Long, last: Long? = null) =
        Totp.verify(secret, code, last, Instant.ofEpochSecond(at))

    @ParameterizedTest
    @CsvSource("59,287082", "1111111109,081804", "1234567890,005924", "20000000000,353130")
    fun `RFC 6238 예제 코드를 통과시킨다`(at: Long, code: String) {
        assertEquals(at / 30, verify(code, at))
    }

    @Test
    fun `앞뒤 한 구간까지만 허용한다`() {
        assertEquals(1, verify("287082", 0))
        assertEquals(1, verify("287082", 89))
        assertNull(verify("287082", 90))
        assertNull(verify("081804", 1111111109 - 60))
    }

    @Test
    fun `이미 사용한 구간과 그 이전 코드는 거부한다`() {
        assertEquals(1, verify("287082", 59, last = 0))
        assertNull(verify("287082", 59, last = 1))
        assertNull(verify("287082", 59, last = 2))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "000000", "28708", "94287082", "abcdef", "٢٨٧٠٨٢"])
    fun `틀린 코드를 거부한다`(code: String) {
        assertNull(verify(code, 59))
    }

    @Test
    fun `너무 짧은 비밀값은 사용할 수 없다`() {
        assertThrows<IllegalArgumentException> { Totp.verify(ByteArray(15), "000000", null) }
    }
}
