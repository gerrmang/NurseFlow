package com.nurseflow.app.feature.draft

import com.nurseflow.app.core.network.DraftAbsence
import com.nurseflow.app.core.network.DraftRestDay
import com.nurseflow.app.core.network.DraftSlot
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * The nurse × date grid of the admin's draft, as on the web: each cell is the nurse's shift that day, else a stated
 * rest day (OF, SOF), else approved leave (VY, 반차), else unassigned. Only the server decides whether a change is allowed.
 */
object RosterGridModel {
    private val kindOrder = mapOf("DAY" to 0, "EVENING" to 1, "NIGHT" to 2)

    fun dates(month: String): List<String> = YearMonth.parse(month).let { ym -> (1..ym.lengthOfMonth()).map { ym.atDay(it).toString() } }

    /** The month's shift codes in D, E, N order, then any other code by name. */
    fun codes(slots: List<DraftSlot>): List<String> = slots.distinctBy { it.shiftCode }
        .sortedWith(compareBy<DraftSlot> { kindOrder[it.shiftKind] ?: 3 }.thenBy { it.shiftCode }).map { it.shiftCode }

    /** The nurse's placed slot on [date], if any. */
    fun slotOf(slots: List<DraftSlot>, nurseId: String, date: String): DraftSlot? = slots.firstOrNull { it.date == date && it.assignment?.nurseId == nurseId }

    /** Leave by "nurseId|date" in the roster's zone; a VY wins over a half-day on the same date. */
    fun leave(absences: List<DraftAbsence>, timeZone: String): Map<String, String> {
        val zone = ZoneId.of(timeZone)
        val map = mutableMapOf<String, String>()
        for (a in absences) {
            val start = Instant.parse(a.startsAt); val end = Instant.parse(a.endsAt).minusMillis(1)
            if (end < start) continue
            var day = start.atZone(zone).toLocalDate()
            val last = end.atZone(zone).toLocalDate()
            while (!day.isAfter(last)) {
                val key = "${a.nurseId}|$day"
                if (map[key] != "APPROVED_LEAVE") map[key] = a.kind
                day = day.plusDays(1)
            }
        }
        return map
    }

    /** What a cell shows: shift code, OF/SOF, VY/반차, or null for unassigned. */
    fun cell(slots: List<DraftSlot>, rests: List<DraftRestDay>, leave: Map<String, String>, nurseId: String, date: String): String? =
        slotOf(slots, nurseId, date)?.shiftCode
            ?: rests.firstOrNull { it.nurseId == nurseId && it.date == date }?.kind
            ?: leave["$nurseId|$date"]?.let { if (it == "APPROVED_HALF_DAY") "반차" else "VY" }

    /** The team the nurse mostly works for this month, to prefer an empty slot of that team. */
    fun homeTeam(slots: List<DraftSlot>, nurseId: String): String? = slots.filter { it.assignment?.nurseId == nurseId && it.teamId != null }
        .groupingBy { it.teamId!! }.eachCount().maxByOrNull { it.value }?.key

    /** An empty slot of [code] on [date]: the nurse's team first, then a slot without a team, a senior slot last within each. */
    fun pickOpenSlot(slots: List<DraftSlot>, date: String, code: String, teamId: String?): DraftSlot? =
        slots.filter { it.date == date && it.shiftCode == code && it.assignment == null }
            .sortedWith(compareBy<DraftSlot>({ (if (teamId != null && it.teamId == teamId) 0.0 else if (it.teamId == null) 1.0 else 2.0) + if (it.seniorRequired) 0.5 else 0.0 }, { it.startAt }, { it.slotId }))
            .firstOrNull()

    /** Placed / required per code and date, for the coverage line above the grid. */
    fun coverage(slots: List<DraftSlot>, date: String, code: String): Pair<Int, Int> =
        slots.filter { it.date == date && it.shiftCode == code }.let { list -> list.count { it.assignment != null } to list.size }

    fun weekday(date: String): Int = LocalDate.parse(date).dayOfWeek.value % 7
}
