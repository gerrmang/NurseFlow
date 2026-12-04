package com.nurseflow.app.feature.home

import com.nurseflow.app.core.demo.DemoBackend
import com.nurseflow.app.core.demo.DemoInterceptor
import com.nurseflow.app.core.demo.DemoRecording
import com.nurseflow.app.core.network.ApiFactory
import com.nurseflow.app.core.session.MemoryTokenStore
import com.nurseflow.app.core.session.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The ward home cards over the real clients and the demo ward (B6 가상 시연 병동). */
class WardHomeViewModelTest {
    private val data = File("src/main/assets/demo/demo-data.json").readText()
    private val months = DemoRecording.parse(data)
    private val responder = DemoInterceptor(DemoBackend { data })
    private val base = DemoBackend.BASE_URL
    private val zone = ZoneId.of("Asia/Seoul")
    private val today = YearMonth.parse(months.thisMonth).atDay(4)

    private fun home(token: String): WardHomeState.Ready = runBlocking {
        val session = SessionManager(ApiFactory.authApi(base, responder), MemoryTokenStore()).also { it.loginWithKakao(token, "demo") }
        val api = ApiFactory.nurseFlowApi(base, session, responder)
        val ward = api.wards().items.single()
        val source = ApiWardHomeSource(ward.wardId, api, ApiFactory.draftRosterApi(base, session, responder),
            ApiFactory.offRequestApi(base, session, responder), ApiFactory.invitationApi(base, session, responder),
            ApiFactory.staffAdminApi(base, session, responder))
        val model = WardHomeViewModel(source, ward.isAdmin, ward.canViewWardCalendar, zone,
            clock = { today.atTime(9, 0).atZone(zone).toInstant() }, scope = CoroutineScope(SupervisorJob() + Dispatchers.Default))
        withTimeout(10_000) { model.state.first { it is WardHomeState.Ready } as WardHomeState.Ready }
    }

    @Test fun `admin sees this month published, next month in draft, and today's counts`() {
        val ready = home(DemoBackend.TOKEN_ADMIN)
        val admin = requireNotNull(ready.admin)
        val stages = admin.months.map { (it as Part.Ok).value.stage }
        assertEquals(listOf(MonthStage.PUBLISHED, MonthStage.DRAFT), stages)
        assertEquals(24, admin.staffCount)
        assertTrue(admin.pendingInvitations is Part.Ok)
        val today = (admin.today as Part.Ok).value
        assertEquals(listOf("D", "E", "N"), today.map { it.first })
        assertTrue(today.all { it.second > 0 })
    }

    @Test fun `nurse sees the next shift and this week without admin cards`() {
        val ready = home(DemoBackend.TOKEN_NURSE)
        assertNull(ready.admin)
        val nurse = (ready.nurse as Part.Ok).value
        assertTrue(nurse.published)
        val next = requireNotNull(nurse.next)
        assertFalse(next.date.isBefore(today))
        assertEquals(7, nurse.week.size)
        assertEquals(today.with(java.time.DayOfWeek.MONDAY), nurse.week.first().first)
        assertTrue(nurse.week.any { it.second != null })
    }
}
