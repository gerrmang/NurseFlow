package com.nurseflow.app.feature.staff

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nurseflow.app.core.network.*
import com.nurseflow.app.ui.theme.NurseFlowTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Proxy

/** Fake API Compose checks; real-server verification is separate. All people are fictional. */
@RunWith(AndroidJUnit4::class)
class StaffAdminScreenUiTest {
    @get:Rule val rule = createComposeRule()
    private val team = AdminTeam("t1", "가상 A팀", 1)
    private var names = listOf("n1", "n2", "n3")
    private var saved: List<String>? = null
    private var membershipWrites = 0
    private var teams = listOf(team)
    private var movedTeam: AdminTeam? = null
    private var teamWrites = 0
    private fun nurses() = names.mapIndexed { index, id ->
        AdminStaff(id, "가상 $id", emptyList(), true, false, AdminCareerProfile("MISSING"), movedTeam ?: team, index + 1, false)
    }
    private val api = Proxy.newProxyInstance(StaffAdminApi::class.java.classLoader, arrayOf(StaffAdminApi::class.java)) { _, method, args ->
        when (method.name) {
            "teams" -> Items(teams)
            "staff" -> Items(nurses())
            "members" -> Items(listOf(AdminMember("u1", "가상 관리자", listOf("WARD_ADMIN"), true)))
            "policy" -> AdminCareerPolicy(listOf(12, 36, 72, 120), listOf("간호사"), true)
            "eligibility" -> retrofit2.Response.success(AdminEligibility(true, 1))
            "adjustments" -> Items<AdminAdjustment>(emptyList())
            "assignTeam" -> {
                teamWrites++
                movedTeam = teams.single { it.teamId == (args!![2] as AdminTeamAssignment).teamId }
                nurses().single()
            }
            "order" -> { saved = (args!![2] as AdminTeamOrder).nurseIds; names = saved!!; Items(nurses()) }
            "membership" -> {
                membershipWrites++
                @Suppress("UNCHECKED_CAST")
                val continuation = args!!.last() as kotlin.coroutines.Continuation<Any?>
                continuation.resumeWith(Result.failure(ApiException(409, "LAST_WARD_ADMIN", "고정")))
                kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
            }
            else -> error("Unexpected fake API call: ${method.name}")
        }
    } as StaffAdminApi
    private fun show() {
        val model = StaffAdminViewModel(api, "w1", { listOf(MembershipDto("w1", "가상 병동", listOf("WARD_ADMIN"), true)) })
        rule.setContent { NurseFlowTheme { androidx.compose.material3.Surface(Modifier.fillMaxSize()) { Box(Modifier.safeDrawingPadding()) { StaffAdminScreen("가상 병동", model, {}, {}) } } } }
        rule.onNodeWithText("팀 ${teams.size}개 · 간호사 기록 ${names.size}명").assertExists()
    }
    @Test fun buttonOrderIsSavedAndReloaded() {
        show()
        rule.onNodeWithContentDescription("가상 A팀 순서 편집").performScrollTo().performClick()
        rule.onNodeWithContentDescription("가상 n1 아래로").performScrollTo().performClick()
        rule.onNodeWithText("가상 A팀 경력순 저장").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf("n2", "n1", "n3"), saved) }
        rule.onNodeWithText("1. 가상 n2").assertExists()
    }
    @Test fun serverDemoModeIsClearlyLabeled() {
        show()
        rule.onNodeWithTag("staff-demo-mode").assertTextContains("시연 모드 · 계정이 연결되지 않은 가상 간호사도", substring = true)
    }
    @Test fun longPressDragChangesOrderBeforeExplicitSave() {
        show()
        rule.onNodeWithContentDescription("가상 A팀 순서 편집").performScrollTo().performClick()
        rule.onNodeWithTag("order-n1").performScrollTo().performTouchInput {
            down(center); advanceEventTime(700); moveBy(androidx.compose.ui.geometry.Offset(0f, height * 1.3f), 500); up()
        }
        rule.onNodeWithText("가상 A팀 경력순 저장").performScrollTo().assertIsEnabled().performClick()
        rule.runOnIdle { assertEquals(listOf("n2", "n1", "n3"), saved) }
    }
    @Test fun lastAdminChangeRequiresConfirmationAndShowsServerRefusal() {
        show(); rule.onNodeWithText("권한", substring = false).performClick()
        rule.onNodeWithText("관리자 해제").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(0, membershipWrites) }
        rule.onNodeWithText("변경", substring = false).performClick()
        rule.onNodeWithTag("staff-notice").assertTextContains("마지막 활성 관리자", substring = true)
        rule.runOnIdle { assertEquals(1, membershipWrites) }
    }
    @Test fun crossTeamLongPressRequiresConfirmationBeforeWrite() {
        names = listOf("n1")
        teams = listOf(team, AdminTeam("t2", "가상 B팀", 2))
        show()
        rule.onNode(isToggleable()).performClick()
        rule.onNodeWithText("가상 B팀 · 표시 순서 2").performScrollTo()
        val target = rule.onNodeWithText("가상 B팀 · 표시 순서 2").fetchSemanticsNode().boundsInRoot.center
        val source = rule.onNodeWithTag("order-n1").fetchSemanticsNode().boundsInRoot
        rule.onNodeWithTag("order-n1").performTouchInput {
            val start = androidx.compose.ui.geometry.Offset(8f, source.height / 2)
            down(start); advanceEventTime(700)
            moveTo(target - source.topLeft, 700); up()
        }
        rule.runOnIdle { assertEquals(0, teamWrites) }
        rule.onNodeWithText("변경", substring = false).assertExists()
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        android.os.SystemClock.sleep(600) // Android's separate dialog-window animation is not driven by the Compose clock.
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.takeScreenshot().also { bitmap ->
            java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "staff-transfer-confirm.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        rule.onNodeWithText("변경", substring = false).performClick()
        rule.waitUntil(5_000) { teamWrites == 1 }
        rule.runOnIdle { assertEquals("t2", movedTeam?.teamId) }
    }
}
