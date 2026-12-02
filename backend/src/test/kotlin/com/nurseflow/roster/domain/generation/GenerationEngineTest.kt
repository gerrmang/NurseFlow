package com.nurseflow.roster.domain.generation

import com.nurseflow.roster.domain.model.RosterRestDay
import com.nurseflow.roster.domain.model.ShiftKind
import com.nurseflow.roster.domain.model.WorkPattern
import com.nurseflow.roster.domain.rule.ConsecutiveWorkRule
import com.nurseflow.roster.domain.rule.RosterRuleValidator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID
import kotlin.random.Random

/** Fictional nurses and slots only. */
class GenerationEngineTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val month = YearMonth.of(2027, 1)

    private fun id(n: Int) = UUID.fromString("00000000-0000-0000-0000-%012d".format(n))

    private fun slot(n: Int, day: Int, kind: ShiftKind, start: String, end: String, senior: Boolean = false): EngineSlot {
        val date = month.atDay(day)
        val s = LocalTime.parse(start)
        val e = LocalTime.parse(end)
        val endDate = if (e <= s) date.plusDays(1) else date
        return EngineSlot(id(1000 + n), date, kind, date.atTime(s).atZone(zone).toInstant(),
            endDate.atTime(e).atZone(zone).toInstant(), null, senior)
    }

    /** A real hard-rule check: the shared validator with a consecutive-work limit, plus a static "cannot" set. */
    private fun realCheck(
        maxDays: Int = 5,
        rests: List<RosterRestDay> = emptyList(),
        cannot: Set<Pair<UUID, UUID>> = emptySet(),
        patterns: Map<UUID, WorkPattern> = emptyMap(),
    ): PlacementCheck {
        val validator = RosterRuleValidator()
        val consecutive = ConsecutiveWorkRule(maxDays, month.atDay(1)..month.atEndOfMonth(), rests)
        return PlacementCheck { slot, nurse, own ->
            buildList {
                if (nurse.id to slot.id in cannot) add("QUALIFICATION_MISSING")
                validator.validate(slot.assign(nurse.id), own, emptyList(), patterns[nurse.id] ?: WorkPattern.GENERAL, consecutive)
                    .forEach { add(it.code) }
            }
        }
    }

    @Test
    fun `improvement fills a slot the greedy pass leaves empty`() {
        val day = slot(1, 4, ShiftKind.DAY, "07:00", "15:00")
        val mid = slot(2, 4, ShiftKind.DAY, "11:00", "19:00")
        val a = EngineNurse(id(1), null)
        val b = EngineNurse(id(2), null)
        val check = realCheck(cannot = setOf(b.id to mid.id))
        val input = EngineInput(listOf(day, mid), listOf(a, b), emptyList())

        val greedy = GenerationEngine(check, improvementBudget = 0).run(input)
        assertEquals(mapOf(day.id to a.id), greedy.selected)
        val unfilled = greedy.unfilled.single()
        assertEquals("QUALIFICATION_MISSING", unfilled.reason, "a: overlap, b: qualification; a tie follows the documented order")
        assertEquals(listOf("QUALIFICATION_MISSING" to 1, "SHIFT_TIME_OVERLAP" to 1, "SAME_DAY_SHIFT" to 1), unfilled.blockers)

        val improved = GenerationEngine(check).run(input)
        assertEquals(mapOf(day.id to b.id, mid.id to a.id), improved.selected.toSortedMap())
        assertEquals(1, improved.improvements)
        assertTrue(improved.unfilled.isEmpty())
    }

    @Test
    fun `same input gives the same result whatever the input order`() {
        val (input, check) = month(nurses = 12, perShift = 3, seed = 7)
        val first = GenerationEngine(check).run(input)
        val shuffled = input.copy(slots = input.slots.shuffled(Random(1)), nurses = input.nurses.shuffled(Random(2)))
        val second = GenerationEngine(check).run(shuffled)
        assertEquals(first.selected.toSortedMap(), second.selected.toSortedMap())
        assertEquals(first.unfilled, second.unfilled)
    }

    @Test
    fun `never fills fewer slots than the greedy pass and keeps every placement valid`() {
        repeat(8) { seed ->
            val (input, check) = month(nurses = 6 + seed, perShift = 2, seed = seed)
            val greedy = GenerationEngine(check, improvementBudget = 0).run(input)
            val improved = GenerationEngine(check).run(input)
            assertTrue(improved.selected.size >= greedy.selected.size, "seed $seed")
            println("seed $seed: greedy ${greedy.selected.size}, improved ${improved.selected.size} of ${input.slots.size}")
            assertEquals(input.slots.size - improved.selected.size, improved.unfilled.size)
            assertNoViolations(input, check, improved.selected)
        }
    }

    @Test
    fun `no nurses and a stop are reported as causes`() {
        val s = slot(1, 3, ShiftKind.DAY, "07:00", "15:00")
        val none = GenerationEngine(realCheck()).run(EngineInput(listOf(s), emptyList(), emptyList()))
        assertEquals(GenerationEngine.NO_ACTIVE_NURSES, none.unfilled.single().reason)

        val stopped = GenerationEngine(realCheck()).run(EngineInput(listOf(s), listOf(EngineNurse(id(1), null)), emptyList())) {
            EngineStop.TIME_LIMIT
        }
        assertEquals(EngineStop.TIME_LIMIT, stopped.stopped)
        assertEquals(GenerationEngine.NOT_ATTEMPTED, stopped.unfilled.single().reason)
    }

    @Test
    fun `a stop that arrives after the greedy pass ends the improvement and is reported`() {
        val day = slot(1, 4, ShiftKind.DAY, "07:00", "15:00")
        val mid = slot(2, 4, ShiftKind.DAY, "11:00", "19:00")
        val a = EngineNurse(id(1), null)
        val b = EngineNurse(id(2), null)
        var calls = 0
        // Two slot checks in the greedy pass, then the stop is seen before the first improvement.
        val result = GenerationEngine(realCheck(cannot = setOf(b.id to mid.id)))
            .run(EngineInput(listOf(day, mid), listOf(a, b), emptyList())) { if (++calls > 2) EngineStop.TIME_LIMIT else null }
        assertEquals(EngineStop.TIME_LIMIT, result.stopped)
        assertEquals(mapOf(day.id to a.id), result.selected)
        assertEquals(0, result.improvements)
        assertEquals(GenerationEngine.NOT_ATTEMPTED, result.unfilled.single().reason)
    }

    @Test
    fun `a time limit passed while the last slot is filled is still reported`() {
        val s = slot(1, 3, ShiftKind.DAY, "07:00", "15:00")
        var calls = 0
        // The slot's own check passes; the limit is over by the time the engine finishes.
        val result = GenerationEngine(realCheck()).run(EngineInput(listOf(s), listOf(EngineNurse(id(1), null)), emptyList())) {
            if (++calls > 1) EngineStop.TIME_LIMIT else null
        }
        assertEquals(mapOf(s.id to id(1)), result.selected)
        assertEquals(EngineStop.TIME_LIMIT, result.stopped)
    }

    @Test
    fun `a stop is seen between rule checks inside one slot`() {
        val s = slot(1, 3, ShiftKind.DAY, "07:00", "15:00")
        val nurses = (1..200).map { EngineNurse(id(it), null) }
        val checks = intArrayOf(0)
        val blocked = PlacementCheck { _, _, _ -> checks[0]++; listOf("QUALIFICATION_MISSING") }
        var calls = 0
        val result = GenerationEngine(blocked).run(EngineInput(listOf(s), nurses, emptyList())) {
            if (++calls > 1) EngineStop.CANCELLED else null
        }
        assertEquals(EngineStop.CANCELLED, result.stopped)
        assertEquals(GenerationEngine.POLL_EVERY - 1, checks[0], "stops at the first poll inside the slot, not after all 200 nurses")
        assertEquals(GenerationEngine.NOT_ATTEMPTED, result.unfilled.single().reason)
    }

    @Test
    fun `a month for a large ward finishes within the bound`() {
        // 31 days × D/E/N × 6 = 558 slots, with the real validator and a 5-day consecutive limit. 60 nurses can
        // cover it; 12 cannot, which makes the improvement phase search the most.
        for (nurses in listOf(60, 12)) {
            val (input, check) = month(nurses = nurses, perShift = 6, seed = 3)
            val started = System.nanoTime()
            val result = GenerationEngine(check).run(input)
            val millis = (System.nanoTime() - started) / 1_000_000
            println("GenerationEngine 558 slots / $nurses nurses: ${millis}ms, filled ${result.selected.size}, improvements ${result.improvements}")
            assertTrue(millis < 20_000, "took ${millis}ms")
            assertNoViolations(input, check, result.selected)
        }
    }

    @Test
    fun `fills up to a 168-hour target and no further while someone else is still short`() {
        // 21 target days x 480 minutes = 168 hours. Nurse 1 already has two leave days credited.
        val target = 168 * 60
        val nurses = listOf(
            EngineNurse(id(1), null, targetMinutes = target, initialCreditMinutes = 2 * 480),
            EngineNurse(id(2), null, targetMinutes = target),
            EngineNurse(id(3), null, targetMinutes = target),
        )
        val slots = (1..30).flatMap { day -> (0..1).map { slot(day * 10 + it, day, ShiftKind.DAY, "07:00", "15:00").copy(creditMinutes = 480) } } +
            slot(999, 31, ShiftKind.DAY, "07:00", "15:00").copy(creditMinutes = 480)
        val result = GenerationEngine(realCheck(maxDays = 31)).run(EngineInput(slots, nurses, emptyList()))

        assertEquals(61, result.selected.size)
        val shifts = result.selected.values.groupingBy { it }.eachCount()
        assertEquals(mapOf(id(1) to 19, id(2) to 21, id(3) to 21), shifts)
        nurses.forEach { assertEquals(target, it.initialCreditMinutes + 480 * shifts.getValue(it.id), "${it.id}") }
    }

    @Test
    fun `weekend shifts are spread evenly before total shifts`() {
        val a = EngineNurse(id(1), null)
        val b = EngineNurse(id(2), null)
        // January 2027: 2, 9 are Saturdays and 3, 10 Sundays.
        val weekend = listOf(2, 3, 9, 10).mapIndexed { i, day -> slot(i, day, ShiftKind.DAY, "07:00", "15:00").copy(weekend = true) }
        val input = EngineInput(weekend, listOf(a, b), emptyList(), initialCounts = mapOf(a.id to 10))
        val result = GenerationEngine(realCheck(maxDays = 31)).run(input)
        assertEquals(mapOf(a.id to 2, b.id to 2), result.selected.values.groupingBy { it }.eachCount())
        // Without the weekend flag the fewer-shifts rule gives every one of them to nurse 2.
        val plain = GenerationEngine(realCheck(maxDays = 31)).run(input.copy(slots = weekend.map { it.copy(weekend = false) }))
        assertEquals(mapOf(b.id to 4), plain.selected.values.groupingBy { it }.eachCount())
    }

    @Test
    fun `a Night-dedicated nurse gets the month's 15 Nights and general nurses the Days`() {
        val dedicated = EngineNurse(id(1), null, dedicatedNight = true)
        val general = EngineNurse(id(2), null)
        val nights = (0 until 15).map { slot(it, 1 + 2 * it, ShiftKind.NIGHT, "22:00", "07:00") }
        val days = listOf(slot(100, 2, ShiftKind.DAY, "07:00", "15:00"), slot(101, 30, ShiftKind.DAY, "07:00", "15:00"))
        val result = GenerationEngine(realCheck(maxDays = 31)).run(EngineInput(nights + days, listOf(general, dedicated), emptyList()))

        assertEquals(nights.associate { it.id to dedicated.id } + days.associate { it.id to general.id }, result.selected)
    }

    @Test
    fun `a shift group mixes the upper and lower half of the team order`() {
        val team = id(500)
        val nurses = listOf(true, true, false, false).mapIndexed { i, upper -> EngineNurse(id(i + 1), team, upperCareer = upper) }
        val group = (0..1).map { slot(it, 5, ShiftKind.DAY, "07:00", "15:00").copy(teamId = team, shiftTypeId = id(600)) }
        val mixed = GenerationEngine(realCheck()).run(EngineInput(group, nurses, emptyList()))
        assertEquals(setOf(id(1), id(3)), mixed.selected.values.toSet())
        // Without tiers the id order alone would put the two upper nurses together.
        val plain = GenerationEngine(realCheck()).run(EngineInput(group, nurses.map { it.copy(upperCareer = null) }, emptyList()))
        assertEquals(setOf(id(1), id(2)), plain.selected.values.toSet())
    }

    @Test
    fun `the SOF a nurse will get counts toward their target once they reach the SOF Nights`() {
        val target = 3 * 480
        // Nurse 1 reaches the threshold with its first Night; the suggested SOF then fills the rest of its target.
        val sof = EngineNurse(id(1), null, targetMinutes = target, sofNightThreshold = 1, anticipatedSofMinutes = 2 * 480)
        // Nurse 2 is only one shift short, so without the SOF nurse 1 would look shorter and take the Day too.
        val other = EngineNurse(id(2), null, targetMinutes = target, initialCreditMinutes = 2 * 480)
        val slots = listOf(
            slot(1, 4, ShiftKind.NIGHT, "22:00", "07:00").copy(creditMinutes = 480),
            slot(2, 8, ShiftKind.DAY, "07:00", "15:00").copy(creditMinutes = 480),
        )
        val result = GenerationEngine(realCheck(maxDays = 31)).run(EngineInput(slots, listOf(sof, other), emptyList()))
        assertEquals(mapOf(slots[0].id to sof.id, slots[1].id to other.id), result.selected)
    }

    @Test
    fun `a Night with no base credit still earns the nurse's dedicated Night credit`() {
        // Nurse 1's Nights are credited 600 minutes by the ward even though the shift type credits none.
        val a = EngineNurse(id(1), null, targetMinutes = 600, nightCreditMinutes = 600)
        val b = EngineNurse(id(2), null, targetMinutes = 600, initialCreditMinutes = 120)
        val night = slot(1, 4, ShiftKind.NIGHT, "22:00", "07:00").copy(creditMinutes = 0)
        val day = slot(2, 8, ShiftKind.DAY, "07:00", "15:00").copy(creditMinutes = 480)
        // Nurse 2 works no Nights, so nurse 1 takes it.
        val check = realCheck(maxDays = 31, patterns = mapOf(b.id to WorkPattern.DAY_EVENING_ONLY))
        val result = GenerationEngine(check).run(EngineInput(listOf(night, day), listOf(a, b), emptyList()))
        // After the Night nurse 1 is at the target, so the Day goes to nurse 2.
        assertEquals(mapOf(night.id to a.id, day.id to b.id), result.selected)
    }

    @Test
    fun `the Night that reaches the SOF count is judged with the SOF it brings`() {
        // Taking this Night would give nurse 1 480 + a 480-minute SOF = 960, over its 720 target.
        val a = EngineNurse(id(1), null, targetMinutes = 720, sofNightThreshold = 1, anticipatedSofMinutes = 480)
        val b = EngineNurse(id(2), null, targetMinutes = 960, initialCreditMinutes = 480)
        val night = slot(1, 4, ShiftKind.NIGHT, "22:00", "07:00").copy(creditMinutes = 480)
        val result = GenerationEngine(realCheck(maxDays = 31)).run(EngineInput(listOf(night), listOf(a, b), emptyList()))
        assertEquals(mapOf(night.id to b.id), result.selected)
    }

    @Test
    fun `the anticipated SOF credit is limited to the days an SOF could still be credited on`() {
        // Two SOF days, but only the 20th is a free target day: one SOF day of credit, not two.
        val a = EngineNurse(id(1), null, targetMinutes = 1440, sofNightThreshold = 1, anticipatedSofMinutes = 480, sofDays = 2,
            sofCreditDates = setOf(month.atDay(20)))
        val b = EngineNurse(id(2), null, targetMinutes = 1440, initialCreditMinutes = 720)
        val night = slot(1, 4, ShiftKind.NIGHT, "22:00", "07:00").copy(creditMinutes = 480)
        val result = GenerationEngine(realCheck(maxDays = 31)).run(EngineInput(listOf(night), listOf(a, b), emptyList()))
        // Nurse 1 ends 480 short against nurse 2's 240, so it takes the Night; counting two SOF days it would look done.
        assertEquals(mapOf(night.id to a.id), result.selected)


        // The only creditable date is the Night's own date, so no SOF credit is anticipated and the Night does not
        // push nurse 1 over a 480-minute target.
        val own = a.copy(targetMinutes = 480, sofDays = 1, sofCreditDates = setOf(month.atDay(4)))
        val even = b.copy(targetMinutes = 480, initialCreditMinutes = 0)
        assertEquals(mapOf(night.id to own.id), GenerationEngine(realCheck(maxDays = 31)).run(EngineInput(listOf(night), listOf(own, even), emptyList())).selected)
        // Counting the SOF regardless, nurse 1 would look over the target and lose the Night.
        assertEquals(mapOf(night.id to even.id), GenerationEngine(realCheck(maxDays = 31))
            .run(EngineInput(listOf(night), listOf(own.copy(sofCreditDates = null), even), emptyList())).selected)
    }

    private fun assertNoViolations(input: EngineInput, check: PlacementCheck, selected: Map<UUID, UUID>) {
        val slots = input.slots.associateBy { it.id }
        val byNurse = selected.entries.groupBy({ it.value }, { slots.getValue(it.key) })
        for ((nurseId, own) in byNurse) {
            val nurse = input.nurses.single { it.id == nurseId }
            for (slot in own) {
                val others = own.filter { it.id != slot.id }.map { it.assign(nurseId) }
                assertEquals(emptyList<String>(), check.blockers(slot, nurse, others), "$slot for $nurseId")
            }
        }
    }

    /** A fictional month: D 07–15, E 15–23, N 23–07 each day, some Night-only and Day/Evening-only nurses, weekly rests. */
    private fun month(nurses: Int, perShift: Int, seed: Int): Pair<EngineInput, PlacementCheck> {
        val random = Random(seed)
        val people = (1..nurses).map { EngineNurse(id(it), null) }
        var n = 0
        val slots = (1..month.lengthOfMonth()).flatMap { day ->
            (1..perShift).flatMap {
                listOf(
                    slot(++n, day, ShiftKind.DAY, "07:00", "15:00", senior = it == 1),
                    slot(++n, day, ShiftKind.EVENING, "15:00", "23:00"),
                    slot(++n, day, ShiftKind.NIGHT, "23:00", "07:00"),
                )
            }
        }
        val patterns = people.associate {
            it.id to when (random.nextInt(6)) { 0 -> WorkPattern.NIGHT_ONLY; 1 -> WorkPattern.DAY_EVENING_ONLY; else -> WorkPattern.GENERAL }
        }
        val rests = people.flatMap { p ->
            val offset = random.nextInt(7)
            (1..month.lengthOfMonth()).filter { (it + offset) % 7 == 0 }
                .map { RosterRestDay(p.id, month.atDay(it), com.nurseflow.roster.domain.model.RestDayKind.OF) }
        }
        val cannot = slots.filter { it.seniorRequired }.flatMap { s -> people.filter { random.nextInt(3) == 0 }.map { it.id to s.id } }.toSet()
        return EngineInput(slots, people, emptyList()) to realCheck(5, rests, cannot, patterns)
    }
}
