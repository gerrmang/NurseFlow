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
import com.nurseflow.app.core.demo.DemoRecording
import com.nurseflow.app.core.demo.DemoRole
import kotlinx.coroutines.runBlocking
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.YearMonth

/** PR #111–114 through the real Activity, navigation and on-device fictional demo. No saved user session. */
@RunWith(AndroidJUnit4::class)
class AndroidRedesignDemoDeviceTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun recording(): DemoRecording {
        assumeTrue("Run scripts/e2e/android-redesign-demo.mjs explicitly", InstrumentationRegistry.getArguments().getString("androidRedesignE2e") == "true")
        val data = instrumentation.targetContext.assets.open("demo/demo-data.json").bufferedReader().use { DemoRecording.parse(it.readText()) }
        assertEquals("시연 자료를 기기 현재 월에 맞춰 갱신하세요.", YearMonth.now().toString(), data.thisMonth)
        assertEquals(YearMonth.parse(data.thisMonth).plusMonths(1).toString(), data.nextMonth)
        return data
    }
    private fun monthLabel(month: String): String = YearMonth.parse(month).let { "${it.year}년 ${it.monthValue}월" }
    private fun waitText(text: String) = rule.waitUntil(15_000) {
        rule.onAllNodesWithText(text, substring = false).fetchSemanticsNodes().isNotEmpty()
    }
    private fun waitCalendar(month: String) {
        val prefix = "${YearMonth.parse(month).monthValue}월 1일"
        rule.waitUntil(15_000) { rule.onAllNodesWithContentDescription(prefix, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun reveal(text: String, clickable: Boolean = false) {
        val match = if (clickable) hasText(text, substring = false) and hasClickAction() else hasText(text, substring = false)
        rule.waitUntil(15_000) {
            if (rule.onAllNodes(match).fetchSemanticsNodes().isEmpty()) {
                if (rule.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty()) {
                    runCatching { rule.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(match) }
                }
            }
            rule.onAllNodes(match).fetchSemanticsNodes().isNotEmpty()
        }
    }
    private fun click(text: String) {
        reveal(text, clickable = true)
        val match = hasText(text, substring = false) and hasClickAction() and isEnabled()
        rule.waitUntil(15_000) { rule.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
        val node = rule.onAllNodes(match).onFirst()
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
        val recorded = recording()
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
                val firstName = runBlocking {
                    val demo = (instrumentation.targetContext.applicationContext as NurseFlowApplication).demoContainer
                    demo.staffAdminApi().staff(demo.api.wards().items.single().wardId).items.first().displayName
                }
                rule.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText(firstName, substring = true))
                rule.onNodeWithText(firstName, substring = true).performClick()
                rule.onNodeWithContentDescription("뒤로").assertExists()
                capture("04-member-detail")
                back()
                tab("MORE")
                waitText("병동 바꾸기")
                capture("05-admin-more")
                click("초대 관리")
                reveal("초대 목록")
                rule.onNodeWithContentDescription("뒤로").assertExists()
                capture("06-invitations")
                click("새로고침")
                reveal("초대 목록")
                back()
                click("근무 설정")
                waitText("설정 항목: 근무 유형")
                waitText("근무 유형: 새 근무 유형")
                click("근무 유형: 새 근무 유형")
                click("D · 데이")
                capture("07-schedule")
                click("설정 항목: 근무 유형")
                click("팀별 필요 인원")
                rule.onNodeWithText("대상 월 (YYYY-MM)").performTextReplacement(recorded.nextMonth)
                click("월 조회")
                reveal("팀별 기본 인원")
                rule.onNodeWithTag("demand-daily-0").performScrollTo().assertIsDisplayed()
                capture("07b-team-demand")
                back()
                click("근무 규칙·Night")
                rule.waitUntil(15_000) { rule.onAllNodesWithTag("rules-summary").fetchSemanticsNodes().isNotEmpty() }
                val nextLimit = runBlocking {
                    val demo = (instrumentation.targetContext.applicationContext as NurseFlowApplication).demoContainer
                    val ward = demo.api.wards().items.single().wardId
                    val before = requireNotNull(demo.ruleSettingsApi().consecutive(ward).body()).maxConsecutiveWorkDays
                    if (before < 31) before + 1 else 30
                }
                rule.onNodeWithTag("limit").performScrollTo().performTextReplacement(nextLimit.toString())
                androidx.test.espresso.Espresso.closeSoftKeyboard()
                rule.onNodeWithTag("limit-save").performScrollTo().assertIsDisplayed().performClick()
                click("확인")
                reveal("· 연속근무 최대 ${nextLimit}일")
                rule.onNodeWithTag("rules-summary").performScrollTo().assertIsDisplayed()
                capture("07c-rules-saved")
                back()
                click("휴일·목표시간")
                waitText("저장된 월 목표")
                capture("08-holidays")
                back()
                tab("ROSTER")
                click("초안 작성·검토")
                waitText("${monthLabel(recorded.nextMonth)} 근무표 검토")
                waitText("근무 칸")
                capture("09-draft-review")
                click("간호사×날짜 표")
                reveal("팀 전체")
                rule.onAllNodesWithText(firstName, substring = false).onLast().performScrollTo().assertIsDisplayed()
                capture("09a-roster-grid")
                click("날짜별 보기")
                rule.onNodeWithText("근무 칸", substring = false).performScrollTo()
                capture("09b-draft-slots")
                // Empty the supported January draft as fixture setup; February is intentionally not recorded in demo mode.
                runBlocking {
                    val demo = (instrumentation.targetContext.applicationContext as NurseFlowApplication).demoContainer
                    val ward = demo.api.wards().items.single().wardId
                    val api = demo.scheduleSettingsApi()
                    val id = requireNotNull(api.rosters(ward, recorded.nextMonth).body()).items.single { it.status == "DRAFT" }.rosterId
                    val current = api.roster(id)
                    check(api.requirements(id, requireNotNull(current.headers()["ETag"]), ScheduleRequirements(emptyList())).isSuccessful)
                }
                rule.onNodeWithContentDescription("이전 달").performClick()
                waitText("${monthLabel(recorded.thisMonth)} 근무표 검토")
                rule.onNodeWithContentDescription("다음 달").performClick()
                waitText("필요 인원 입력하기")
                capture("10-empty-demand")
                click("필요 인원 입력하기")
                waitText("설정 항목: 근무 유형")
                // Open the demand panel to verify PR #114's carried month rather than just the header.
                click("설정 항목: 근무 유형")
                click("팀별 필요 인원")
                waitText(recorded.nextMonth)
                capture("11-carried-month")
                scenario.recreate()
                waitText(recorded.nextMonth)
                back()
                tab("MORE")
                click("로그아웃")
                waitText("시연 계정으로 둘러보기")
            } catch (error: Throwable) { capture("failure-admin"); throw error }
        }
    }

    @Test fun nurseCalendarRequestsReentryAndRoleMenus() {
        val recorded = recording()
        val submitted = "${recorded.nextMonth}-28 · 신청"
        launch().use { scenario ->
            try {
                waitText("시연 계정으로 둘러보기")
                click("간호사 ${recorded.roles.getValue(DemoRole.NURSE).displayName}")
                rule.waitUntil(15_000) { rule.onAllNodesWithTag("tab-HOME").fetchSemanticsNodes().isNotEmpty() }
                rule.onNodeWithTag("tab-MEMBERS").assertDoesNotExist()
                capture("12-nurse-home")
                tab("ROSTER")
                waitText("내 근무")
                waitCalendar(recorded.thisMonth)
                capture("13-personal-roster")
                click("병동 전체")
                waitCalendar(recorded.thisMonth)
                capture("14-ward-roster")
                tab("REQUESTS")
                click("다음 달 ›")
                waitText(monthLabel(recorded.nextMonth))
                capture("15-off-requests")
                rule.onNodeWithTag("off-list").performScrollToNode(hasTestTag("off-day-28"))
                rule.onNodeWithTag("off-day-28").onChild().performClick()
                click("희망 오프 제출")
                capture("16-request-confirmation")
                click("제출")
                rule.onNodeWithTag("off-list").performScrollToNode(hasText(submitted, substring = false))
                rule.onNodeWithText(submitted, substring = false).assertIsDisplayed()
                capture("17-request-saved")
                scenario.recreate()
                waitText(monthLabel(recorded.nextMonth))
                rule.onNodeWithTag("off-list").performScrollToNode(hasText(submitted, substring = false))
                tab("MORE")
                waitText("병동 바꾸기")
                assertTrue(rule.onAllNodesWithText("초대 관리", substring = false).fetchSemanticsNodes().isEmpty())
                assertTrue(rule.onAllNodesWithText("근무 설정", substring = false).fetchSemanticsNodes().isEmpty())
                capture("18-nurse-more")
                tab("REQUESTS")
                // A fresh tab entry deliberately opens the current month; rotation preserves the chosen month.
                waitText(monthLabel(recorded.thisMonth))
                click("다음 달 ›")
                waitText(monthLabel(recorded.nextMonth))
                rule.onNodeWithTag("off-list").performScrollToNode(hasText(submitted, substring = false))
                tab("MORE")
                click("로그아웃")
                waitText("시연 계정으로 둘러보기")
            } catch (error: Throwable) { capture("failure-nurse"); throw error }
        }
    }
}
