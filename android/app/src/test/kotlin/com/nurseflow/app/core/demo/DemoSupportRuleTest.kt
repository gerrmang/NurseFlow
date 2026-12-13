package com.nurseflow.app.core.demo

import org.junit.Assert.*
import org.junit.Test

class DemoSupportRuleTest {
    private val nurse = DemoNurse("n", "가상 간호사", "home", 0, true, "GENERAL")
    private val slot = DemoSlot("s", "2027-01-10", "day", "D", "DAY", "2027-01-10T00:00:00Z", "2027-01-10T08:00:00Z", "UNFILLED", teamId = "away")
    private val allowance = DemoSupportAllowance("n", "away", "2027-01-10", "2027-01-11", "ACTIVE", listOf("day"))
    private fun context(allowances: List<DemoSupportAllowance>, off: Set<String> = emptySet()) = RuleContext(
        mapOf("n" to nurse), 5, emptyList(), off, emptyMap(), "2027-01-01" to "2027-01-31", supportAllowances = allowances)

    @Test fun supportChecksStatusNurseTeamInclusiveDatesAndShiftScope() {
        fun blocked(a: DemoSupportAllowance, s: DemoSlot = slot) = validate(context(listOf(a)), s, "n", emptyMap()).any { it.code == "CROSS_TEAM_NOT_ALLOWED" }
        assertFalse(blocked(allowance))
        assertFalse(blocked(allowance.copy(shiftTypeIds = emptyList())))
        assertFalse(blocked(allowance, slot.copy(date = "2027-01-11")))
        for (a in listOf(allowance.copy(status = "REVOKED"), allowance.copy(nurseId = "other"), allowance.copy(teamId = "other"),
            allowance.copy(startDate = "2027-01-11"), allowance.copy(endDate = "2027-01-09"), allowance.copy(shiftTypeIds = listOf("night")))) assertTrue(blocked(a))
        assertTrue(validate(context(emptyList()), slot, "n", emptyMap()).any { it.code == "CROSS_TEAM_NOT_ALLOWED" })
    }

    @Test fun supportNeverBypassesOtherHardRules() {
        val codes = validate(context(listOf(allowance), setOf("n|2027-01-10")), slot, "n", emptyMap()).map { it.code }
        assertFalse("CROSS_TEAM_NOT_ALLOWED" in codes)
        assertTrue("CONFIRMED_OFF_REQUEST" in codes)
    }

    @Test fun generationAndPlacedDiagnosticsUseTheSameSupportScope() {
        fun run(a: List<DemoSupportAllowance>) = generate(GenerateInput("2027-01", listOf(slot), context(a), false, emptySet(), emptySet(), 6, 1))
        assertNull(run(emptyList()).slots.single().assignment)
        val placed = run(listOf(allowance)).slots
        assertEquals("n", placed.single().assignment?.nurseId)
        assertTrue(currentViolations(context(listOf(allowance)), placed).isEmpty())
        assertTrue(currentViolations(context(listOf(allowance.copy(status = "REVOKED"))), placed).single().second.any { it.code == "CROSS_TEAM_NOT_ALLOWED" })
    }
}
