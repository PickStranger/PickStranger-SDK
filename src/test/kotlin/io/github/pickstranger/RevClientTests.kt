package io.github.pickstranger

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.json.JsonMapper
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.assertEquals

class RevClientTests {
    private val threads = Executors.newCachedThreadPool()
    private val release = CountDownLatch(1)
    private val calls = mutableListOf<String>()
    private val bodies = mutableListOf<String>()
    private var status = 200
    private var response = """{"risk_score":0.1,"is_anomaly":false,"action":"ALLOW"}"""
    private var stall = false

    private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0).apply {
        executor = threads
        createContext("/") { ex ->
            val h = ex.requestHeaders
            calls += listOf(ex.requestMethod, ex.requestURI, h.getFirst("X-Internal-Key"), h.getFirst("Content-Type")).joinToString(" ")
            bodies += ex.requestBody.readAllBytes().decodeToString()
            val bytes = if (status == 204) ByteArray(0) else response.toByteArray()
            ex.sendResponseHeaders(status, if (status == 204) -1 else bytes.size.toLong())
            // 응답 헤더만 보내고 본문에서 멈추는 rev를 흉내 낸다.
            ex.responseBody.flush()
            if (stall) release.await()
            ex.responseBody.write(bytes)
            ex.close()
        }
        start()
    }
    private val url = "http://127.0.0.1:${server.address.port}"
    private val client = RevClient(url, "key")

    @AfterEach
    fun stop() {
        release.countDown()
        server.stop(0)
        threads.shutdownNow()
    }

    @Test
    fun `rev 규격대로 요청한다`() {
        RevClient("$url/", "key").analyze("tok_1", "a\"b")

        assertEquals(listOf("POST /internal/analyze key application/json"), calls)
        assertEquals(mapOf("session_token" to "tok_1", "user_id" to "a\"b"), JsonMapper().readValue(bodies.single(), Map::class.java))
    }

    @ParameterizedTest
    @EnumSource(Action::class)
    fun `rev의 판정을 그대로 돌려준다`(action: Action) {
        response = """{"action":"$action"}"""
        assertEquals(action, client.analyze("tok_1", "user").action)
        assertEquals(1, calls.size)
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", " "])
    fun `토큰이 없으면 rev를 호출하지 않고 거부한다`(token: String?) {
        assertEquals(Action.BLOCK, client.analyze(token, "user").action)
        assertEquals(emptyList(), calls)
    }

    @ParameterizedTest
    @CsvSource("500,ALLOW", "503,ALLOW", "400,BLOCK", "401,BLOCK", "413,BLOCK", "302,BLOCK")
    fun `5xx는 허용하고 그 외 오류는 거부한다`(code: Int, expected: Action) {
        status = code
        response = "error"
        assertEquals(expected, client.analyze("tok_1", "user").action)
        assertEquals(1, calls.size)
    }

    @ParameterizedTest
    @ValueSource(strings = ["not json", "{}", """{"action":"OTHER"}"""])
    fun `판정을 해석할 수 없으면 분석 실패로 보고 허용한다`(body: String) {
        response = body
        assertEquals(Action.ALLOW, client.analyze("tok_1", "user").action)
        assertEquals(1, calls.size)
    }

    @Test
    fun `응답 본문이 멈춰도 타임아웃 후 허용한다`() {
        stall = true
        assertEquals(Action.ALLOW, RevClient(url, "key", Duration.ofMillis(300)).analyze("tok_1", "user").action)
        assertEquals(1, calls.size)
    }

    @Test
    fun `rev에 연결할 수 없으면 허용한다`() {
        server.stop(0)
        assertEquals(Action.ALLOW, client.analyze("tok_1", "user").action)
    }

    @Test
    fun `빈 userId와 빈 키는 호출 코드의 오류로 처리한다`() {
        assertThrows<IllegalArgumentException> { client.analyze("tok_1", " ") }
        assertThrows<IllegalArgumentException> { RevClient(url, "") }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = [
        """{"action":"CHALLENGE","event_id":4} | 4""",
        """{"action":"CHALLENGE"}              | 0""",
        """{"action":"CHALLENGE","event_id":null} | 0""",
        """{"action":"CHALLENGE","event_id":{}} | 0""",
        """{"action":"CHALLENGE","event_id":99999999999} | 0""",
    ])
    fun `event_id를 돌려주고 없거나 이상하면 0으로 처리한다`(body: String, eventId: Int) {
        response = body
        assertEquals(Analysis(Action.CHALLENGE, eventId), client.analyze("tok_1", "user"))
    }

    @Test
    fun `confirm은 rev 규격대로 요청하고 204면 성공이다`() {
        status = 204
        assertEquals(true, RevClient("$url/", "key").confirm(4))
        assertEquals(listOf("POST /internal/confirm key application/json"), calls)
        assertEquals(mapOf("event_id" to 4), JsonMapper().readValue(bodies.single(), Map::class.java))
    }

    @ParameterizedTest
    @ValueSource(ints = [200, 302, 400, 401, 404, 502])
    fun `204가 아니면 confirm 실패다`(code: Int) {
        status = code
        assertEquals(false, client.confirm(4))
        assertEquals(1, calls.size)
    }

    @ParameterizedTest
    @ValueSource(ints = [0, -1])
    fun `기록이 없는 로그인은 confirm을 호출하지 않는다`(eventId: Int) {
        assertEquals(false, client.confirm(eventId))
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `confirm은 rev가 응답하지 않아도 예외를 던지지 않는다`() {
        stall = true
        assertEquals(false, RevClient(url, "key", Duration.ofMillis(300)).confirm(4))
        server.stop(0)
        assertEquals(false, client.confirm(4))
    }
}
