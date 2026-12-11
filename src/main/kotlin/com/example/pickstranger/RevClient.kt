package com.example.pickstranger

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

/** [timeout]은 rev의 AI 타임아웃(기본 5초)보다 길어야 한다. */
class RevClient(revUrl: String, apiKey: String, private val timeout: Duration = Duration.ofSeconds(7)) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val json = JsonMapper()
    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(timeout).build()
    private val request: HttpRequest

    init {
        require(apiKey.isNotBlank()) { "apiKey must not be blank" }
        request = HttpRequest.newBuilder(URI.create("${revUrl.trimEnd('/')}/internal/analyze"))
            .header("Content-Type", "application/json")
            .header("X-Internal-Key", apiKey)
            .build()
    }

    /**
     * 로그인에 성공한 요청의 `X-Session-Token` 값으로 위험도를 조회한다. rev 장애는 [Action.ALLOW], 토큰 오류는 [Action.BLOCK]이다.
     *
     * [Action.CHALLENGE]이면 [Totp.verify]를 통과하기 전까지 로그인 세션을 발급하거나 TOTP를 등록하게 하면 안 되며,
     * TOTP 미등록 사용자는 거부해야 한다. 토큰은 1회용이므로 다시 호출하지 않는다.
     */
    fun analyze(sessionToken: String?, userId: String): Action {
        require(userId.isNotBlank()) { "userId must not be blank" }
        if (sessionToken.isNullOrBlank()) {
            log.warn("세션 토큰이 없어 로그인 거부")
            return Action.BLOCK
        }

        val body = json.writeValueAsString(mapOf("session_token" to sessionToken, "user_id" to userId))
        val post = HttpRequest.newBuilder(request) { _, _ -> true }.POST(HttpRequest.BodyPublishers.ofString(body)).build()
        // HttpRequest.timeout은 응답 헤더까지만 적용되므로 본문까지 포함해 기다리는 시간을 제한한다.
        val pending = http.sendAsync(post, HttpResponse.BodyHandlers.ofString())
        val response = try {
            pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (e: ExecutionException) {
            return allowOnFailure("연결 오류", e.cause)
        } catch (e: TimeoutException) {
            return allowOnFailure("타임아웃", e)
        } finally {
            pending.cancel(true)
        }

        val status = response.statusCode()
        if (status >= 500) return allowOnFailure("HTTP $status", null)
        if (status != 200) {
            log.error("rev가 요청을 거절해 로그인 거부: HTTP {}", status)
            return Action.BLOCK
        }
        return try {
            Action.valueOf(json.readTree(response.body()).path("action").asString(""))
        } catch (e: RuntimeException) {
            allowOnFailure("응답 해석 불가", e)
        }
    }

    private fun allowOnFailure(reason: String, cause: Throwable?): Action {
        log.error("rev 분석 실패, 로그인 허용: {}", reason, cause)
        return Action.ALLOW
    }
}
