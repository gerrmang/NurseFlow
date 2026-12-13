package com.nurseflow.app.core.demo

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DemoBackendTest {
    private val backend = DemoBackend { File("src/main/assets/demo/demo-data.json").readText() }
    private val recording = DemoRecording.parse(File("src/main/assets/demo/demo-data.json").readText())
    private val admin = "Bearer ${DemoBackend.TOKEN_ADMIN}"
    private val nurse = "Bearer ${DemoBackend.TOKEN_NURSE}"

    private fun call(method: String, pathAndQuery: String, auth: String?, body: String? = null): DemoReply {
        val path = pathAndQuery.substringBefore('?')
        val query = pathAndQuery.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate { it.substringBefore('=') to it.substringAfter('=') }
        return backend.handle(method, path, query, auth, body)
    }
    private fun JsonElement?.obj() = this!!.jsonObject
    private fun wardId() = call("GET", "/wards", admin).body.obj()["items"]!!.jsonArray[0].jsonObject["wardId"]!!.jsonPrimitive.content

    @Test fun `only the staff false default aliases an omitted query`() {
        val path = "/wards/${wardId()}/staff"
        val active = call("GET", path, admin)
        val explicit = call("GET", "$path?includeInactive=false", admin)
        assertEquals(200, explicit.status)
        assertEquals(active.body, explicit.body)
        assertEquals(200, call("GET", "$path?includeInactive=true", admin).status)
        assertEquals(404, call("GET", "$path?includeInactive=false&unrecorded=1", admin).status)
        assertEquals(404, call("GET", "$path?includeInactive=invalid", admin).status)
        assertEquals(404, call("GET", "/wards?includeInactive=false", admin).status)
    }

    @Test fun `demo buttons sign in the fixed roles and other tokens are refused`() {
        val session = call("POST", "/auth/kakao/session", null, """{"idToken":"demo-admin","nonce":"demo"}""")
        assertEquals(200, session.status)
        assertEquals("가상 병동 관리자", session.body.obj()["user"]!!.jsonObject["displayName"]!!.jsonPrimitive.content)
        assertEquals(401, call("POST", "/auth/kakao/session", null, """{"idToken":"real-kakao-token","nonce":"x"}""").status)
        assertEquals(401, call("GET", "/wards", "Bearer something-else").status)
        assertEquals(200, call("POST", "/auth/session/refresh", null, """{"refreshToken":"demo-nurse"}""").status)
    }

    @Test fun `admin auto-assigns, confirms and the nurse then sees the next month`() {
        val ward = wardId()
        val next = recording.nextMonth
        assertEquals(404, call("GET", "/wards/$ward/published-rosters/mine?month=$next", nurse).status)
        val draft = call("GET", "/wards/$ward/rosters?month=$next", admin).body.obj()["items"]!!.jsonArray.single().jsonObject
        assertEquals("DRAFT", draft["status"]!!.jsonPrimitive.content)
        val rosterId = draft["rosterId"]!!.jsonPrimitive.content
        val started = call("POST", "/rosters/$rosterId/generation-jobs", admin, """{"preserveLockedAssignments":true}""")
        assertEquals(202, started.status)
        val jobId = started.body.obj()["jobId"]!!.jsonPrimitive.content
        var job = call("GET", "/generation-jobs/$jobId", admin).body.obj()
        if (job["status"]!!.jsonPrimitive.content == "RUNNING") job = call("GET", "/generation-jobs/$jobId", admin).body.obj()
        assertTrue(job["status"]!!.jsonPrimitive.content in setOf("COMPLETED", "PARTIAL"))
        val roster = call("GET", "/rosters/$rosterId", admin).body.obj()
        val staffing = roster["staffing"]!!.jsonObject
        assertTrue("자동배치가 대부분 칸을 채워야 함", staffing["assigned"]!!.jsonPrimitive.int > staffing["required"]!!.jsonPrimitive.int * 8 / 10)
        assertEquals(0, staffing["hardRuleViolations"]!!.jsonPrimitive.int)
        val check = call("GET", "/rosters/$rosterId/confirmation-check", admin).body.obj()
        assertTrue(check["confirmable"]!!.jsonPrimitive.boolean)
        assertEquals(200, call("POST", "/rosters/$rosterId/confirm", admin, """{"acknowledgements":{}}""").status)
        val mine = call("GET", "/wards/$ward/published-rosters/mine?month=$next", nurse)
        assertEquals(200, mine.status)
        assertTrue(mine.body.obj()["assignments"]!!.jsonArray.isNotEmpty())
        // Every day without a shift is a stated OF (or SOF), never a shift day; OFF is not a slot, so staffing ignores it.
        val worked = mine.body.obj()["assignments"]!!.jsonArray.map { it.jsonObject["date"]!!.jsonPrimitive.content }.toSet()
        val rests = mine.body.obj()["restDays"]!!.jsonArray.map { it.jsonObject["date"]!!.jsonPrimitive.content }.toSet()
        assertTrue(rests.none { it in worked })
        assertEquals(java.time.YearMonth.parse(next).lengthOfMonth(), (worked + rests).size)
        val whole = call("GET", "/wards/$ward/published-rosters?month=$next", admin).body.obj()
        assertTrue(whole["restDays"]!!.jsonArray.isNotEmpty())
        assertEquals(whole["slots"]!!.jsonArray.size, whole["staffing"]!!.jsonObject["required"]!!.jsonPrimitive.int)
        // Rows come grouped by team, in team order.
        val teams = whole["members"]!!.jsonArray.map { (it.jsonObject["teamName"] as? JsonPrimitive)?.contentOrNull }
        assertEquals(teams.distinct(), teams.filterIndexed { i, t -> i == 0 || t != teams[i - 1] })

        // Approved leave is published by date; a nurse's ward view never carries a colleague's leave.
        val absent = call("GET", "/rosters/$rosterId/absences", admin).body.obj()["items"]!!.jsonArray.map { it.jsonObject["nurseId"]!!.jsonPrimitive.content }.toSet()
        val leaveOf = { auth: String -> call("GET", "/wards/$ward/published-rosters?month=$next", auth).body.obj()["leaveDays"]!!.jsonArray.map { it.jsonObject["nurseId"]!!.jsonPrimitive.content }.toSet() }
        assertEquals(absent, leaveOf(admin))
        val me = call("GET", "/wards/$ward/my-profile", nurse).body.obj()["nurseId"]!!.jsonPrimitive.content
        assertTrue(leaveOf(nurse).all { it == me })
        assertEquals(leaveOf(nurse).isNotEmpty(), mine.body.obj()["leaveDays"]!!.jsonArray.isNotEmpty())
        // 공개 후 수정: a revision draft keeps the published version for nurses until it is published again.
        assertEquals(201, call("POST", "/wards/$ward/rosters", admin, """{"month":"$next"}""").status)
        val slot = call("GET", "/rosters/$rosterId", admin).body.obj()["slots"]!!.jsonArray.first { it.jsonObject["assignment"] !is JsonNull }.jsonObject
        assertEquals(204, call("DELETE", "/rosters/$rosterId/slots/${slot["slotId"]!!.jsonPrimitive.content}/assignment", admin).status)
        assertEquals(mine.body.toString(), call("GET", "/wards/$ward/published-rosters/mine?month=$next", nurse).body.toString())
        assertEquals(204, call("DELETE", "/rosters/$rosterId", admin).status)
    }

    @Test fun `the daily demand table rebuilds the draft and saves next month defaults`() {
        val ward = wardId()
        val next = recording.nextMonth
        val rosterId = call("GET", "/wards/$ward/rosters?month=$next", admin).body.obj()["items"]!!.jsonArray.single().jsonObject["rosterId"]!!.jsonPrimitive.content
        val before = call("GET", "/rosters/$rosterId", admin).body.obj()["staffing"]!!.jsonObject["required"]!!.jsonPrimitive.int
        // The recorded draft has no saved plan: its slots come back as usual counts plus date exceptions.
        val plan = call("GET", "/rosters/$rosterId/demand-plan", admin).body.obj()
        val rows = plan["rows"]!!.jsonArray
        assertTrue(rows.isNotEmpty())
        val row = rows[0].jsonObject
        val day = "$next-02"
        val extra = buildJsonObject { put("date", day); put("teamId", row["teamId"]!!); put("shiftTypeId", row["shiftTypeId"]!!); put("requiredCount", 9) }
        val overrides = JsonArray(plan["overrides"]!!.jsonArray.filterNot { it.jsonObject["date"]!!.jsonPrimitive.content == day && it.jsonObject["teamId"] == row["teamId"] && it.jsonObject["shiftTypeId"] == row["shiftTypeId"] } + extra)
        val body = buildJsonObject { put("plan", buildJsonObject { put("rows", rows); put("overrides", overrides) }); put("releaseSlotIds", JsonArray(emptyList())) }
        val saved = call("PUT", "/rosters/$rosterId/demand-plan", admin, body.toString())
        assertEquals(200, saved.status)
        val usual = plan["overrides"]!!.jsonArray.firstOrNull { it.jsonObject["date"]!!.jsonPrimitive.content == day && it.jsonObject["teamId"] == row["teamId"] && it.jsonObject["shiftTypeId"] == row["shiftTypeId"] }
            ?.jsonObject?.get("requiredCount")?.jsonPrimitive?.int ?: row["requiredCount"]!!.jsonPrimitive.int
        assertEquals(before + 9 - usual, saved.body.obj()["staffing"]!!.jsonObject["required"]!!.jsonPrimitive.int)
        assertEquals(overrides, call("GET", "/rosters/$rosterId/demand-plan", admin).body.obj()["overrides"])
        val template = call("GET", "/wards/$ward/demand-template", admin).body.obj()
        val stored = call("PUT", "/wards/$ward/demand-template", admin, buildJsonObject { put("revision", template["revision"]!!); put("rows", rows) }.toString()).body.obj()
        assertEquals(template["revision"]!!.jsonPrimitive.int + 1, stored["revision"]!!.jsonPrimitive.int)
        assertEquals(rows, call("GET", "/wards/$ward/demand-template", admin).body.obj()["rows"])
    }

    @Test fun `a manual placement that breaks a hard rule is refused with the rule`() {
        val ward = wardId()
        val rosterId = call("GET", "/wards/$ward/rosters?month=${recording.nextMonth}", admin).body.obj()["items"]!!.jsonArray[0].jsonObject["rosterId"]!!.jsonPrimitive.content
        val slots = call("GET", "/rosters/$rosterId", admin).body.obj()["slots"]!!.jsonArray.map { it.jsonObject }
        val first = slots.first { !it["seniorRequired"]!!.jsonPrimitive.boolean }
        val sameDay = slots.first { it["date"] == first["date"] && it["slotId"] != first["slotId"] && it["teamId"] == first["teamId"] && !it["seniorRequired"]!!.jsonPrimitive.boolean }
        val staff = call("GET", "/wards/$ward/staff?includeInactive=true", admin).body.obj()["items"]!!.jsonArray.map { it.jsonObject }
        val nurseId = staff.first { it["team"]!!.jsonObject["teamId"] == first["teamId"] }["nurseId"]!!.jsonPrimitive.content
        // Find a day this nurse may work: rest days of the rotation are recorded.
        val ok = call("PUT", "/rosters/$rosterId/slots/${first["slotId"]!!.jsonPrimitive.content}/assignment", admin, """{"nurseId":"$nurseId","locked":false}""")
        if (ok.status == 200) {
            val second = call("PUT", "/rosters/$rosterId/slots/${sameDay["slotId"]!!.jsonPrimitive.content}/assignment", admin, """{"nurseId":"$nurseId","locked":false}""")
            assertEquals(422, second.status)
            assertTrue(second.body.toString().contains("SAME_DAY_SHIFT"))
        } else {
            assertEquals(422, ok.status)
        }
    }

    @Test fun `nurse files a preferred day off that the admin then confirms`() {
        val ward = wardId()
        val next = recording.nextMonth
        val filed = call("POST", "/wards/$ward/off-requests", nurse, """{"date":"$next-20"}""")
        assertEquals(200, filed.status)
        val id = filed.body.obj()["requestId"]!!.jsonPrimitive.content
        assertEquals(403, call("POST", "/wards/$ward/off-requests/$id/confirm", nurse).status)
        assertEquals("CONFIRMED", call("POST", "/wards/$ward/off-requests/$id/confirm", admin).body.obj()["status"]!!.jsonPrimitive.content)
        val mine = call("GET", "/wards/$ward/off-requests?month=$next", nurse).body.obj()["items"]!!.jsonArray
        assertTrue(mine.any { it.jsonObject["requestId"]!!.jsonPrimitive.content == id })
    }

    @Test fun `admin sets Night dedicated terms and team support allowances the demo then lists`() {
        val ward = wardId()
        val next = recording.nextMonth
        val staff = call("GET", "/wards/$ward/staff", admin).body.obj()["items"]!!.jsonArray.map { it.jsonObject }
        val nurseId = staff.first()["nurseId"]!!.jsonPrimitive.content
        val term = call("POST", "/wards/$ward/night-dedicated-terms", admin, """{"nurseId":"$nurseId","startMonth":"$next","endMonth":"$next"}""")
        assertEquals(200, term.status)
        val termId = term.body.obj()["termId"]!!.jsonPrimitive.content
        // Repeating the same period returns the same term; an overlapping one is refused.
        assertEquals(termId, call("POST", "/wards/$ward/night-dedicated-terms", admin, """{"nurseId":"$nurseId","startMonth":"$next","endMonth":"$next"}""").body.obj()["termId"]!!.jsonPrimitive.content)
        assertEquals("NIGHT_DEDICATED_TERM_OVERLAP", call("POST", "/wards/$ward/night-dedicated-terms", admin, """{"nurseId":"$nurseId","startMonth":"$next"}""").body.obj()["code"]!!.jsonPrimitive.content)
        assertEquals(403, call("GET", "/wards/$ward/night-dedicated-terms?includeCancelled=false", nurse).status)
        val before = java.time.YearMonth.parse(next).minusMonths(1).toString()
        assertEquals("CANCELLED", call("POST", "/wards/$ward/night-dedicated-terms/$termId/end", admin, """{"lastMonth":"$before"}""").body.obj()["status"]!!.jsonPrimitive.content)
        assertTrue(call("GET", "/wards/$ward/night-dedicated-terms?includeCancelled=false", admin).body.obj()["items"]!!.jsonArray.none { it.jsonObject["termId"]!!.jsonPrimitive.content == termId })
        assertTrue(call("GET", "/wards/$ward/night-dedicated-terms?includeCancelled=true", admin).body.obj()["items"]!!.jsonArray.any { it.jsonObject["termId"]!!.jsonPrimitive.content == termId })

        val teams = call("GET", "/wards/$ward/teams", admin).body.obj()["items"]!!.jsonArray.map { it.jsonObject["teamId"]!!.jsonPrimitive.content }
        val homeTeam = staff.first()["team"]?.let { it as? JsonObject }?.get("teamId")?.jsonPrimitive?.content
        assertEquals("INVALID_SUPPORT_ALLOWANCE", call("POST", "/wards/$ward/support-allowances", admin,
            """{"nurseId":"$nurseId","teamId":"${homeTeam ?: "x"}","startDate":"$next-10","endDate":"$next-01","shiftTypeIds":[]}""").body.obj()["code"]!!.jsonPrimitive.content)
        val other = teams.firstOrNull { it != homeTeam } ?: return
        val rosterId = call("GET", "/wards/$ward/rosters?month=$next", admin).body.obj()["items"]!!.jsonArray[0].jsonObject["rosterId"]!!.jsonPrimitive.content
        val target = call("GET", "/rosters/$rosterId", admin).body.obj()["slots"]!!.jsonArray.map { it.jsonObject }
            .first { it["teamId"]?.jsonPrimitive?.content == other && it["date"]!!.jsonPrimitive.content <= "$next-10" }
        fun crossTeamBlocked(): Boolean = call("POST", "/rosters/$rosterId/assignments/validate", admin,
            """{"slotId":"${target["slotId"]!!.jsonPrimitive.content}","nurseId":"$nurseId"}""").body.obj()["hardViolations"]!!.jsonArray.any {
                it.jsonObject["code"]!!.jsonPrimitive.content == "CROSS_TEAM_NOT_ALLOWED"
            }
        assertTrue(crossTeamBlocked())
        val allowed = call("POST", "/wards/$ward/support-allowances", admin, """{"nurseId":"$nurseId","teamId":"$other","startDate":"$next-01","endDate":"$next-10","shiftTypeIds":[]}""")
        assertEquals(200, allowed.status)
        val id = allowed.body.obj()["allowanceId"]!!.jsonPrimitive.content
        assertEquals(1, call("GET", "/wards/$ward/support-allowances", admin).body.obj()["items"]!!.jsonArray.size)
        assertFalse(crossTeamBlocked())
        val revoked = call("POST", "/wards/$ward/support-allowances/$id/revoke", admin).body!!
        val response = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromJsonElement(
            com.nurseflow.app.core.network.SupportAllowanceRevocation.serializer(), revoked)
        assertEquals("REVOKED", response.allowance.status)
        assertEquals(id, response.allowance.allowanceId)
        assertEquals(0, response.flaggedDraftCount)
        assertEquals(0, call("GET", "/wards/$ward/support-allowances", admin).body.obj()["items"]!!.jsonArray.size)
        assertTrue(crossTeamBlocked())
    }

    @Test fun `writes the demo cannot keep are refused and unknown reads are not invented`() {
        val ward = wardId()
        assertEquals("DEMO_READ_ONLY", call("POST", "/wards/$ward/teams", admin, """{"name":"x","sortOrder":9}""").body.obj()["code"]!!.jsonPrimitive.content)
        assertEquals(404, call("GET", "/wards/$ward/unknown", admin).status)
        assertEquals(403, call("GET", "/wards/$ward/staff?includeInactive=true", nurse).status)
    }

    @Test fun `a recorded published month without rest days answers OF on each nurse day without a shift`() {
        val ward = withRecordedRests("/wards/w/published-rosters", buildJsonObject {
            put("month", "2027-02")
            putJsonArray("slots") {
                addJsonObject { put("date", "2027-02-01"); putJsonObject("assignment") { put("nurseId", "a"); put("displayName", "가상 가") } }
                addJsonObject { put("date", "2027-02-02"); put("assignment", JsonNull) }
            }
        }).obj()["restDays"]!!.jsonArray.map { it.jsonObject }
        // The unfilled slot is not a nurse's day: only nurse a gets OF, on the 27 days without a shift.
        assertEquals(27, ward.size)
        assertTrue(ward.all { it["nurseId"]!!.jsonPrimitive.content == "a" && it["date"]!!.jsonPrimitive.content != "2027-02-01" })
        val stated = buildJsonObject { put("month", "2027-02"); putJsonArray("assignments") {}; putJsonArray("restDays") {} }
        assertSame(stated, withRecordedRests("/wards/w/published-rosters/mine", stated))
    }
}
