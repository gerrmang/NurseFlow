package com.nurseflow.roster.api

import com.nurseflow.roster.persistence.repository.RosterJdbcRepository
import com.nurseflow.support.ApiTestBase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

class RosterEligibilityHttpTest : ApiTestBase() {
    @Autowired lateinit var roster: RosterJdbcRepository

    @Test
    fun `every active record the admin registered is rostered with or without an account`() {
        val ward = insertWard()
        val (admin, adminToken) = userToken("가상 관리자")
        val (member, memberToken) = userToken("가상 간호사")
        val outsider = userToken("가상 외부인")
        grant(ward, admin, "WARD_ADMIN")
        grant(ward, member, "WARD_MEMBER")
        val linked = insertNurse(ward, "가입 간호사", member.toString())
        val registered = insertNurse(ward, "미가입 등록 간호사")
        val inactive = insertNurse(ward, "비활성 간호사", active = false)
        val legacyAdmin = insertNurse(ward, "관리자 기록", admin.toString())
        val path = "/api/v1/wards/$ward/roster-eligibility"

        val response = http.get(path, adminToken)
        assertEquals(200, response.status, response.body)
        // Kept for app builds that still read it; the ward demo mode no longer exists.
        assertFalse(response.json!!.get("demoMode").asBoolean())
        assertEquals("\"policy-0\"", response.header("ETag"))
        val byId = response.json.get("items").toList().associateBy { it.get("nurseId").asString() }
        assertEquals("ELIGIBLE", byId.getValue(linked.toString()).get("reason").asString())
        assertEquals("ELIGIBLE", byId.getValue(registered.toString()).get("reason").asString())
        assertTrue(byId.getValue(registered.toString()).get("eligible").asBoolean())
        assertEquals("STAFF_INACTIVE", byId.getValue(inactive.toString()).get("reason").asString())
        assertEquals("ADMIN_EXCLUDED", byId.getValue(legacyAdmin.toString()).get("reason").asString())
        assertEquals(setOf(linked, registered), roster.activeNurses(ward).map { it.id }.toSet())
        assertEquals(2, roster.activeNurseCount(ward))
        assertTrue(roster.findNurse(registered, ward)!!.active)
        assertFalse(roster.findNurse(inactive, ward)!!.active)

        // The old switch is gone: nothing can change who is rostered except the staff and membership records.
        val put = http.put(path, mapOf("demoMode" to false), adminToken, mapOf("If-Match" to "\"policy-0\""))
        assertTrue(put.status >= 400, "PUT ${put.status}: ${put.body}")
        assertEquals("\"policy-0\"", http.get(path, adminToken).header("ETag"))
        assertEquals(403, http.get(path, memberToken).status)
        assertEquals(404, http.get(path, outsider.second).status)
        assertEquals(401, http.get(path).status)
    }

    @Test
    fun `deactivated linked member stays excluded even when its nurse record is active`() {
        val ward = insertWard()
        val (admin, token) = userToken("가상 관리자")
        val (member, _) = userToken("가상 간호사")
        grant(ward, admin, "WARD_ADMIN")
        grant(ward, member, "WARD_MEMBER")
        val nurse = insertNurse(ward, subject = member.toString())
        jdbc.update("UPDATE ward_memberships SET active=FALSE WHERE ward_id=? AND subject=?", ward, member.toString())

        assertEquals(0, roster.activeNurseCount(ward))
        assertFalse(roster.findNurse(nurse, ward)!!.active)
        val items = http.get("/api/v1/wards/$ward/roster-eligibility", token).json!!.get("items").toList()
        assertEquals("MEMBERSHIP_INACTIVE_OR_MISSING", items.single().get("reason").asString())
    }
}
