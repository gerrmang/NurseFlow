package com.nurseflow.app.core.demo

import kotlinx.serialization.json.*
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.time.Instant
import java.time.temporal.ChronoUnit

class RecordedResponse(val status: Int, val etag: String?, val body: JsonElement?)
class DemoRoleRecording(val userId: String, val displayName: String, val responses: Map<String, RecordedResponse>)

/** Responses recorded from the local demo runtime by scripts/demo/record-android-demo.mjs. Fictional data only, no tokens. */
class DemoRecording(val thisMonth: String, val nextMonth: String, val roles: Map<DemoRole, DemoRoleRecording>) {
    companion object {
        fun parse(text: String): DemoRecording {
            val root = demoJson.parseToJsonElement(text).jsonObject
            val months = root["months"]!!.jsonObject
            val roles = root["roles"]!!.jsonObject.mapNotNull { (key, value) ->
                val role = when (key) { "admin" -> DemoRole.ADMIN; "nurse" -> DemoRole.NURSE; else -> return@mapNotNull null }
                val user = value.jsonObject["session"]!!.jsonObject["user"]!!.jsonObject
                val responses = value.jsonObject["responses"]!!.jsonObject.mapValues { (_, entry) ->
                    val e = entry.jsonObject
                    RecordedResponse(e["status"]!!.jsonPrimitive.int, (e["etag"] as? JsonPrimitive)?.contentOrNull, e["body"]?.takeIf { it !is JsonNull })
                }
                role to DemoRoleRecording(user["userId"]!!.jsonPrimitive.content, user["displayName"]!!.jsonPrimitive.content, responses)
            }.toMap()
            return DemoRecording(months["thisMonth"]!!.jsonPrimitive.content, months["nextMonth"]!!.jsonPrimitive.content, roles)
        }
    }
}

/**
 * The server a demo session talks to (who: anyone shown the app without a server or Kakao keys; why: walk every
 * screen with fictional data). Logins are only the demo buttons' fixed role tokens; reads come from the recording,
 * and the in-memory [DemoWorld] answers the demo's writes. Other writes are refused with DEMO_READ_ONLY, so the
 * screen shows that nothing was saved. Real accounts and the real server never pass through here.
 */
class DemoBackend(private val loadRecording: () -> String) {
    private val recording by lazy { DemoRecording.parse(loadRecording()) }
    private val world by lazy { DemoWorld.create(recording) }
    private val lock = Any()

    /** Answers one API request ([path] is after /api/v1, [query] already decoded). */
    fun handle(method: String, path: String, query: Map<String, String>, authorization: String?, body: String?): DemoReply = synchronized(lock) {
        val input = body?.takeIf { it.isNotBlank() }?.let { runCatching { demoJson.parseToJsonElement(it).jsonObject }.getOrNull() } ?: JsonObject(emptyMap())
        when (path) {
            "/auth/kakao/session" -> return session(roleOf(input["idToken"]?.jsonPrimitive?.contentOrNull))
            "/auth/session/refresh" -> return session(roleOf(input["refreshToken"]?.jsonPrimitive?.contentOrNull))
            "/auth/logout" -> return DemoReply(204, null)
        }
        val role = roleOf(authorization?.removePrefix("Bearer ")) ?: return DemoReply(401, error("SESSION_EXPIRED", "로그인이 필요합니다."))
        world?.handle(role, method, path, query, input)?.let { return it }
        if (method != "GET") return DemoReply(409, error("DEMO_READ_ONLY", "시연 모드에서는 이 변경을 저장하지 않아요."))
        val key = if (query.isEmpty()) path else path + "?" + query.entries.joinToString("&") { "${it.key}=${it.value}" }
        val responses = recording.roles[role]?.responses.orEmpty()
        // Retrofit sends the staff endpoint's false default explicitly; the recording omits that default.
        // Prefer an exact recording and only alias this endpoint's single known default, never other filters.
        val hit = responses[key] ?: responses[path]?.takeIf {
            path.matches(Regex("/wards/[^/]+/staff")) && query == mapOf("includeInactive" to "false")
        } ?: return DemoReply(404, error("DEMO_NOT_RECORDED", "시연 자료에 없는 화면이에요."))
        return DemoReply(hit.status, withRecordedRests(path, hit.body), hit.etag)
    }

    private fun roleOf(token: String?) = when (token) { TOKEN_ADMIN -> DemoRole.ADMIN; TOKEN_NURSE -> DemoRole.NURSE; else -> null }

    private fun session(role: DemoRole?): DemoReply {
        val user = role?.let { recording.roles[it] } ?: return DemoReply(401, error("INVALID_TOKEN", "시연 계정이 아니에요."))
        val token = if (role == DemoRole.ADMIN) TOKEN_ADMIN else TOKEN_NURSE
        val later = Instant.now().plus(1, ChronoUnit.DAYS).toString()
        return DemoReply(200, buildJsonObject {
            put("accessToken", token); put("accessTokenExpiresAt", later); put("refreshToken", token); put("refreshTokenExpiresAt", later)
            putJsonObject("user") { put("userId", user.userId); put("displayName", user.displayName); put("newUser", false) }
        })
    }

    private fun error(code: String, detail: String) = buildJsonObject { put("code", code); put("detail", detail); put("status", 0) }

    companion object {
        /** Fixed, non-secret demo tokens: they only select a role inside this in-app demo backend. */
        const val TOKEN_ADMIN = "demo-admin"
        const val TOKEN_NURSE = "demo-nurse"
        const val BASE_URL = "http://demo.nurseflow.invalid/"
    }
}

/** Answers every request of a demo client from [backend]; nothing goes to the network. */
class DemoInterceptor(private val backend: DemoBackend) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        val path = "/" + url.pathSegments.joinToString("/").removePrefix("api/v1/").removePrefix("api/v1")
        val query = (0 until url.querySize).associate { url.queryParameterName(it) to (url.queryParameterValue(it) ?: "") }
        val body = request.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }
        val reply = backend.handle(request.method, path, query, request.header("Authorization"), body)
        val json = "application/json".toMediaType()
        return Response.Builder()
            .request(request).protocol(Protocol.HTTP_1_1).code(reply.status).message("demo")
            .apply { reply.etag?.let { header("ETag", it) } }
            .header("Content-Type", "application/json")
            .body((reply.body?.toString() ?: "").toResponseBody(json))
            .build()
    }
}

private fun monthDays(month: String): List<String> {
    val ym = java.time.YearMonth.parse(month)
    return (1..ym.lengthOfMonth()).map { ym.atDay(it).toString() }
}

/**
 * The recorded published months come from a server before explicit rest days: like automatic placement does now,
 * each nurse's day without a shift is answered as a stated OF. Recordings that carry `restDays` are left as they are.
 */
internal fun withRecordedRests(path: String, body: JsonElement?): JsonElement? {
    val calendar = body as? JsonObject ?: return body
    if (!path.contains("/published-rosters") || path.endsWith("/history") || path.endsWith("/changes") || "restDays" in calendar) return body
    val month = (calendar["month"] as? JsonPrimitive)?.contentOrNull?.takeIf { Regex("^\\d{4}-\\d{2}$").matches(it) } ?: return body
    (calendar["assignments"] as? JsonArray)?.let { list ->
        val worked = list.mapNotNull { (it as? JsonObject)?.get("date")?.jsonPrimitive?.contentOrNull }.toSet()
        val rests = if (worked.isEmpty()) emptyList() else monthDays(month).filter { it !in worked }.map { d -> buildJsonObject { put("date", d); put("kind", "OF") } }
        return JsonObject(calendar + ("restDays" to JsonArray(rests)))
    }
    val slots = calendar["slots"] as? JsonArray ?: return body
    val nurses = linkedMapOf<String, Pair<String, MutableSet<String>>>()
    for (slot in slots.mapNotNull { it as? JsonObject }) {
        val who = slot["assignment"] as? JsonObject ?: continue
        val id = who["nurseId"]?.jsonPrimitive?.contentOrNull ?: continue
        val entry = nurses.getOrPut(id) { (who["displayName"]?.jsonPrimitive?.contentOrNull ?: "간호사") to mutableSetOf() }
        slot["date"]?.jsonPrimitive?.contentOrNull?.let { entry.second += it }
    }
    val rests = monthDays(month).flatMap { d ->
        nurses.filter { d !in it.value.second }.map { (id, n) -> buildJsonObject { put("nurseId", id); put("displayName", n.first); put("date", d); put("kind", "OF") } }
    }
    return JsonObject(calendar + ("restDays" to JsonArray(rests)))
}
