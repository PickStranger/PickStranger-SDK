package io.github.pickstranger

import org.slf4j.LoggerFactory
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

enum class Action { ALLOW, CHALLENGE, BLOCK }

/** [eventId]는 [RevClient.confirm]에 넘길 값이며, 0이면 rev에 기록이 없다. */
data class Analysis(val action: Action, val eventId: Int)

/** [timeout]은 rev의 AI 타임아웃(기본 5초)보다 길어야 한다. */
class RevClient(revUrl: String, apiKey: String, private val timeout: Duration = Duration.ofSeconds(7)) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val json = JsonMapper()
    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(timeout).build()
    private val baseUri = URI.create("${revUrl.trimEnd('/')}/")
    private val request: HttpRequest.Builder

    init {
        require(apiKey.isNotBlank()) { "apiKey must not be blank" }
        request = HttpRequest.newBuilder(baseUri)
            .header("Content-Type", "application/json")
            .header("X-Internal-Key", apiKey)
    }

    /**
     * 로그인에 성공한 요청의 `X-Session-Token` 값으로 위험도를 조회한다. rev 장애는 [Action.ALLOW], 토큰 오류는 [Action.BLOCK]이다.
     *
     * [Action.CHALLENGE]이면 [Totp.verify]를 통과하기 전까지 로그인 세션을 발급하거나 TOTP를 등록하게 하면 안 되며,
     * TOTP 미등록 사용자는 거부해야 한다. 통과하면 [confirm]을 호출한다. 토큰은 1회용이므로 다시 호출하지 않는다.
     */
    fun analyze(sessionToken: String?, userId: String): Analysis {
        require(userId.isNotBlank()) { "userId must not be blank" }
        if (sessionToken.isNullOrBlank()) {
            log.warn("세션 토큰이 없어 로그인 거부")
            return Analysis(Action.BLOCK, 0)
        }

        val response = post("internal/analyze", mapOf("session_token" to sessionToken, "user_id" to userId))
            ?: return allowOnFailure("응답 없음")
        val status = response.statusCode()
        if (status >= 500) return allowOnFailure("HTTP $status")
        if (status != 200) {
            log.error("rev가 요청을 거절해 로그인 거부: HTTP {}", status)
            return Analysis(Action.BLOCK, 0)
        }
        return try {
            val body = json.readTree(response.body())
            Analysis(Action.valueOf(body.path("action").asString("")), body.path("event_id").asInt(0))
        } catch (e: RuntimeException) {
            allowOnFailure("응답 해석 불가", e)
        }
    }

    /**
     * [Action.CHALLENGE]를 받은 사용자가 [Totp.verify]를 통과한 뒤에만 호출한다. 같은 기기의 다음 로그인부터 2차 인증을 줄인다.
     * 그 외에 호출하면 공격자의 기기가 정상으로 학습된다.
     *
     * [eventId]는 서버에만 보관해야 한다. 브라우저를 거치면 다른 사람의 로그인을 확인 처리하도록 조작될 수 있다.
     * false여도 로그인은 완료해야 한다.
     */
    fun confirm(eventId: Int): Boolean {
        if (eventId <= 0) return false
        val response = post("internal/confirm", mapOf("event_id" to eventId)) ?: return false
        // confirm이 없는 구버전 rev는 요청을 백엔드로 전달하므로 다른 2xx는 성공이 아니다.
        if (response.statusCode() == 204) return true
        log.warn("rev 본인 확인 기록 실패: HTTP {}", response.statusCode())
        return false
    }

    /** 응답을 받지 못하면 null을 돌려준다. */
    private fun post(path: String, body: Map<String, Any>): HttpResponse<String>? {
        val post = request.copy().uri(baseUri.resolve(path))
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build()
        // HttpRequest.timeout은 응답 헤더까지만 적용되므로 본문까지 포함해 기다리는 시간을 제한한다.
        val pending = http.sendAsync(post, HttpResponse.BodyHandlers.ofString())
        return try {
            pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (e: ExecutionException) {
            log.error("rev 연결 오류: {}", path, e.cause)
            null
        } catch (e: TimeoutException) {
            log.error("rev 타임아웃: {}", path)
            null
        } finally {
            pending.cancel(true)
        }
    }

    private fun allowOnFailure(reason: String, cause: Throwable? = null): Analysis {
        log.error("rev 분석 실패, 로그인 허용: {}", reason, cause)
        return Analysis(Action.ALLOW, 0)
    }
}
