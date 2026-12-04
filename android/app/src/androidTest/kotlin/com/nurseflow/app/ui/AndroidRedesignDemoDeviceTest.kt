package com.nurseflow.app.ui

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nurseflow.app.MainActivity
import com.nurseflow.app.NurseFlowApplication
import com.nurseflow.app.core.network.ScheduleRequirements
import kotlinx.coroutines.runBlocking
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** PR #111–114 through the real Activity, navigation and on-device fictional demo. No saved user session. */
@RunWith(AndroidJUnit4::class)
class AndroidRedesignDemoDeviceTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun waitText(text: String) = rule.waitUntil(15_000) {
        rule.onAllNodesWithText(text, substring = false).fetchSemanticsNodes().isNotEmpty()
    }
    private fun click(text: String) {
        waitText(text)
        val node = rule.onAllNodesWithText(text, substring = false).onFirst()
        runCatching { node.performScrollTo() }
        node.performClick()
        rule.waitForIdle()
    }
    private fun tab(name: String) {
        rule.onNodeWithTag("tab-$name").performClick()
        rule.waitForIdle()
    }
    private fun back() { rule.onNodeWithContentDescription("뒤로", substring = false).performClick(); rule.waitForIdle() }
    private fun capture(name: String) {
        rule.waitForIdle()
        Thread.sleep(350)
        val image = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "android-redesign").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        image.recycle()
        println("REDESIGN checkpoint=$name")
    }
    private fun launch() = ActivityScenario.launch<MainActivity>(Intent(instrumentation.targetContext, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))

    @Test fun adminNavigationHeadersAndDraftMonthTransfer() {
        val issues = mutableListOf<String>()
        launch().use { scenario ->
            try {
                waitText("시연 계정으로 둘러보기")
                capture("00-login")
                click("병동 관리자")
                waitText("월별 근무표")
                capture("01-admin-home")
                scenario.recreate()
                waitText("월별 근무표")
                tab("MORE")
                click("병동 바꾸기")
                waitText("내 병동")
                capture("02-ward-list")
                click("B6 가상 시연 병동")
                waitText("월별 근무표")
                tab("MEMBERS")
                waitText("팀·간호사")
                capture("03-members")
                rule.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText("가상 간호사 A1", substring = true))
                rule.onNodeWithText("가상 간호사 A1", substring = true).performClick()
                rule.onNodeWithContentDescription("뒤로").assertExists()
                capture("04-member-detail")
                back()
                tab("MORE")
                waitText("병동 바꾸기")
                capture("05-admin-more")
                click("초대 관리")
                val invitationsLoaded = runCatching { waitText("초대 목록") }.isSuccess
                if (!invitationsLoaded) issues.add("초대 관리 시연: 초대 목록 로드 실패")
                rule.onNodeWithContentDescription("뒤로").assertExists()
                capture("06-invitations")
                click("새로고침")
                if (!invitationsLoaded) waitText("다시 시도") else waitText("초대 목록")
                back()
                click("근무 설정")
                waitText("설정 항목: 근무 유형")
                waitText("근무 유형: 새 근무 유형")
                click("근무 유형: 새 근무 유형")
                click("D · 데이")
                capture("07-schedule")
                back()
                click("휴일·목표시간")
                waitText("저장된 월 목표")
                capture("08-holidays")
                back()
                tab("ROSTER")
                click("초안 작성·검토")
                rule.onNodeWithContentDescription("다음 달").performClick()
                waitText("2027년 1월 근무표 검토")
                waitText("근무 칸")
                capture("09-draft-review")
                rule.onNodeWithText("근무 칸", substring = false).performScrollTo()
                capture("09b-draft-slots")
                // Empty the supported January draft as fixture setup; February is intentionally not recorded in demo mode.
                runBlocking {
                    val demo = (instrumentation.targetContext.applicationContext as NurseFlowApplication).demoContainer
                    val ward = demo.api.wards().items.single().wardId
                    val api = demo.scheduleSettingsApi()
                    val id = requireNotNull(api.rosters(ward, "2027-01").body()).items.single { it.status == "DRAFT" }.rosterId
                    val current = api.roster(id)
                    check(api.requirements(id, requireNotNull(current.headers()["ETag"]), ScheduleRequirements(emptyList())).isSuccessful)
                }
                rule.onNodeWithContentDescription("이전 달").performClick()
                waitText("2026년 12월 근무표 검토")
                rule.onNodeWithContentDescription("다음 달").performClick()
                waitText("필요 인원 입력하기")
                capture("10-empty-demand")
                click("필요 인원 입력하기")
                waitText("설정 항목: 근무 유형")
                // Open the demand panel to verify PR #114's carried month rather than just the header.
                click("설정 항목: 근무 유형")
                click("팀별 필요 인원")
                waitText("2027-01")
                capture("11-carried-month")
                scenario.recreate()
                waitText("2027-01")
                back()
                tab("MORE")
                click("로그아웃")
                waitText("시연 계정으로 둘러보기")
                assertTrue(issues.joinToString("; "), issues.isEmpty())
            } catch (error: Throwable) { capture("failure-admin"); throw error }
        }
    }

    @Test fun nurseCalendarRequestsReentryAndRoleMenus() {
        launch().use { scenario ->
            try {
                waitText("시연 계정으로 둘러보기")
                click("간호사 A2")
                rule.waitUntil(15_000) { rule.onAllNodesWithTag("tab-HOME").fetchSemanticsNodes().isNotEmpty() }
                rule.onNodeWithTag("tab-MEMBERS").assertDoesNotExist()
                capture("12-nurse-home")
                tab("ROSTER")
                waitText("내 근무")
                capture("13-personal-roster")
                click("병동 전체")
                capture("14-ward-roster")
                tab("REQUESTS")
                click("다음 달 ›")
                waitText("2027년 1월")
                capture("15-off-requests")
                rule.onNodeWithTag("off-list").performScrollToNode(hasTestTag("off-day-28"))
                rule.onNodeWithTag("off-day-28").onChild().performClick()
                click("신청")
                capture("16-request-confirmation")
                click("제출")
                rule.onNodeWithTag("off-list").performScrollToNode(hasText("2027-01-28 · 신청", substring = false))
                rule.onNodeWithText("2027-01-28 · 신청", substring = false).assertIsDisplayed()
                capture("17-request-saved")
                scenario.recreate()
                waitText("2027년 1월")
                rule.onNodeWithTag("off-list").performScrollToNode(hasText("2027-01-28 · 신청", substring = false))
                tab("MORE")
                waitText("병동 바꾸기")
                assertTrue(rule.onAllNodesWithText("초대 관리", substring = false).fetchSemanticsNodes().isEmpty())
                assertTrue(rule.onAllNodesWithText("근무 설정", substring = false).fetchSemanticsNodes().isEmpty())
                capture("18-nurse-more")
                tab("REQUESTS")
                // A fresh tab entry deliberately opens the current month; rotation preserves the chosen month.
                waitText("2026년 12월")
                click("다음 달 ›")
                waitText("2027년 1월")
                rule.onNodeWithTag("off-list").performScrollToNode(hasText("2027-01-28 · 신청", substring = false))
                tab("MORE")
                click("로그아웃")
                waitText("시연 계정으로 둘러보기")
            } catch (error: Throwable) { capture("failure-nurse"); throw error }
        }
    }
}
