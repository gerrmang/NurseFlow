package com.nurseflow.app.feature.roster

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nurseflow.app.core.network.*
import com.nurseflow.app.ui.theme.NurseFlowTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.YearMonth
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import java.io.File

@RunWith(AndroidJUnit4::class)
class RevisionScreenUiTest {
    @get:Rule val rule = createComposeRule()
    private val history = RevisionHistoryDto("w", "2026-12", listOf(PublishedRevisionDto(7, "2026-12-01T00:00:00Z", true), PublishedRevisionDto(3, "2026-11-25T00:00:00Z", false)))
    @Test fun opensCurrentComparisonAndShowsAnAdditionWithoutInferringOffDuty() {
        val row = RevisionRow("2026-12-09", "2026-12-09", "내 근무", emptyList(), listOf(RevisionShift("N", "2026-12-09T14:00:00Z", "2026-12-09T22:00:00Z")))
        rule.setContent { NurseFlowTheme { RevisionScreen(YearMonth.of(2026, 12), RevisionScreenState(content = RevisionContent(history, 7, 3, "Asia/Seoul", listOf(row))), {}, {}) } }
        rule.onNodeWithText("버전 기록").assertIsDisplayed()
        rule.onNodeWithText("현재 공개").assertIsDisplayed()
        capture("b11-history.png")
        rule.onNodeWithText("현재 공개").performClick()
        rule.onNodeWithText("공개본 v7 ↔ v3 비교").assertIsDisplayed()
        rule.onNodeWithText("배정 없음").assertIsDisplayed()
        rule.onNodeWithText("23:00 → 2026-12-10 07:00").assertIsDisplayed()
        rule.onNodeWithText("OF").assertDoesNotExist()
        capture("b11-comparison.png")
        rule.onNodeWithText("‹ 뒤로").performClick()
        rule.onNodeWithText("버전 기록").assertIsDisplayed()
    }
    @Test fun firstPublicationExplainsMissingPreviousVersion() {
        rule.setContent { NurseFlowTheme { RevisionScreen(YearMonth.of(2026, 12), RevisionScreenState(content = RevisionContent(history.copy(items = history.items.take(1)), 7, null, "Asia/Seoul", emptyList())), {}, {}) } }
        rule.onNodeWithText("현재 공개").performClick()
        rule.onNodeWithText("아직 비교할 이전 공개본이 없어요.").assertIsDisplayed()
    }
    private fun capture(name: String) {
        val directory = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)!!
        File(directory, name).outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
