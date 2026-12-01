package com.nurseflow.app.feature.schedule

import com.nurseflow.app.core.network.*
import org.junit.Assert.*
import org.junit.Test
import java.time.YearMonth

class DemandTemplateTest {
    private val calendar = HolidayCalendar("2026-11", listOf(HolidayDay("2026-11-07", "WARD_WORKDAY"), HolidayDay("2026-11-04", "WARD_REST_DAY")), listOf(HolidayDay("2026-11-03", "PUBLIC_HOLIDAY", "가상 휴일")), HolidaySource(false, null), HolidayTarget("2026-11", 30, 9, 1, 1, 1, 10, 20, 480, 9600), 1)
    @Test fun wardOverridesPrecedePublicHolidaysAndWeekends() {
        val rows = buildDemandTemplate(YearMonth.of(2026, 11), calendar, listOf(DemandPreset("virtual-team", "virtual-day", 3, 2)))
        assertEquals(30, rows.size)
        assertEquals(2, rows.single { it.date == "2026-11-03" }.requiredCount)
        assertEquals(2, rows.single { it.date == "2026-11-04" }.requiredCount)
        assertEquals(3, rows.single { it.date == "2026-11-07" }.requiredCount)
        assertEquals(2, rows.single { it.date == "2026-11-08" }.requiredCount)
    }
    @Test fun mismatchedMonthAndExcessiveDemandCannotBeApplied() {
        val presets = (1..4).map { DemandPreset("virtual-team", "virtual-$it", 100, 100) }
        assertThrows(IllegalArgumentException::class.java) { buildDemandTemplate(YearMonth.of(2026, 12), calendar, presets.take(1)) }
        assertThrows(IllegalArgumentException::class.java) { buildDemandTemplate(YearMonth.of(2026, 11), calendar, presets) }
    }
}
