package com.nurseflow.app.feature.ward

import com.nurseflow.app.core.network.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class WardOverviewViewModelTest {
    private class Overview : WardOverviewApi {
        var adminReads = 0
        var writes = 0
        var month = "2020-01"
        var loseSave = false
        override suspend fun readiness(ward: String): SetupReadinessDto {
            adminReads++
            error("unexpected admin read")
        }
        override suspend fun rosters(ward: String, month: String): Items<HomeRosterDto> {
            adminReads++
            error("unexpected admin read")
        }
        override suspend fun profile(ward: String) = MyProfileDto("virtual-nurse", "가상 간호사", true, true, AdminCareerProfile("MISSING", hospitalJoinedOn = month))
        override suspend fun saveProfile(ward: String, input: JoinMonthDto): MyProfileDto {
            writes++
            month = input.hospitalJoinedOn
            if (loseSave) throw IOException("response lost")
            return profile(ward)
        }
    }
    private class Published : NurseFlowApi {
        override suspend fun me() = error("unused")
        override suspend fun wards() = Items(listOf(MembershipDto("virtual-ward", "가상 병동", listOf("WARD_MEMBER"), true)))
        override suspend fun publishedWard(wardId: String, month: String) = error("unused")
        override suspend fun publishedMine(wardId: String, month: String): PublishedPersonalCalendarDto = throw ApiException(404, "PUBLISHED_ROSTER_NOT_FOUND", "공개본 없음")
    }
    private fun model(api: Overview, admin: Boolean = false, valid: () -> Boolean = { true }) =
        WardOverviewViewModel(api, Published(), "virtual-ward", admin, valid, {}, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))

    @Test fun nurseHomeLoadsOwnProfileWithoutAdministratorReads() {
        val api = Overview()
        val model = model(api)
        model.reload()
        assertEquals("2020-01", model.state.value.profile?.profile?.hospitalJoinedOn)
        assertNull(model.state.value.personal)
        assertNull(model.state.value.error)
        assertEquals(0, api.adminReads)
    }

    @Test fun changedRoleStopsBeforeReadingAdministratorData() {
        val api = Overview()
        val model = model(api, admin = true)
        model.reload()
        assertNotNull(model.state.value.error)
        assertEquals(0, api.adminReads)
    }

    @Test fun unansweredSaveIsNotReplayedBeforeReading() {
        val api = Overview().apply { loseSave = true }
        val model = model(api)
        model.reload()
        model.saveProfile("2021-02")
        assertTrue(model.state.value.uncertain)
        assertEquals(1, api.writes)
        model.saveProfile("2021-02")
        assertEquals(1, api.writes)
        model.reload()
        assertFalse(model.state.value.uncertain)
        assertEquals("2021-02", model.state.value.profile?.profile?.hospitalJoinedOn)
    }

    @Test fun replacedSessionCannotSubmitOrRead() {
        val api = Overview()
        var valid = true
        val model = model(api, valid = { valid })
        model.reload()
        valid = false
        model.saveProfile("2021-02")
        model.reload()
        assertEquals(0, api.writes)
    }
}
