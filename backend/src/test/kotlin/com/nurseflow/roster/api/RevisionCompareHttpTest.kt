package com.nurseflow.roster.api

import com.nurseflow.support.ApiTestBase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.UUID

/** A17 over HTTP: the revision draft, its changes, the publication history and both published comparisons. */
class RevisionCompareHttpTest : ApiTestBase() {
    private lateinit var admin: String
    private lateinit var nurse: String
    private lateinit var wardId: UUID
    private lateinit var nurseId: UUID

    @BeforeEach
    fun setup() {
        val (adminId, adminToken) = userToken("가상 관리자")
        val (nurseUserId, nurseToken) = userToken("가상 간호사")
        admin = adminToken
        nurse = nurseToken
        wardId = insertWard("비교 병동")
        grant(wardId, adminId, "WARD_ADMIN")
        grant(wardId, nurseUserId, "WARD_MEMBER")
        nurseId = insertNurse(wardId, "가상 간호사", nurseUserId.toString())
        jdbc.update("""INSERT INTO shift_types(shift_type_id,ward_id,code,display_name,kind,start_time,end_time,spans_midnight)
            VALUES(?,?,'DAY','데이','DAY','07:00:00','15:00:00',FALSE)""", UUID.randomUUID(), wardId)
    }

    @Test
    fun `a revision draft starts from the published roster and the nurse sees only the published change`() {
        val month = "2026-12"
        assertEquals(404, http.get("/api/v1/wards/$wardId/published-rosters/changes?month=$month", nurse).status)
        val created = http.post("/api/v1/wards/$wardId/rosters", mapOf("month" to month), admin, idem())
        val first = created.json!!.get("rosterId").asString()
        val shiftTypeId = jdbc.queryForObject("SELECT shift_type_id FROM shift_types WHERE ward_id=?", String::class.java, wardId)
        val requirements = http.put("/api/v1/rosters/$first/requirements",
            mapOf("items" to listOf(mapOf("date" to "2026-12-01", "shiftTypeId" to shiftTypeId, "requiredCount" to 1, "requiredQualifications" to emptyList<String>()))),
            admin, mapOf("If-Match" to created.header("ETag")!!))
        assertTrue(requirements.status in 200..299, requirements.body)
        val roster = http.get("/api/v1/rosters/$first", admin)
        val slotId = roster.json!!.get("slots").toList().single().get("slotId").asString()
        val assigned = http.put("/api/v1/rosters/$first/slots/$slotId/assignment", mapOf("nurseId" to nurseId.toString()), admin,
            idem() + ("If-Match" to roster.header("ETag")!!))
        assertEquals(200, assigned.status, assigned.body)
        confirm(first)

        val draft = http.post("/api/v1/wards/$wardId/rosters", mapOf("month" to month), admin, idem())
        assertEquals(201, draft.status, draft.body)
        val draftId = draft.json!!.get("rosterId").asString()
        val copied = draft.json!!.get("slots").toList().single()
        assertEquals(nurseId.toString(), copied.get("assignment").get("nurseId").asString())
        val unchanged = http.get("/api/v1/rosters/$draftId/changes", admin)
        assertEquals(200, unchanged.status, unchanged.body)
        assertTrue(unchanged.json!!.get("changes").isEmpty)
        assertEquals(403, http.get("/api/v1/rosters/$draftId/changes", nurse).status)

        val cleared = http.delete("/api/v1/rosters/$draftId/slots/${copied.get("slotId").asString()}/assignment", admin,
            mapOf("If-Match" to draft.header("ETag")!!))
        assertTrue(cleared.status in 200..299, cleared.body)
        val changes = http.get("/api/v1/rosters/$draftId/changes", admin).json!!
        assertEquals(listOf("2026-12-01"), changes.get("changedDates").toList().map { it.asString() })
        assertTrue(changes.get("changes").toList().single().get("after").isEmpty)
        confirm(draftId)

        val history = http.get("/api/v1/wards/$wardId/published-rosters/history?month=$month", nurse)
        assertEquals(200, history.status, history.body)
        assertEquals("private, no-store", history.header("Cache-Control"))
        assertEquals(listOf(true, false), history.json!!.get("items").toList().map { it.get("current").asBoolean() })

        val ward = http.get("/api/v1/wards/$wardId/published-rosters/changes?month=$month", nurse)
        assertEquals(200, ward.status, ward.body)
        assertEquals("private, no-store", ward.header("Cache-Control"))
        val change = ward.json!!.get("changes").toList().single()
        assertEquals("DAY", change.get("shiftCode").asString())
        assertEquals("가상 간호사", change.get("before").toList().single().get("displayName").asString())
        assertTrue(change.get("after").isEmpty)

        val mine = http.get("/api/v1/wards/$wardId/published-rosters/mine/changes?month=$month", nurse)
        assertEquals(200, mine.status, mine.body)
        val day = mine.json!!.get("changes").toList().single()
        assertEquals("2026-12-01", day.get("date").asString())
        assertEquals("DAY", day.get("before").toList().single().get("shiftType").asString())
        // Published content only: no draft, absence or acknowledgement data.
        listOf(history, ward, mine).forEach {
            assertFalse(it.body.contains("absence", ignoreCase = true) || it.body.contains("acknowledg"), it.body)
        }
    }

    private fun confirm(rosterId: String) {
        val etag = http.get("/api/v1/rosters/$rosterId", admin).header("ETag")!!
        val check = http.get("/api/v1/rosters/$rosterId/confirmation-check", admin).json!!
        val acknowledgements = mapOf(
            "generalUnfilledSlotIds" to check.get("generalUnfilled").get("items").toList().map { it.get("slotId").asString() },
            "seniorUnfilledSlotIds" to check.get("seniorUnfilled").get("items").toList().map { it.get("slotId").asString() },
            "hourShortfalls" to check.get("hourShortfalls").get("items").toList().map {
                mapOf("nurseId" to it.get("nurseId").asString(), "shortfallMinutes" to it.get("shortfallMinutes").asInt())
            },
        )
        val confirmed = http.post("/api/v1/rosters/$rosterId/confirm", mapOf("acknowledgements" to acknowledgements), admin,
            idem() + ("If-Match" to etag))
        assertEquals(200, confirmed.status, confirmed.body)
    }
}
