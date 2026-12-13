package com.nurseflow.roster.domain.generation

import com.nurseflow.roster.domain.model.ShiftAssignment
import com.nurseflow.roster.domain.model.ShiftKind
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

private data class GroupKey(val date: LocalDate, val shiftTypeId: UUID, val teamId: UUID)

private fun groupKey(slot: EngineSlot): GroupKey? =
    if (slot.shiftTypeId != null && slot.teamId != null) GroupKey(slot.date, slot.shiftTypeId, slot.teamId) else null

/** One slot the engine may fill. */
data class EngineSlot(
    val id: UUID,
    val date: LocalDate,
    val kind: ShiftKind,
    val startsAt: Instant,
    val endsAt: Instant,
    val teamId: UUID?,
    val seniorRequired: Boolean,
    /** Shift type, so slots of one type, date and team form one shift group for career mixing (A19b). */
    val shiftTypeId: UUID? = null,
    /** Target credit of the shift type (before a nurse's dedicated Night credit). */
    val creditMinutes: Int = 0,
    /** False when the shift's hours count toward the next month (decision 14): it then adds nothing this month. */
    val countsThisMonth: Boolean = true,
    /** A weekend or holiday of the month (the target calendar's rest dates): weekend shifts are spread evenly. */
    val weekend: Boolean = false,
) {
    fun assign(nurseId: UUID) = ShiftAssignment(id, nurseId, date, kind, startsAt, endsAt)
}

/**
 * A rosterable nurse and the soft-goal facts about them (A19b). Defaults leave a goal out: no career tier, no
 * target, not Night-dedicated.
 */
data class EngineNurse(
    val id: UUID,
    val teamId: UUID?,
    /**
     * True for the upper half of the team's manual order (decision 12: the admin's drag order, which wins over the
     * hospital start month), false for the lower half, null without a team.
     */
    val upperCareer: Boolean? = null,
    /** Monthly target minutes; null when unknown. */
    val targetMinutes: Int? = null,
    /** Minutes already credited before this run: leave, half-days, SOF, a carried-in Night (not [EngineInput.kept]). */
    val initialCreditMinutes: Int = 0,
    /** Credit of a Night for this nurse when the ward sets a dedicated Night credit; null uses the slot's own. */
    val nightCreditMinutes: Int? = null,
    /** Night-dedicated this month (a term covers it, or the work pattern is NIGHT_ONLY): Nights go to them first. */
    val dedicatedNight: Boolean = false,
    /**
     * Nights from which this general nurse needs an SOF that the run will suggest; reaching it adds the credit the
     * suggested SOF days will earn. Null when no SOF will be suggested.
     */
    val sofNightThreshold: Int? = null,
    /** Credit of one SOF day. */
    val anticipatedSofMinutes: Int = 0,
    /** SOF days the run will suggest. */
    val sofDays: Int = 1,
    /**
     * Dates an SOF there would be credited (target days with no leave, half-day, rest day or confirmed off request).
     * Only those the nurse is not working count, so the anticipated credit is at most what the suggestion can earn.
     * Null counts every SOF day.
     */
    val sofCreditDates: Set<LocalDate>? = null,
)

/**
 * The hard-rule judgement of placing [nurse] on [slot], given only that nurse's current assignments. It returns the
 * codes of every rule that blocks it, empty when allowed. The service builds it from the same checks as manual
 * assignment, validation and confirmation, so the engine never decides a rule on its own. Every rule is per nurse,
 * which is why the nurse's own assignments are enough.
 */
fun interface PlacementCheck {
    fun blockers(slot: EngineSlot, nurse: EngineNurse, nurseAssignments: Collection<ShiftAssignment>): List<String>
}

enum class EngineStop { TIME_LIMIT, CANCELLED }

data class EngineInput(
    /** Slots to fill, in any order: the engine sorts them. */
    val slots: List<EngineSlot>,
    /** Rosterable nurses. */
    val nurses: List<EngineNurse>,
    /** Assignments that stay as they are: preserved locked slots and adjacent published months. */
    val fixed: List<ShiftAssignment>,
    /** Shifts already held in this roster (preserved slots), used for balancing only. */
    val initialCounts: Map<UUID, Int> = emptyMap(),
    val initialNightCounts: Map<UUID, Int> = emptyMap(),
    /** Submitted, unconfirmed off requests: a preference, so such a nurse is tried last for that date. */
    val requestedOffs: Set<Pair<UUID, LocalDate>> = emptySet(),
    /**
     * Slots of this month that keep their nurse (preserved locked slots). Their shifts, Nights, credit, weekends and
     * career tiers count toward the soft goals on top of [initialCounts] and [initialNightCounts]; their assignments
     * must also be in [fixed].
     */
    val kept: List<Pair<EngineSlot, UUID>> = emptyList(),
)

data class UnfilledCause(
    val slotId: UUID,
    val candidateCount: Int,
    val reason: String,
    /** Rule code to the number of nurses it blocked, most first. */
    val blockers: List<Pair<String, Int>>,
)

data class EngineResult(
    /** Slot id to nurse id, in the order the placements were made final. */
    val selected: Map<UUID, UUID>,
    val stopped: EngineStop?,
    val unfilled: List<UnfilledCause>,
    /** Slots filled by the local improvement phase (each one adds a filled slot). */
    val improvements: Int,
)

/**
 * Deterministic automatic placement (A19a, decision 22: heuristic, no solver; this interface lets a solver replace
 * it later). Same input, same result: every choice follows a total order ending in ids, and the improvement budget
 * is counted in checks, not time.
 *
 * 1. Greedy: slots by date, start, senior slots first, id. For each, nurses in [State.candidates] order (A19b soft
 *    goals: own team, submitted off requests, Night-dedicated nurses on Nights, monthly target, career mix of the
 *    shift group, weekend balance, most time still short, fewer shifts, fewer Nights, id); the first allowed nurse
 *    takes it. Soft goals only order candidates: every placement still passes [PlacementCheck].
 * 2. Local improvement: for each slot still empty, look for a nurse blocked only by their own placements
 *    (overlap, one shift a day, rest after Night/Evening, consecutive days). Move one of that nurse's placements from this run to
 *    the empty slot and refill the freed slot with another allowed nurse. It is applied only when both succeed,
 *    so the filled count only grows and the result is never below the greedy one.
 */
class GenerationEngine(
    private val check: PlacementCheck,
    private val improvementBudget: Int = DEFAULT_IMPROVEMENT_BUDGET,
) {
    fun run(input: EngineInput, stop: () -> EngineStop? = { null }): EngineResult {
        val state = State(input)
        val ordered = input.slots.sortedWith(SLOT_ORDER)
        val poll = Poll(stop)
        val attempted = mutableSetOf<UUID>()
        greedy@ for (slot in ordered) {
            if (poll.now() != null) break@greedy
            for (nurse in state.candidates(slot)) {
                // A stop between checks leaves this slot unattempted rather than judged.
                if (poll.tick() != null) break@greedy
                if (check.blockers(slot, nurse, state.of(nurse.id)).isEmpty()) {
                    state.place(slot, nurse.id)
                    break
                }
            }
            attempted += slot.id
        }
        var improvements = 0
        if (poll.stopped == null) {
            var budget = improvementBudget
            improve@ for (slot in ordered) {
                if (slot.id in state.selected) continue
                if (poll.now() != null || budget <= 0) break@improve
                val (filled, used) = improve(slot, state, budget, poll)
                budget -= used
                if (filled) improvements++
            }
        }
        val unfilled = ordered.filter { it.id !in state.selected }.map { slot ->
            if (slot.id !in attempted || poll.now() != null) UnfilledCause(slot.id, input.nurses.size, NOT_ATTEMPTED, emptyList())
            else cause(slot, state, input.nurses, poll) ?: UnfilledCause(slot.id, input.nurses.size, NOT_ATTEMPTED, emptyList())
        }
        // Once more right before handing the result over: the last placement may have run past the limit.
        poll.now()
        return EngineResult(LinkedHashMap(state.selected), poll.stopped, unfilled, improvements)
    }

    /**
     * Stop signal shared by every phase. [now] asks at once; [tick] asks every [POLL_EVERY] rule checks, since a
     * check is cheap and asking may read the database. Once stopped it stays stopped.
     */
    private class Poll(private val signal: () -> EngineStop?) {
        var stopped: EngineStop? = null
            private set
        private var count = 0

        fun now(): EngineStop? {
            if (stopped == null) stopped = signal()
            return stopped
        }

        fun tick(): EngineStop? = if (stopped != null || ++count % POLL_EVERY == 0) now() else null
    }

    /** Returns whether the slot got filled and how many checks it used. Never changes state once stopped. */
    private fun improve(slot: EngineSlot, state: State, budget: Int, poll: Poll): Pair<Boolean, Int> {
        var used = 0
        fun allowed(target: EngineSlot, nurse: EngineNurse, own: Collection<ShiftAssignment>): Boolean? {
            if (used >= budget || poll.tick() != null) return null
            used++
            return check.blockers(target, nurse, own).isEmpty()
        }
        for (nurse in state.candidates(slot)) {
            if (used >= budget || poll.tick() != null) break
            val now = check.blockers(slot, nurse, state.of(nurse.id)).also { used++ }
            if (now.isEmpty()) {
                state.place(slot, nurse.id)
                return true to used
            }
            if (!PLACEMENT_CODES.containsAll(now)) continue
            for (moved in state.movable(nurse.id, slot.date)) {
                val rest = state.of(nurse.id).filterNot { it.assignmentId == moved.id }
                when (allowed(slot, nurse, rest)) {
                    null -> return false to used
                    false -> continue
                    true -> Unit
                }
                for (other in state.candidates(moved)) {
                    if (other.id == nurse.id) continue
                    when (allowed(moved, other, state.of(other.id))) {
                        null -> return false to used
                        false -> continue
                        true -> {
                            state.unplace(moved)
                            state.place(slot, nurse.id)
                            state.place(moved, other.id)
                            return true to used
                        }
                    }
                }
            }
        }
        return false to used
    }

    /** Null when a stop arrives part-way: the caller reports the slot as not attempted. */
    private fun cause(slot: EngineSlot, state: State, nurses: List<EngineNurse>, poll: Poll): UnfilledCause? {
        if (nurses.isEmpty()) return UnfilledCause(slot.id, 0, NO_ACTIVE_NURSES, emptyList())
        val counts = mutableMapOf<String, Int>()
        var free = false
        for (nurse in nurses.sortedBy { it.id.toString() }) {
            if (poll.tick() != null) return null
            val codes = check.blockers(slot, nurse, state.of(nurse.id)).distinct()
            if (codes.isEmpty()) free = true
            codes.forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        val blockers = counts.entries.sortedWith(compareBy({ -it.value }, { rank(it.key) }, { it.key })).map { it.key to it.value }
        // A nurse still free here means the improvement budget ran out before this slot.
        val reason = if (free || blockers.isEmpty()) NOT_ATTEMPTED else blockers.first().first
        return UnfilledCause(slot.id, nurses.size, reason, blockers)
    }

    private class State(input: EngineInput) {
        private val nurses = input.nurses
        private val nurseById = input.nurses.associateBy { it.id }
        private val requestedOffs = input.requestedOffs
        private val byNurse: MutableMap<UUID, MutableList<ShiftAssignment>> =
            input.fixed.groupByTo(mutableMapOf()) { it.nurseId }
        private val counts = input.initialCounts.toMutableMap()
        private val nights = input.initialNightCounts.toMutableMap()
        private val credit = input.nurses.associateTo(mutableMapOf()) { it.id to it.initialCreditMinutes }
        private val weekends = mutableMapOf<UUID, Int>()
        /** Shifts per date per nurse (fixed ones included), for the SOF dates still free. */
        private val workedDates = mutableMapOf<UUID, MutableMap<LocalDate, Int>>()
        /** Career tiers placed in each shift group (date, shift type, team). */
        private val groups = mutableMapOf<GroupKey, MutableList<Boolean>>()
        /** Placements made by this run, by slot: the only ones the improvement phase may move. */
        private val placed = mutableMapOf<UUID, EngineSlot>()
        val selected = LinkedHashMap<UUID, UUID>()

        init {
            input.fixed.forEach { worked(it.nurseId, it.shiftDate, +1) }
            input.kept.forEach { (slot, nurseId) -> count(slot, nurseId, +1) }
        }

        private fun worked(nurseId: UUID, date: LocalDate, sign: Int) {
            val dates = workedDates.getOrPut(nurseId) { mutableMapOf() }
            dates[date] = (dates[date] ?: 0) + sign
        }

        fun of(nurseId: UUID): List<ShiftAssignment> = byNurse[nurseId] ?: emptyList()

        private fun slotCredit(slot: EngineSlot, nurse: EngineNurse): Int = when {
            !slot.countsThisMonth -> 0
            slot.kind == ShiftKind.NIGHT -> nurse.nightCreditMinutes ?: slot.creditMinutes
            else -> slot.creditMinutes
        }

        /**
         * Credit the nurse would have with [slot] placed: shifts so far plus this one, and the SOF the run will
         * suggest once their Nights (this one included) reach the SOF count.
         */
        private fun creditAfter(slot: EngineSlot, nurse: EngineNurse): Int {
            val nightsAfter = (nights[nurse.id] ?: 0) + if (slot.kind == ShiftKind.NIGHT) 1 else 0
            val sof = if (nurse.sofNightThreshold != null && nightsAfter >= nurse.sofNightThreshold) {
                val creditable = nurse.sofCreditDates?.let { dates ->
                    val worked = workedDates[nurse.id]
                    dates.count { it != slot.date && (worked?.get(it) ?: 0) == 0 }
                } ?: nurse.sofDays
                minOf(nurse.sofDays, creditable) * nurse.anticipatedSofMinutes
            } else 0
            return (credit[nurse.id] ?: 0) + slotCredit(slot, nurse) + sof
        }

        /** 0 when the nurse adds a missing tier to the slot's shift group, 1 when neutral, 2 when it repeats one. */
        private fun careerKey(slot: EngineSlot, nurse: EngineNurse): Int {
            val tier = nurse.upperCareer ?: return 1
            val present = groupKey(slot)?.let(groups::get)?.takeIf { it.isNotEmpty() } ?: return 1
            return if (tier in present) 2 else 0
        }

        fun candidates(slot: EngineSlot): List<EngineNurse> = nurses.sortedWith(
            compareBy<EngineNurse>(
                { slot.teamId != null && it.teamId != slot.teamId },
                { (it.id to slot.date) in requestedOffs },
                // Nights go to dedicated nurses first; Day and Evening to everyone else first.
                { (slot.kind == ShiftKind.NIGHT) != it.dedicatedNight },
                { n -> n.targetMinutes?.let { creditAfter(slot, n) > it } ?: false },
                { careerKey(slot, it) },
                { if (slot.weekend) weekends[it.id] ?: 0 else 0 },
                { n -> n.targetMinutes?.let { creditAfter(slot, n) - it } ?: 0 },
                { counts[it.id] ?: 0 },
                { nights[it.id] ?: 0 },
                { it.id.toString() },
            ),
        )

        /** This run's placements of the nurse, nearest to [date] first. */
        fun movable(nurseId: UUID, date: LocalDate): List<EngineSlot> =
            of(nurseId).mapNotNull { a -> a.assignmentId?.let { placed[it] }?.takeIf { selected[it.id] == nurseId } }
                .sortedWith(compareBy({ kotlin.math.abs(it.date.toEpochDay() - date.toEpochDay()) }, { it.date }, { it.startsAt }, { it.id.toString() }))

        fun place(slot: EngineSlot, nurseId: UUID) {
            byNurse.getOrPut(nurseId) { mutableListOf() } += slot.assign(nurseId)
            selected[slot.id] = nurseId
            placed[slot.id] = slot
            counts[nurseId] = (counts[nurseId] ?: 0) + 1
            worked(nurseId, slot.date, +1)
            count(slot, nurseId, +1)
        }

        fun unplace(slot: EngineSlot) {
            val nurseId = selected.remove(slot.id) ?: return
            placed.remove(slot.id)
            byNurse[nurseId]?.removeIf { it.assignmentId == slot.id }
            counts[nurseId] = (counts[nurseId] ?: 1) - 1
            worked(nurseId, slot.date, -1)
            count(slot, nurseId, -1)
        }

        /** Soft-goal tallies of one shift; [initialCounts] already holds kept shifts, so shifts are counted in [place]. */
        private fun count(slot: EngineSlot, nurseId: UUID, sign: Int) {
            if (slot.kind == ShiftKind.NIGHT) nights[nurseId] = (nights[nurseId] ?: 0) + sign
            if (slot.weekend) weekends[nurseId] = (weekends[nurseId] ?: 0) + sign
            val nurse = nurseById[nurseId] ?: return
            credit[nurseId] = (credit[nurseId] ?: 0) + sign * slotCredit(slot, nurse)
            val tier = nurse.upperCareer ?: return
            val key = groupKey(slot) ?: return
            val tiers = groups.getOrPut(key) { mutableListOf() }
            if (sign > 0) tiers += tier else tiers.remove(tier)
        }
    }


    companion object {
        const val NAME = "HEURISTIC_V3"
        const val DEFAULT_IMPROVEMENT_BUDGET = 2_000_000
        /** Rule checks between stop polls inside a phase. */
        const val POLL_EVERY = 64
        const val NO_ACTIVE_NURSES = "NO_ACTIVE_NURSES"
        const val NOT_ATTEMPTED = "NOT_ATTEMPTED"

        /** Codes that depend on the nurse's other placements; everything else is fixed for the nurse and slot. */
        val PLACEMENT_CODES = setOf("SHIFT_TIME_OVERLAP", "SAME_DAY_SHIFT", "REST_AFTER_NIGHT", "REST_AFTER_EVENING", "CONSECUTIVE_WORK_LIMIT")

        /** Tie-break order of reasons, as documented in the API. */
        val REASON_ORDER = listOf(
            NO_ACTIVE_NURSES, NOT_ATTEMPTED, "QUALIFICATION_MISSING", "SENIOR_REQUIRED", "CROSS_TEAM_NOT_ALLOWED",
            "SHIFT_KIND_NOT_ALLOWED", "APPROVED_LEAVE_OVERLAP", "APPROVED_HALF_DAY_OVERLAP", "CONFIRMED_OFF_REQUEST",
            "REST_DAY_ASSIGNMENT_CONFLICT", "SHIFT_TIME_OVERLAP", "SAME_DAY_SHIFT", "REST_AFTER_NIGHT", "REST_AFTER_EVENING", "CONSECUTIVE_WORK_LIMIT",
        )

        private fun rank(code: String) = REASON_ORDER.indexOf(code).let { if (it < 0) REASON_ORDER.size else it }

        val SLOT_ORDER: Comparator<EngineSlot> =
            compareBy({ it.date }, { it.startsAt }, { !it.seniorRequired }, { it.id.toString() })

        private val MESSAGES = mapOf(
            NO_ACTIVE_NURSES to "편성할 수 있는 간호사가 없습니다.",
            NOT_ATTEMPTED to "제한 시간이나 취소로 이 칸을 끝까지 검토하지 못했습니다.",
            "QUALIFICATION_MISSING" to "필수 자격을 가진 간호사가 부족합니다.",
            "SENIOR_REQUIRED" to "선임 자격이 있는 간호사가 부족합니다.",
            "CROSS_TEAM_NOT_ALLOWED" to "이 팀 간호사가 모두 불가하고 허용된 팀 간 지원이 없습니다.",
            "SHIFT_KIND_NOT_ALLOWED" to "근무 형태상 이 근무를 할 수 없는 간호사가 많습니다.",
            "APPROVED_LEAVE_OVERLAP" to "승인된 휴가와 겹치는 간호사가 많습니다.",
            "APPROVED_HALF_DAY_OVERLAP" to "승인된 반차와 겹치는 간호사가 많습니다.",
            "CONFIRMED_OFF_REQUEST" to "확정된 희망 오프 날짜인 간호사가 많습니다.",
            "REST_DAY_ASSIGNMENT_CONFLICT" to "이날이 휴식일(OF·SOF 등)인 간호사가 많습니다.",
            "SHIFT_TIME_OVERLAP" to "같은 시간대에 이미 다른 근무가 배치된 간호사가 많습니다.",
            "SAME_DAY_SHIFT" to "같은 날 이미 다른 근무가 배치된 간호사가 많습니다.",
            "REST_AFTER_NIGHT" to "나이트 다음 날 데이 금지 규칙에 걸리는 간호사가 많습니다.",
            "REST_AFTER_EVENING" to "이브닝 다음 날 데이 금지 규칙에 걸리는 간호사가 많습니다.",
            "CONSECUTIVE_WORK_LIMIT" to "최대 연속 근무일에 걸리는 간호사가 많습니다.",
        )

        fun message(reason: String): String = MESSAGES[reason] ?: "필수 규칙 때문에 채우지 못한 칸입니다."
    }
}
