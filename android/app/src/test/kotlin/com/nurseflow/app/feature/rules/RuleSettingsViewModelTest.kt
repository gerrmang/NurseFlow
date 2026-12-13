package com.nurseflow.app.feature.rules

import com.nurseflow.app.core.network.*
import kotlinx.coroutines.*
import okhttp3.Headers
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response

class RuleSettingsViewModelTest {
    private var revision = 1
    private var night = NightPolicyInput(6, 1, 2, 3, 15)
    private var limit = 5
    private val terms = mutableListOf<NightTerm>()
    private val allowances = mutableListOf<SupportAllowance>()
    private val tags = mutableListOf<String>()
    private val keys = mutableListOf<String>()
    private var failure: Exception? = null
    private var admin = true
    private var expired = 0
    private val team1 = AdminTeam("t1", "1팀", 1); private val team2 = AdminTeam("t2", "2팀", 2)
    private fun staff(id: String, name: String, team: AdminTeam?) = AdminStaff(id, name, emptyList(), true, false,
        AdminCareerProfile(status = "NONE"), team, 1, false)
    private fun <T> tagged(v: T) = Response.success(v, Headers.headersOf("ETag", "\"p$revision\""))

    private val api = object : RuleSettingsApi {
        private fun check() { failure?.let { failure = null; throw it } }
        override suspend fun nightPolicy(ward: String) = tagged(NightPolicy(night.sofNightThreshold, night.sofDays, night.dedicatedHeadcount, night.dedicatedRotationMonths, night.dedicatedMinNights, revision))
        override suspend fun saveNightPolicy(ward: String, tag: String, input: NightPolicyInput): Response<NightPolicy> {
            check(); tags += tag; if (tag != "\"p$revision\"") throw ApiException(412, "STALE_POLICY_REVISION", "x")
            night = input; revision++; return nightPolicy(ward)
        }
        override suspend fun terms(ward: String, includeCancelled: Boolean) = Items(terms.filter { includeCancelled || it.status != "CANCELLED" })
        override suspend fun createTerm(ward: String, input: NightTermInput): NightTerm {
            check(); if (terms.any { it.nurseId == input.nurseId && it.status != "CANCELLED" && it.startMonth <= input.endMonth!! && input.startMonth <= it.endMonth }) throw ApiException(409, "NIGHT_DEDICATED_TERM_OVERLAP", "x")
            return NightTerm("term${terms.size}", input.nurseId, input.startMonth, input.endMonth!!, input.endMonth, "ACTIVE", "2026-12-01T00:00:00Z").also { terms += it }
        }
        override suspend fun endTerm(ward: String, id: String, input: NightTermEnd): NightTerm {
            check(); val i = terms.indexOfFirst { it.termId == id }
            terms[i] = terms[i].copy(endMonth = input.lastMonth, status = if (input.lastMonth < terms[i].startMonth) "CANCELLED" else "SHORTENED"); return terms[i]
        }
        override suspend fun consecutive(ward: String) = tagged(ConsecutivePolicy(limit, revision))
        override suspend fun saveConsecutive(ward: String, tag: String, input: ConsecutivePolicyInput): Response<ConsecutivePolicy> {
            check(); tags += tag; if (tag != "\"p$revision\"") throw ApiException(412, "STALE_POLICY_REVISION", "x")
            limit = input.maxConsecutiveWorkDays; revision++; return consecutive(ward)
        }
        override suspend fun allowances(ward: String) = Items(allowances.filter { it.status == "ACTIVE" })
        override suspend fun createAllowance(ward: String, key: String, input: SupportAllowanceInput): SupportAllowance {
            keys += key; check()
            return SupportAllowance("a${allowances.size}", input.nurseId, input.teamId, input.startDate, input.endDate, emptyList(), "ACTIVE", "2026-12-01T00:00:00Z").also { allowances += it }
        }
        override suspend fun revokeAllowance(ward: String, id: String): SupportAllowanceRevocation {
            check(); val i = allowances.indexOfFirst { it.allowanceId == id }; allowances[i] = allowances[i].copy(status = "REVOKED"); return SupportAllowanceRevocation(allowances[i], 0)
        }
        override suspend fun eligibility(ward: String) = Items(listOf(RuleNurse("n1", "가상 간호사1", true), RuleNurse("n2", "가상 간호사2", false)))
        override suspend fun staff(ward: String) = Items(listOf(staff("n1", "가상 간호사1", team1), staff("n2", "가상 간호사2", team2)))
        override suspend fun teams(ward: String) = Items(listOf(team1, team2))
    }
    private var keyCount = 0
    private val model = RuleSettingsViewModel(api, "w1", { if (admin) listOf(MembershipDto("w1", "가상 병동", listOf("WARD_ADMIN"), true)) else emptyList() },
        { true }, { expired++ }, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), newKey = { "k${keyCount++}" })
    private fun open() { model.activate(); assertTrue(model.state.value.editable) }

    @Test fun savesNightPolicyWithTagAndKeepsUnsavedLimit() {
        open(); model.editLimit("7"); model.editNight(1, "2"); model.saveNight()
        assertEquals(listOf("\"p1\""), tags); assertEquals(2, night.sofDays)
        val s = model.state.value
        assertEquals("7", s.limitForm); assertTrue(s.limitDirty); assertFalse(s.nightDirty); assertEquals("\"p2\"", s.limitTag)
        model.saveLimit(); assertEquals(7, limit); assertEquals("\"p2\"", tags.last())
    }
    @Test fun outOfRangeValuesAreNotSent() {
        open(); model.editNight(3, "13"); model.saveNight(); model.editLimit("0"); model.saveLimit()
        assertTrue(tags.isEmpty()); assertNull(parseNight(model.state.value.nightForm))
    }
    @Test fun staleTagKeepsInputAndBlocksWritesUntilReload() {
        open(); model.editLimit("8"); revision++; model.saveLimit()
        val s = model.state.value
        assertTrue(s.stale); assertFalse(s.editable); assertEquals("8", s.limitForm); assertTrue(s.notice!!.contains("최신 설정"))
        model.reload(keepDrafts = true); assertEquals("8", model.state.value.limitForm); model.saveLimit(); assertEquals(8, limit)
    }
    @Test fun emptyEndMonthSavesTheShownRotationPeriod() {
        open(); assertEquals("2027-03", model.defaultEnd("2027-01"))
        var done = false
        model.createTerm("n1", "2027-01", null) { done = it }
        assertTrue(done); assertEquals("2027-03", terms.single().endMonth)
        assertEquals(setOf("n1"), model.state.value.dedicatedIn("2027-02"))
        model.createTerm("n2", "2027-01", null); assertEquals(1, terms.size) // not eligible
    }
    @Test fun overlapIsExplainedAndTermsCanBeShortenedOrCancelled() {
        open(); model.createTerm("n1", "2027-01", "2027-03"); model.createTerm("n1", "2027-02", "2027-02")
        assertTrue(model.state.value.notice!!.contains("겹쳐요")); assertTrue(model.state.value.editable)
        val t = model.state.value.terms.single()
        model.endTerm(t, "2027-01"); assertEquals("SHORTENED", terms.single().status)
        model.endTerm(model.state.value.terms.single(), "2026-12"); assertEquals("CANCELLED", terms.single().status)
        assertTrue(model.state.value.terms.isEmpty())
        model.setIncludeCancelled(true); assertEquals(1, model.state.value.terms.size)
    }
    @Test fun allowanceRetryReusesItsKeyAndOwnTeamIsRefused() {
        open(); model.createAllowance("n1", "t1", "2027-01-01", "2027-01-10"); assertTrue(keys.isEmpty())
        failure = ApiException(0, "NETWORK", "x"); model.createAllowance("n1", "t2", "2027-01-01", "2027-01-10")
        assertTrue(model.state.value.stale); model.reload()
        model.createAllowance("n1", "t2", "2027-01-01", "2027-01-10")
        assertEquals(listOf("k0", "k0"), keys); assertEquals(1, model.state.value.allowances.size)
        model.revokeAllowance("a0"); assertTrue(model.state.value.allowances.isEmpty())
    }
    @Test fun lostAdminRightsLeavesTheScreen() {
        open(); admin = false; model.editLimit("6"); model.saveLimit()
        assertTrue(model.state.value.forbidden); assertEquals(5, limit)
    }
}
