package com.example.pickstranger

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** RFC 6238 TOTP (HMAC-SHA1, 6자리, 30초). */
object Totp {
    /**
     * 코드가 맞으면 사용한 시간 구간을, 틀리면 null을 돌려준다. [secret]은 Base32를 디코딩한 값이다.
     *
     * 호출하는 쪽은 돌려받은 구간을 저장해 다음 [lastUsedStep]으로 넘기고(코드 재사용 방지, 동시 요청에도 원자적으로),
     * 시도 횟수를 제한해야 한다.
     */
    fun verify(secret: ByteArray, code: String, lastUsedStep: Long?, now: Instant = Instant.now()): Long? {
        require(secret.size >= 16) { "secret must be at least 16 bytes" }
        val current = now.epochSecond / 30
        return (current - 1..current + 1).firstOrNull { step ->
            (lastUsedStep == null || step > lastUsedStep) &&
                MessageDigest.isEqual(codeAt(secret, step).toByteArray(), code.toByteArray())
        }
    }

    private fun codeAt(secret: ByteArray, step: Long): String {
        val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(secret, "HmacSHA1")) }
        val hash = mac.doFinal(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(step).array())
        val offset = hash.last().toInt() and 0xf
        val number = ByteBuffer.wrap(hash).getInt(offset) and Int.MAX_VALUE
        return (number % 1_000_000).toString().padStart(6, '0')
    }
}
