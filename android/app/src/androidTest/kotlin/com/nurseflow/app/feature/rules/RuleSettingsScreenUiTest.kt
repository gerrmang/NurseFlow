package com.nurseflow.app.feature.rules

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nurseflow.app.core.network.*
import com.nurseflow.app.ui.theme.NurseFlowTheme
import okhttp3.Headers
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response

/** Screen checks with a fictional ward; the server stays the authority for every rule. */
@RunWith(AndroidJUnit4::class)
class RuleSettingsScreenUiTest {
    @get:Rule val rule = createComposeRule()
    private var limit = 5
    private var revision = 1
    private fun <T> tagged(v: T) = Response.success(v, Headers.headersOf("ETag", "\"p$revision\""))
    private val api = object : RuleSettingsApi {
        override suspend fun nightPolicy(ward: String) = tagged(NightPolicy(6, 1, 2, 3, 15, revision))
        override suspend fun saveNightPolicy(ward: String, tag: String, input: NightPolicyInput) = error("unexpected")
        override suspend fun terms(ward: String, includeCancelled: Boolean) = Items(emptyList<NightTerm>())
        override suspend fun createTerm(ward: String, input: NightTermInput) = error("unexpected")
        override suspend fun endTerm(ward: String, id: String, input: NightTermEnd) = error("unexpected")
        override suspend fun consecutive(ward: String) = tagged(ConsecutivePolicy(limit, revision))
        override suspend fun saveConsecutive(ward: String, tag: String, input: ConsecutivePolicyInput): Response<ConsecutivePolicy> {
            limit = input.maxConsecutiveWorkDays; revision++; return consecutive(ward)
        }
        override suspend fun allowances(ward: String) = Items(emptyList<SupportAllowance>())
        override suspend fun createAllowance(ward: String, key: String, input: SupportAllowanceInput) = error("unexpected")
        override suspend fun revokeAllowance(ward: String, id: String) = error("unexpected")
        override suspend fun eligibility(ward: String) = Items(listOf(RuleNurse("n1", "가상 간호사", true)))
        override suspend fun staff(ward: String) = Items(emptyList<AdminStaff>())
        override suspend fun teams(ward: String) = Items(emptyList<AdminTeam>())
    }
    private val model = RuleSettingsViewModel(api, "w1", { listOf(MembershipDto("w1", "가상 병동", listOf("WARD_ADMIN"), true)) })

    @Test fun consecutiveLimitIsSavedAfterConfirmationAndSummaryFollows() {
        rule.setContent { NurseFlowTheme { RuleSettingsScreen("가상 병동", model, {}, {}) } }
        rule.waitUntil(5_000) { model.state.value.editable }
        rule.onNodeWithText("연속근무 최대 5일", substring = true).assertExists()
        rule.onNodeWithTag("limit").performTextReplacement("6")
        rule.onNodeWithTag("limit-save").performScrollTo().performClick()
        rule.onNodeWithText("확인").performClick()
        rule.waitUntil(5_000) { limit == 6 && model.state.value.editable }
        rule.onNodeWithText("연속근무 최대 6일", substring = true).assertExists()
        assertFalse(model.state.value.limitDirty)
    }
}
