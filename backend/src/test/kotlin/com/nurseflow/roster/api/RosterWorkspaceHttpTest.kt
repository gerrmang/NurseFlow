package com.nurseflow.roster.api

import com.nurseflow.support.ApiTestBase
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class RosterWorkspaceHttpTest : ApiTestBase() {
    private fun admin(ward: UUID): String { val (id,token)=userToken();grant(ward,id,"WARD_ADMIN");return token }
    private fun shift(ward: UUID, token: String): String {
        val tag=http.get("/api/v1/wards/$ward/shift-types",token).header("ETag")!!
        val response=http.post("/api/v1/wards/$ward/shift-types",mapOf("code" to "D","displayName" to "가상 데이","kind" to "DAY","startTime" to "07:00","endTime" to "15:00","spansMidnight" to false),token,idem()+mapOf("If-Match" to tag))
        assertEquals(201,response.status,response.body)
        return response.json!!.get("shiftTypeId").asString()
    }
    @Test
    fun atomicStaffEditRollsBackAndRejectsStaleEdits() {
        val ward=insertWard();val token=admin(ward);val nurse=insertNurse(ward)
        val state=mapOf("displayName" to "가상 간호사","qualifications" to emptyList<String>(),"teamId" to null,"profile" to null,"seniorEligible" to false,"stageOverride" to null,"workPattern" to "GENERAL")
        val path="/api/v1/wards/$ward/staff/$nurse/detail"
        val invalid=state+mapOf("displayName" to "가상 수정","profile" to mapOf("careerStartedOn" to "2020-01","rank" to "등록되지 않은 직급"))
        assertEquals(400,http.put(path,mapOf("expected" to state,"value" to invalid),token).status)
        assertEquals("가상 간호사",jdbc.queryForObject("SELECT display_name FROM nurses WHERE nurse_id=?",String::class.java,nurse))
        val updated=state+mapOf("displayName" to "가상 수정","stageOverride" to 3,"seniorEligible" to true,"workPattern" to "DAY_EVENING_ONLY")
        assertEquals(200,http.put(path,mapOf("expected" to state,"value" to updated),token).status)
        assertEquals("STAFF_EDIT_STALE",http.put(path,mapOf("expected" to state,"value" to updated),token).code)
        val withProfile=updated+mapOf("profile" to mapOf("careerStartedOn" to "2020-01","rank" to "과장"))
        val confirmed=http.put(path,mapOf("expected" to updated,"value" to withProfile),token)
        assertEquals(200,confirmed.status,confirmed.body)
        assertEquals("CONFIRMED",confirmed.json!!.get("profile").get("status").asString())
        val (_,member)=userToken();assertEquals(404,http.put(path,mapOf("expected" to updated,"value" to state),member).status)
    }
    @Test
    fun defaultsCreateIndependentSnapshotsForAllMonthLengths() {
        val ward=insertWard();val token=admin(ward);val shift=shift(ward,token)
        val rows=listOf(mapOf("teamId" to null,"shiftTypeId" to shift,"requiredCount" to 2))
        val path="/api/v1/wards/$ward/demand-template"
        assertEquals(200,http.put(path,mapOf("revision" to 0,"rows" to rows),token).status)
        assertEquals(409,http.put(path,mapOf("revision" to 0,"rows" to rows),token).status)
        for((month,days) in listOf("2027-02" to 28,"2028-02" to 29,"2027-04" to 30,"2027-01" to 31)) {
            val result=http.post("/api/v1/wards/$ward/rosters",mapOf("month" to month),token,idem())
            assertEquals(201,result.status,result.body)
            assertEquals(days*2,result.json!!.get("slots").size())
            val id=result.json!!.get("rosterId").asString()
            val override=mapOf("date" to "$month-01","teamId" to null,"shiftTypeId" to shift,"requiredCount" to 4)
            val changed=http.put("/api/v1/rosters/$id/demand-plan",mapOf("plan" to mapOf("rows" to rows,"overrides" to listOf(override))),token,mapOf("If-Match" to result.header("ETag")!!))
            assertEquals(200,changed.status,changed.body)
            assertEquals(days*2+2,http.get("/api/v1/rosters/$id",token).json!!.get("slots").size())
            assertEquals(2,http.get(path,token).json!!.get("rows").get(0).get("requiredCount").asInt())
        }
    }
    @Test
    fun adjustmentsPreserveFixedSlotsAndRequireExplicitReleases() {
        val ward=insertWard();val token=admin(ward);val shift=shift(ward,token);val nurse=insertNurse(ward)
        val created=http.post("/api/v1/wards/$ward/rosters",mapOf("month" to "2027-01"),token,idem())
        val id=created.json!!.get("rosterId").asString();val path="/api/v1/rosters/$id"
        fun row(date: String,n:Int)=mapOf("date" to date,"shiftTypeId" to shift,"teamId" to null,"requiredCount" to n,"requiredQualifications" to emptyList<String>())
        fun tag()=mapOf("If-Match" to http.get(path,token).header("ETag")!!)
        assertEquals(200,http.put("$path/requirements",mapOf("items" to listOf(row("2027-01-01",2),row("2027-01-02",1))),token,tag()).status)
        val slots=http.get(path,token).json!!.get("slots").values().toList()
        val fixed=slots.first { it.get("date").asString()=="2027-01-02" }.get("slotId").asString()
        val assigned=slots.first { it.get("date").asString()=="2027-01-01" }.get("slotId").asString()
        jdbc.update("UPDATE roster_slots SET nurse_id=?,locked=TRUE WHERE slot_id=?",nurse,UUID.fromString(fixed))
        jdbc.update("UPDATE roster_slots SET nurse_id=? WHERE slot_id=?",nurse,UUID.fromString(assigned))
        val items=listOf(row("2027-01-01",0),row("2027-01-02",2))
        assertEquals(409,http.put("$path/requirements/adjustments",mapOf("items" to items),token,tag()).status)
        assertEquals(200,http.put("$path/requirements/adjustments",mapOf("items" to items,"releaseSlotIds" to listOf(assigned)),token,tag()).status)
        assertEquals(true,jdbc.queryForObject("SELECT locked FROM roster_slots WHERE slot_id=?",Boolean::class.java,UUID.fromString(fixed)))
        assertEquals(nurse,jdbc.queryForObject("SELECT nurse_id FROM roster_slots WHERE slot_id=?",UUID::class.java,UUID.fromString(fixed)))
        assertEquals(400,http.put("$path/requirements/adjustments",mapOf("items" to emptyList<Any>(),"releaseSlotIds" to listOf(fixed)),token,tag()).status)
    }
}
