package com.nurseflow.app.core.demo

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.YearMonth

/*
 * Demo mode only (who: someone shown NurseFlow on a phone or emulator without a server; why: try 칸 직접 배치,
 * 자동배치 and 공개 on fictional data). A light copy of the server's core hard rules and a small rotation-based
 * auto-assign, ported from the web demo (web/src/demo/demoRoster.ts). The real server stays the authority: this
 * never runs for a signed-in ward, and nothing here is saved.
 */

@Serializable data class DemoAssignment(val nurseId: String, val displayName: String, val locked: Boolean = false)

@Serializable data class DemoSlot(
    val slotId: String, val date: String, val shiftTypeId: String, val shiftCode: String, val shiftKind: String,
    val startAt: String, val endAt: String, var status: String, var assignment: DemoAssignment? = null,
    val teamId: String? = null, val seniorRequired: Boolean = false,
)

@Serializable data class DemoDiagnostic(val code: String, val severity: String, val message: String, val affectedDate: String? = null)
@Serializable data class DemoRestDay(val nurseId: String, val date: String, val kind: String, val suggested: Boolean = false)
@Serializable data class DemoAbsence(val absenceId: String, val nurseId: String, val kind: String, val startsAt: String, val endsAt: String)
@Serializable data class DemoSupportAllowance(
    val nurseId: String, val teamId: String, val startDate: String, val endDate: String,
    val status: String, val shiftTypeIds: List<String> = emptyList(),
)

data class DemoNurse(
    val nurseId: String, val displayName: String, val teamId: String?, val teamIndex: Int, val senior: Boolean, val pattern: String,
)

/** nurse → date → shift kind. */
typealias WorkMap = MutableMap<String, MutableMap<String, String>>

class RuleContext(
    val nurses: Map<String, DemoNurse>,
    val maxConsecutive: Int,
    /** Recorded OF/SOF days of the draft and the published month before it. */
    val restDays: List<DemoRestDay>,
    /** `nurseId|date` of confirmed preferred days off. */
    val confirmedOff: Set<String>,
    /** Work published for the month before the draft. */
    val carry: Map<String, Map<String, String>>,
    /** First and last date the consecutive-work rule looks at. */
    val covered: Pair<String, String>,
    /** Dates of the draft month where a day the nurse does not work ends a run (demo simplification). */
    val openDays: Set<String>? = null,
    val absences: List<DemoAbsence> = emptyList(),
    val supportAllowances: List<DemoSupportAllowance> = emptyList(),
)

fun addDays(date: String, n: Long): String = LocalDate.parse(date).plusDays(n).toString()
fun monthDates(month: String): List<String> = YearMonth.parse(month).let { m -> (1..m.lengthOfMonth()).map { m.atDay(it).toString() } }

private fun hard(code: String, message: String, date: String) = DemoDiagnostic(code, "HARD", message, date)

fun workMap(slots: List<DemoSlot>, skipSlotId: String? = null): WorkMap {
    val map: WorkMap = mutableMapOf()
    for (s in slots) {
        val a = s.assignment ?: continue
        if (s.slotId == skipSlotId) continue
        map.getOrPut(a.nurseId) { mutableMapOf() }[s.date] = s.shiftKind
    }
    return map
}

private fun overlaps(aStart: String, aEnd: String, bStart: String, bEnd: String) =
    java.time.Instant.parse(aStart) < java.time.Instant.parse(bEnd) && java.time.Instant.parse(bStart) < java.time.Instant.parse(aEnd)

/** The hard rules for placing [nurseId] on [slot]. [work] holds the draft's other assignments. */
fun validate(ctx: RuleContext, slot: DemoSlot, nurseId: String, work: Map<String, Map<String, String>>, open: Set<String>? = null): List<DemoDiagnostic> {
    val openDays = open ?: ctx.openDays
    val nurse = ctx.nurses[nurseId]
    val date = slot.date
    if (nurse == null) return listOf(hard("NURSE_NOT_FOUND", "편성 대상 간호사가 아닙니다.", date))
    val out = mutableListOf<DemoDiagnostic>()
    if (slot.teamId != null && slot.teamId != nurse.teamId && ctx.supportAllowances.none {
        it.status == "ACTIVE" && it.nurseId == nurseId && it.teamId == slot.teamId && date >= it.startDate && date <= it.endDate &&
            (it.shiftTypeIds.isEmpty() || slot.shiftTypeId in it.shiftTypeIds)
    }) {
        out += hard("CROSS_TEAM_NOT_ALLOWED", "관리자가 허용한 팀 간 지원 범위 밖의 배치입니다.", date)
    }
    if (slot.seniorRequired && !nurse.senior) out += hard("SENIOR_REQUIRED", "선임 자격이 필요한 근무 칸입니다.", date)
    val own = work[nurseId] ?: emptyMap()
    val carried = ctx.carry[nurseId]
    fun kindOn(d: String) = own[d] ?: carried?.get(d)
    val rests = ctx.restDays.filter { it.nurseId == nurseId }.map { it.date }.toSet()
    if (date in rests) out += hard("REST_DAY_ASSIGNMENT_CONFLICT", "휴식일에는 근무를 배정할 수 없습니다.", date)
    else {
        var count = 1
        for (step in listOf(-1L, 1L)) {
            var d = addDays(date, step)
            while (d >= ctx.covered.first && d <= ctx.covered.second && d !in rests) {
                val worked = kindOn(d) != null
                if (openDays != null && d in openDays && !worked) break
                if (worked) count++
                d = addDays(d, step)
            }
        }
        if (count > ctx.maxConsecutive) out += hard("CONSECUTIVE_WORK_LIMIT", "휴식일 사이에 근무할 수 있는 최대 일수는 ${ctx.maxConsecutive}일입니다.", date)
    }
    for (a in ctx.absences) {
        if (a.nurseId != nurseId || !overlaps(slot.startAt, slot.endAt, a.startsAt, a.endsAt)) continue
        out += if (a.kind == "APPROVED_LEAVE") hard("APPROVED_LEAVE_OVERLAP", "이미 등록된 승인 휴가 시간과 겹칩니다.", date)
        else hard("APPROVED_HALF_DAY_OVERLAP", "이미 등록된 반차 시간과 겹칩니다.", date)
    }
    if ("$nurseId|$date" in ctx.confirmedOff) out += hard("CONFIRMED_OFF_REQUEST", "관리자가 확정한 희망 오프 날짜에는 근무를 배정할 수 없습니다.", date)
    if ((nurse.pattern == "NIGHT_ONLY" && slot.shiftKind != "NIGHT") ||
        (nurse.pattern == "DAY_EVENING_ONLY" && slot.shiftKind != "DAY" && slot.shiftKind != "EVENING")) {
        out += hard("SHIFT_KIND_NOT_ALLOWED", "간호사의 근무 형태에서 허용하지 않는 근무입니다.", date)
    }
    if (kindOn(date) != null) out += hard("SAME_DAY_SHIFT", "같은 날짜에 이미 다른 근무가 배정되어 있습니다. 하루에 한 근무만 배치할 수 있습니다.", date)
    val before = kindOn(addDays(date, -1)); val after = kindOn(addDays(date, 1))
    if ((slot.shiftKind == "DAY" && before == "NIGHT") || (slot.shiftKind == "NIGHT" && after == "DAY")) {
        out += hard("REST_AFTER_NIGHT", "나이트 근무 다음 날에는 데이 근무를 배치할 수 없습니다.", date)
    }
    if ((slot.shiftKind == "DAY" && before == "EVENING") || (slot.shiftKind == "EVENING" && after == "DAY")) {
        out += hard("REST_AFTER_EVENING", "이브닝 근무 다음 날에는 데이 근무를 배치할 수 없습니다.", date)
    }
    return out
}

/** Every assignment of the draft that breaks a hard rule now, with its violations. */
fun currentViolations(ctx: RuleContext, slots: List<DemoSlot>): List<Pair<DemoSlot, List<DemoDiagnostic>>> {
    val all = workMap(slots)
    val found = mutableListOf<Pair<DemoSlot, List<DemoDiagnostic>>>()
    for (slot in slots) {
        val a = slot.assignment ?: continue
        val others: Map<String, Map<String, String>> = all.toMutableMap<String, Map<String, String>>().also { m ->
            all[a.nurseId]?.let { own -> m[a.nurseId] = own.toMutableMap().apply { remove(slot.date) } }
        }
        val v = validate(ctx, slot, a.nurseId, others)
        if (v.isNotEmpty()) found += slot to v
    }
    return found
}

// ---- automatic placement -----------------------------------------------------------------------------------

private val ROTATION = listOf("D", "D", "E", "E", "OF", "N", "N", "OF")
private val OFFSET_ORDER = listOf(0, 4, 1, 5, 2, 6, 3, 7)
private val NIGHT_BLOCK = listOf("N", "N", "N", "OF", "OF")
private fun codeOf(kind: String) = when (kind) { "DAY" -> "D"; "EVENING" -> "E"; "NIGHT" -> "N"; else -> "O" }
private fun mod(a: Long, n: Int) = (((a % n) + n) % n).toInt()
private fun dayNumber(date: String) = LocalDate.parse(date).toEpochDay()
fun rotationCode(teamIndex: Int, date: String) = ROTATION[mod(dayNumber(date) + OFFSET_ORDER.indexOf(teamIndex % 8), 8)]

class GenerateInput(
    val month: String, val slots: List<DemoSlot>, val ctx: RuleContext, val preserveLocked: Boolean,
    val submittedOff: Set<String>, val dedicated: Set<String>, val sofThreshold: Int, val sofDays: Int,
)
class GenerateResult(val slots: List<DemoSlot>, val restDays: List<DemoRestDay>)

/** Fills the draft day by day; every placement is checked with [validate], so the result has no hard violation. */
fun generate(input: GenerateInput): GenerateResult {
    val ctx = input.ctx
    val dates = monthDates(input.month)
    val open = dates.toSet()
    val slots = input.slots.map { s ->
        if (input.preserveLocked && s.assignment?.locked == true) s.copy() else s.copy(status = "UNFILLED", assignment = null)
    }
    val nurses = ctx.nurses.values.toList()
    val dedicated = nurses.filter { it.nurseId in input.dedicated || it.pattern == "NIGHT_ONLY" }
    val nightOnly = dedicated.map { it.nurseId }.toSet()
    val share = slots.size.toDouble() / maxOf(1, nurses.size)
    val count = mutableMapOf<String, Int>(); val nights = mutableMapOf<String, Int>()
    for (s in slots) s.assignment?.let { a ->
        count.merge(a.nurseId, 1, Int::plus)
        if (s.shiftKind == "NIGHT") nights.merge(a.nurseId, 1, Int::plus)
    }
    val work = workMap(slots)
    fun kindOn(id: String, d: String) = work[id]?.get(d) ?: ctx.carry[id]?.get(d)
    fun runLength(id: String, d: String): Int { var n = 0; var x = addDays(d, -1); while (kindOn(id, x) != null) { n++; x = addDays(x, -1) }; return n }
    fun plan(nurse: DemoNurse, date: String) = if (nurse.nurseId in nightOnly)
        NIGHT_BLOCK[mod(dayNumber(date) + dedicated.indexOfFirst { it.nurseId == nurse.nurseId } * 2L, NIGHT_BLOCK.size)]
    else rotationCode(nurse.teamIndex, date)

    dates.forEachIndexed { index, date ->
        val expected = share * (index + 1) / dates.size
        val openSlots = slots.filter { it.date == date && it.assignment == null }.toMutableList()
        fun score(nurse: DemoNurse, slot: DemoSlot): Double {
            val id = nurse.nurseId
            val wanted = plan(nurse, date)
            var s = if (wanted == codeOf(slot.shiftKind)) 100.0 else if (wanted == "OF") -45.0 else -10.0
            if (id in nightOnly) s += if (wanted == "OF") 30 else 60
            else if (slot.shiftKind == "NIGHT" && dedicated.isNotEmpty()) s -= 15
            if (slot.teamId != null && slot.teamId != nurse.teamId) s -= 60
            if ("$id|$date" in input.submittedOff) s -= 130
            if (!slot.seniorRequired && nurse.senior) s -= 12
            s -= 18 * ((count[id] ?: 0) - expected)
            if (slot.shiftKind == "NIGHT" && id !in nightOnly) s -= 6 * maxOf(0, (nights[id] ?: 0) - 8)
            val run = runLength(id, date)
            if (run >= ctx.maxConsecutive - 1) s -= 25
            if (run > 0 && kindOn(id, addDays(date, -1)) == slot.shiftKind) s += 10
            return s
        }
        while (openSlots.isNotEmpty()) {
            var best: Triple<DemoSlot, DemoNurse, Pair<Double, Int>>? = null
            for (slot in openSlots) {
                val valid = nurses.filter { n -> !(n.nurseId in nightOnly && slot.shiftKind != "NIGHT") && validate(ctx, slot, n.nurseId, work, open).isEmpty() }
                if (valid.isEmpty()) continue
                val scored = valid.map { it to score(it, slot) }
                val top = scored.sortedWith(compareByDescending<Pair<DemoNurse, Double>> { it.second }.thenBy { it.first.teamIndex }).first()
                val options = scored.count { it.second > 0 }
                val b = best
                if (b == null || options < b.third.second || (options == b.third.second && top.second > b.third.first)) best = Triple(slot, top.first, top.second to options)
            }
            val chosen = best ?: break
            val (slot, nurse) = chosen
            openSlots.remove(slot)
            slot.assignment = DemoAssignment(nurse.nurseId, nurse.displayName, false)
            slot.status = "FILLED"
            work.getOrPut(nurse.nurseId) { mutableMapOf() }[date] = slot.shiftKind
            count.merge(nurse.nurseId, 1, Int::plus)
            if (slot.shiftKind == "NIGHT") nights.merge(nurse.nurseId, 1, Int::plus)
        }
    }
    return GenerateResult(slots, offDaysNeeded(ctx, work, dates, input))
}

/** OF days that keep every run within the limit once only recorded rests count, plus the SOF days a Night count calls for. */
private fun offDaysNeeded(ctx: RuleContext, work: WorkMap, dates: List<String>, input: GenerateInput): List<DemoRestDay> {
    val out = mutableListOf<DemoRestDay>()
    for (nurse in ctx.nurses.values) {
        val id = nurse.nurseId
        val own = work[id] ?: emptyMap()
        val carried = ctx.carry[id]
        val prior = ctx.restDays.filter { it.nurseId == id }.map { it.date }.toSet()
        var block = 0
        var d = addDays(dates.first(), -1)
        while (d >= ctx.covered.first && d !in prior) { if (carried?.get(d) != null) block++; d = addDays(d, -1) }
        var lastGap: String? = null
        val offs = mutableListOf<String>(); val gaps = mutableListOf<String>()
        for (date in dates) {
            if (date in prior) { block = 0; lastGap = null; continue }
            if (date in own) {
                block++
                val gap = lastGap
                if (block > ctx.maxConsecutive && gap != null) {
                    offs += gap
                    block = dates.count { it > gap && it <= date && it in own }
                    lastGap = null
                }
            } else { lastGap = date; gaps += date }
        }
        val nightCount = own.values.count { it == "NIGHT" }
        val sofNeeded = if (id !in input.dedicated && nurse.pattern != "NIGHT_ONLY" && input.sofDays > 0 && nightCount >= input.sofThreshold) input.sofDays else 0
        val sof = mutableListOf<String>()
        for (g in gaps) { if (sof.size >= sofNeeded) break; if (own[addDays(g, -1)] == "NIGHT" && g !in offs) sof += g }
        for (g in gaps) { if (sof.size >= sofNeeded) break; if (g !in offs && g !in sof) sof += g }
        offs.forEach { out += DemoRestDay(id, it, "OF") }
        sof.forEach { out += DemoRestDay(id, it, "SOF") }
    }
    return out.sortedWith(compareBy({ it.date }, { it.nurseId }))
}
