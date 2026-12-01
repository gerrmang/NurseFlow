package com.nurseflow.policy.api

import com.nurseflow.policy.application.service.DefaultShiftTypeBackfill
import com.nurseflow.support.ApiTestBase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.DefaultApplicationArguments
import java.util.UUID

/** Server-created D/E/N: on ward creation, and once for wards created before (fictional data only). */
class DefaultShiftTypesHttpTest : ApiTestBase() {
    @Autowired lateinit var backfill: DefaultShiftTypeBackfill

    private fun shiftTypes(wardId: Any, token: String) =
        http.get("/api/v1/wards/$wardId/shift-types?includeInactive=true", token)

    private fun insertType(wardId: UUID, code: String, kind: String, start: String, end: String, active: Boolean = true) {
        jdbc.update(
            """INSERT INTO shift_types(shift_type_id,ward_id,code,display_name,kind,start_time,end_time,spans_midnight,active)
               VALUES(?,?,?,?,?,?,?,?,?)""",
            UUID.randomUUID(), wardId, code, "가상 $code", kind, start, end, end <= start, active,
        )
    }

    @Test
    fun `a new ward starts with D E N at the default hours, editable like any other type`() {
        jdbc.update(
            """INSERT INTO hospitals(external_id,source,name,search_name,search_rank,category_name,address,active,
                                     dataset_version,last_import_id) VALUES(?,?,?,?,?,?,?,?,?,?)""",
            "FAKE-H1", "HIRA", "가상병원", "가상병원", 0, "병원", "가상시 1", true, "2026-09", UUID.randomUUID(),
        )
        val (_, token) = userToken("가상 관리자")
        val wardId = http.post(
            "/api/v1/wards",
            mapOf("hospital" to mapOf("source" to "HIRA", "externalId" to "FAKE-H1"), "wardName" to "가상 병동"),
            token, idem(),
        ).json!!.get("wardId").asString()

        val listed = shiftTypes(wardId, token)
        assertEquals(200, listed.status, listed.body)
        assertEquals("\"policy-1\"", listed.header("ETag"))
        val items = listed.json!!.get("items").toList()
        assertEquals(
            listOf(
                listOf("D", "데이", "DAY", "07:00", "15:00", false),
                listOf("E", "이브닝", "EVENING", "15:00", "23:00", false),
                listOf("N", "나이트", "NIGHT", "23:00", "07:00", true),
            ),
            items.map {
                listOf(
                    it.get("code").asString(), it.get("displayName").asString(), it.get("kind").asString(),
                    it.get("startTime").asString().take(5), it.get("endTime").asString().take(5),
                    it.get("spansMidnight").asBoolean(),
                )
            },
        )
        items.forEach {
            assertEquals(480, it.get("durationMinutes").asInt())
            assertEquals(0, it.get("breakMinutes").asInt())
            assertEquals(480, it.get("recognizedMinutes").asInt())
            assertEquals(480, it.get("targetCreditMinutes").asInt())
            assertEquals(true, it.get("active").asBoolean())
        }
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM audit_events WHERE action='SHIFT_TYPE_CREATED'", Int::class.java))

        // The admin adjusts the default instead of entering it: a 30-minute break lowers the derived hours.
        val day = items.first { it.get("code").asString() == "D" }
        val updated = http.put(
            "/api/v1/wards/$wardId/shift-types/${day.get("shiftTypeId").asString()}",
            mapOf(
                "code" to "D", "displayName" to "데이", "kind" to "DAY", "startTime" to "07:00", "endTime" to "15:30",
                "spansMidnight" to false, "breakMinutes" to 30,
            ),
            token, mapOf("If-Match" to "\"policy-1\""),
        )
        assertEquals(200, updated.status, updated.body)
        assertEquals(480, updated.json!!.get("recognizedMinutes").asInt())
    }

    @Test
    fun `existing wards get only the kinds they never had and nothing changes on the next start`() {
        val (adminId, token) = userToken("가상 관리자")
        val empty = insertWard("가상 빈 병동").also { grant(it, adminId, "WARD_ADMIN") }
        val partial = insertWard("가상 일부 병동").also { grant(it, adminId, "WARD_ADMIN") }
        // Day exists; Evening was switched off by the admin; code N is taken by a Day type, so Night gets N1.
        insertType(partial, "D", "DAY", "08:00", "16:00")
        insertType(partial, "N", "DAY", "09:00", "17:00")
        insertType(partial, "E", "EVENING", "16:00", "23:30", active = false)

        backfill.run(DefaultApplicationArguments())

        assertEquals(listOf("D", "E", "N"), shiftTypes(empty, token).json!!.get("items").toList().map { it.get("code").asString() })
        val partialItems = shiftTypes(partial, token).json!!.get("items").toList()
        assertEquals(
            listOf("D:DAY:08:00:true", "N:DAY:09:00:true", "E:EVENING:16:00:false", "N1:NIGHT:23:00:true"),
            partialItems.map {
                "${it.get("code").asString()}:${it.get("kind").asString()}:${it.get("startTime").asString().take(5)}:" +
                    it.get("active").asBoolean()
            },
        )
        assertEquals("\"policy-1\"", shiftTypes(partial, token).header("ETag"))

        backfill.run(DefaultApplicationArguments())

        assertEquals(7, jdbc.queryForObject("SELECT COUNT(*) FROM shift_types", Int::class.java))
        assertEquals("\"policy-1\"", shiftTypes(partial, token).header("ETag"))
        assertEquals(
            4,
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE action='SHIFT_TYPE_CREATED' AND actor='system:default-shift-types'",
                Int::class.java,
            ),
        )
    }
}
