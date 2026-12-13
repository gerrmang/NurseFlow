package com.nurseflow.roster.domain.readiness

import com.nurseflow.policy.domain.NightPolicy
import com.nurseflow.roster.domain.model.ShiftKind
import com.nurseflow.roster.domain.model.WorkPattern
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * Setup readiness and pre-generation check (A18). It only reads settings and reports what is missing or likely
 * short; it never relaxes a rule. Only [ReadinessItem.blocking] items stop automatic generation.
 */
enum class ReadinessKey {
    SHIFT_TYPES, STAFF, TEAM_SENIORS, WORK_RULES, OFF_REQUEST_POLICY, TARGET_HOURS,
    REQUIREMENTS, HOLIDAY_CALENDAR, PENDING_OFF_REQUESTS,
    /** Ward Night policy (A15): DEFAULT while the admin has not saved one (A18b). */
    NIGHT_POLICY,
    /** Night-dedicated nurses recorded for the roster's month against the policy headcount (A18b). Never blocks. */
    NIGHT_DEDICATED,
}

enum class ReadinessStatus {
    /** Set and usable. */
    COMPLETE,
    /** Not entered by the admin: the shown default is used and is not the hospital's confirmed policy. */
    DEFAULT,
    /** Usable but likely to leave slots unfilled or to need review. Never blocks. */
    WARNING,
    /** Required and absent: automatic generation is rejected until it is set. */
    MISSING,
}

data class ReadinessItem(
    val key: ReadinessKey,
    val status: ReadinessStatus,
    val message: String,
    /** Short machine-readable names of what is missing (shift kinds, team ids, …); empty when nothing is. */
    val missing: List<String> = emptyList(),
) {
    val blocking: Boolean get() = status == ReadinessStatus.MISSING
}

enum class SeniorShortageReason {
    /** No rosterable senior in the team can take this shift kind at all. */
    NO_SENIOR,
    /**
     * The team needs more senior working days than its seniors have in the month under the consecutive-work
     * limit. A nurse takes at most one shift a date, so every senior slot needs its own senior working day.
     */
    MONTHLY_CAPACITY,
    /** Some date has more of the team's senior slots than it has seniors (a nurse takes one shift a date), or more run at once across midnight. */
    SAME_DAY,
}

/** Demand and supply of one team's senior slots, for one shift kind or (kind = null) all kinds together. */
data class SeniorCoverage(
    val teamId: UUID,
    val teamName: String,
    val shiftKind: ShiftKind?,
    val requiredSeniorSlots: Int,
    val availableSeniors: Int,
    /** Upper bound of senior working days this month: seniors × [SetupReadinessEvaluator.maxShiftsPerNurse]. */
    val seniorShiftCapacity: Int,
    /** Fewest senior working days the slots need: one per senior slot, since a nurse takes one shift a date. */
    val requiredSeniorDays: Int,
    val reasons: List<SeniorShortageReason>,
    /** For SAME_DAY: the first date whose senior slots exceed the seniors. */
    val firstShortDate: LocalDate? = null,
) {
    val shortage: Boolean get() = reasons.isNotEmpty()
}

data class ReadinessTeam(val id: UUID, val name: String)

data class ReadinessNurse(val id: UUID, val teamId: UUID?, val seniorEligible: Boolean, val workPattern: WorkPattern)

data class ReadinessSlot(
    val date: LocalDate,
    val kind: ShiftKind,
    val teamId: UUID?,
    val seniorRequired: Boolean,
    val startsAt: Instant,
    val endsAt: Instant,
)

data class WardSetupInput(
    val activeShiftKinds: Set<ShiftKind>,
    val teams: List<ReadinessTeam>,
    val nurses: List<ReadinessNurse>,
    val maxConsecutiveWorkDays: Int,
    val maxOffRequestsPerMonth: Int,
    val offRequestDeadlineDay: Int,
    val targetHourPolicySet: Boolean,
    /** The ward's saved Night policy, or null when none is saved and [NightPolicy] defaults apply. */
    val nightPolicy: NightPolicy? = null,
)

data class RosterSetupInput(
    val month: YearMonth,
    val slots: List<ReadinessSlot>,
    val needsRevalidation: Boolean,
    val holidaysKnown: Boolean,
    val pendingOffRequests: Int,
    /** Nurses with a non-cancelled Night-dedicated term covering [month]. */
    val dedicatedNurseIds: Set<UUID> = emptySet(),
)

object SetupReadinessEvaluator {
    private val rosterKinds = listOf(ShiftKind.DAY, ShiftKind.EVENING, ShiftKind.NIGHT)

    fun ward(input: WardSetupInput): List<ReadinessItem> = listOf(
        shiftTypes(input), staff(input), teamSeniors(input),
        ReadinessItem(ReadinessKey.WORK_RULES, ReadinessStatus.COMPLETE, "최대 연속 근무 ${input.maxConsecutiveWorkDays}일"),
        ReadinessItem(
            ReadinessKey.OFF_REQUEST_POLICY, ReadinessStatus.COMPLETE,
            "한도 ${input.maxOffRequestsPerMonth}일 · 전달 ${input.offRequestDeadlineDay}일 마감",
        ),
        if (input.targetHourPolicySet) {
            ReadinessItem(ReadinessKey.TARGET_HOURS, ReadinessStatus.COMPLETE, "목표 시간 기준이 설정되어 있습니다.")
        } else {
            ReadinessItem(ReadinessKey.TARGET_HOURS, ReadinessStatus.DEFAULT, "목표 시간 기준이 없어 기본값(하루 8시간)을 사용합니다.")
        },
        nightPolicy(input),
    )

    fun roster(ward: WardSetupInput, roster: RosterSetupInput): List<ReadinessItem> = ward(ward) + listOf(
        requirements(roster),
        if (roster.holidaysKnown) {
            ReadinessItem(ReadinessKey.HOLIDAY_CALENDAR, ReadinessStatus.COMPLETE, "${roster.month} 휴일 달력이 있습니다.")
        } else {
            ReadinessItem(
                ReadinessKey.HOLIDAY_CALENDAR, ReadinessStatus.WARNING,
                "${roster.month} 공휴일을 아직 불러오지 않았습니다. 목표 시간이 주말만 빼고 계산됩니다.",
            )
        },
        if (roster.pendingOffRequests == 0) {
            ReadinessItem(ReadinessKey.PENDING_OFF_REQUESTS, ReadinessStatus.COMPLETE, "검토할 희망 오프가 없습니다.")
        } else {
            ReadinessItem(
                ReadinessKey.PENDING_OFF_REQUESTS, ReadinessStatus.WARNING,
                "확정하지 않은 희망 오프 ${roster.pendingOffRequests}건은 선호로만 반영됩니다.",
            )
        },
        nightDedicated(ward, roster),
    )

    private fun nightPolicy(input: WardSetupInput): ReadinessItem {
        val policy = input.nightPolicy
        return if (policy != null) {
            ReadinessItem(ReadinessKey.NIGHT_POLICY, ReadinessStatus.COMPLETE, "Night 정책: ${describe(policy)}")
        } else {
            ReadinessItem(
                ReadinessKey.NIGHT_POLICY, ReadinessStatus.DEFAULT,
                "Night 정책이 없어 기본값(${describe(NightPolicy())})을 사용합니다.",
            )
        }
    }

    private fun describe(p: NightPolicy): String =
        "Night ${p.sofNightThreshold}회 이상 SOF ${p.sofDays}일 · 전담 ${p.dedicatedHeadcount}명 · ${p.dedicatedRotationMonths}개월 순환 · 월 최소 ${p.dedicatedMinNights}회"

    /**
     * Night-dedicated headcount for the month, counted like the A15 diagnostics: only a recorded term of a
     * rosterable nurse serves. NIGHT_ONLY nurses without a term are listed in [ReadinessItem.missing], because a
     * bare work pattern does not fill the rotation. A notice only; generation still runs.
     */
    private fun nightDedicated(ward: WardSetupInput, roster: RosterSetupInput): ReadinessItem {
        val required = (ward.nightPolicy ?: NightPolicy()).dedicatedHeadcount
        val serving = ward.nurses.count { it.id in roster.dedicatedNurseIds }
        val unrecorded = ward.nurses.filter { it.workPattern == WorkPattern.NIGHT_ONLY && it.id !in roster.dedicatedNurseIds }
            .map { it.id.toString() }
        val month = roster.month
        return when {
            serving == 0 && required > 0 -> ReadinessItem(
                ReadinessKey.NIGHT_DEDICATED, ReadinessStatus.WARNING,
                "$month Night 전담 기간이 기록된 간호사가 없습니다(정책 ${required}명).", unrecorded,
            )
            serving < required -> ReadinessItem(
                ReadinessKey.NIGHT_DEDICATED, ReadinessStatus.WARNING,
                "$month Night 전담 인원이 부족합니다(${serving}/${required}명).", unrecorded,
            )
            serving > required -> ReadinessItem(
                ReadinessKey.NIGHT_DEDICATED, ReadinessStatus.WARNING,
                "$month Night 전담 인원이 정책보다 많습니다(${serving}/${required}명).", unrecorded,
            )
            unrecorded.isNotEmpty() -> ReadinessItem(
                ReadinessKey.NIGHT_DEDICATED, ReadinessStatus.WARNING,
                "Night 전담 근무 형태인데 $month 전담 기간이 없는 간호사 ${unrecorded.size}명이 있습니다.", unrecorded,
            )
            required == 0 -> ReadinessItem(ReadinessKey.NIGHT_DEDICATED, ReadinessStatus.COMPLETE, "Night 전담 인원을 두지 않습니다.")
            else -> ReadinessItem(ReadinessKey.NIGHT_DEDICATED, ReadinessStatus.COMPLETE, "$month Night 전담 ${serving}/${required}명")
        }
    }

    /**
     * Senior demand against supply per team and shift kind, plus the team as a whole. It follows the placement
     * rules: a nurse holds at most one slot a date, and the consecutive-work limit counts working days. A lower bound only: a team with no shortage here can
     * still end with unfilled senior slots once leave, rest and night rules apply. Cross-team support is not
     * counted as supply, so the notice errs towards showing a shortage.
     */
    fun seniorCoverage(ward: WardSetupInput, roster: RosterSetupInput): List<SeniorCoverage> {
        val maxDays = maxShiftsPerNurse(roster.month, ward.maxConsecutiveWorkDays)
        val seniorSlots = roster.slots.filter { it.seniorRequired && it.teamId != null }
        val seniors = ward.nurses.filter { it.seniorEligible && it.teamId != null }
        return ward.teams.flatMap { team ->
            val teamSlots = seniorSlots.filter { it.teamId == team.id }
            if (teamSlots.isEmpty()) return@flatMap emptyList()
            val teamSeniors = seniors.filter { it.teamId == team.id }
            val perKind = rosterKinds.mapNotNull { kind ->
                val slots = teamSlots.filter { it.kind == kind }
                if (slots.isEmpty()) return@mapNotNull null
                coverage(team, kind, slots, teamSeniors.count { it.workPattern.allows(kind) }, maxDays)
            }
            perKind + coverage(team, null, teamSlots, teamSeniors.size, maxDays)
        }
    }

    private fun coverage(team: ReadinessTeam, kind: ShiftKind?, slots: List<ReadinessSlot>, available: Int, maxDays: Int): SeniorCoverage {
        // A nurse takes one slot a date, and a Night running past midnight also blocks the next date's early slot.
        val perDate = slots.groupingBy { it.date }.eachCount()
        val days = slots.size
        val peak = maxOf(perDate.values.max(), maxConcurrent(slots))
        val firstShort = if (available > 0 && peak > available) {
            listOfNotNull(perDate.filterValues { it > available }.keys.minOrNull(), firstDateAbove(slots, available)).min()
        } else null
        return SeniorCoverage(
            team.id, team.name, kind, slots.size, available, available * maxDays, days,
            buildList {
                if (available == 0) add(SeniorShortageReason.NO_SENIOR)
                else {
                    if (days > available * maxDays) add(SeniorShortageReason.MONTHLY_CAPACITY)
                    if (peak > available) add(SeniorShortageReason.SAME_DAY)
                }
            },
            firstShort,
        )
    }

    /**
     * Most working days one nurse can have in the month with a day off after every [maxConsecutive] working
     * days. Rest days, leave and night rest make the real number smaller.
     */
    fun maxShiftsPerNurse(month: YearMonth, maxConsecutive: Int): Int {
        val days = month.lengthOfMonth()
        return days - days / (maxConsecutive + 1)
    }

    /** Most slots running at one instant: the fewest nurses that can hold them all. Ends sort before starts at equal times. */
    private fun maxConcurrent(slots: List<ReadinessSlot>): Int {
        var current = 0
        var peak = 0
        events(slots).forEach { (_, delta, _) ->
            current += delta
            peak = maxOf(peak, current)
        }
        return peak
    }

    private fun firstDateAbove(slots: List<ReadinessSlot>, limit: Int): LocalDate? {
        var current = 0
        events(slots).forEach { (_, delta, slot) ->
            current += delta
            if (current > limit) return slot.date
        }
        return null
    }

    private fun events(slots: List<ReadinessSlot>): List<Triple<Instant, Int, ReadinessSlot>> =
        slots.flatMap { listOf(Triple(it.startsAt, 1, it), Triple(it.endsAt, -1, it)) }
            .sortedWith(compareBy({ it.first }, { it.second }))

    private fun shiftTypes(input: WardSetupInput): ReadinessItem {
        val present = rosterKinds.filter { it in input.activeShiftKinds }
        val absent = rosterKinds - present.toSet()
        return when {
            present.isEmpty() -> ReadinessItem(
                ReadinessKey.SHIFT_TYPES, ReadinessStatus.MISSING, "D/E/N 근무 유형이 없습니다.", absent.map { it.name },
            )
            absent.isNotEmpty() -> ReadinessItem(
                ReadinessKey.SHIFT_TYPES, ReadinessStatus.WARNING,
                "${absent.joinToString("·") { it.name.first().toString() }} 근무 유형이 없습니다.", absent.map { it.name },
            )
            else -> ReadinessItem(ReadinessKey.SHIFT_TYPES, ReadinessStatus.COMPLETE, "D·E·N 근무 유형이 있습니다.")
        }
    }

    private fun staff(input: WardSetupInput): ReadinessItem {
        if (input.nurses.isEmpty()) {
            return ReadinessItem(ReadinessKey.STAFF, ReadinessStatus.MISSING, "편성할 수 있는 간호사가 없습니다.")
        }
        val teamIds = input.teams.map { it.id }.toSet()
        val withoutTeam = if (teamIds.isEmpty()) emptyList() else input.nurses.filter { it.teamId !in teamIds }
        return if (withoutTeam.isEmpty()) {
            ReadinessItem(ReadinessKey.STAFF, ReadinessStatus.COMPLETE, "${input.nurses.size}명 (팀 ${input.teams.size}개)")
        } else {
            ReadinessItem(
                ReadinessKey.STAFF, ReadinessStatus.WARNING,
                "팀이 정해지지 않은 간호사 ${withoutTeam.size}명은 팀 근무 칸에 배치되지 않습니다.",
                withoutTeam.map { it.id.toString() },
            )
        }
    }

    private fun teamSeniors(input: WardSetupInput): ReadinessItem {
        val noSenior = input.teams.filter { team -> input.nurses.none { it.teamId == team.id && it.seniorEligible } }
        return when {
            input.teams.isEmpty() -> ReadinessItem(
                ReadinessKey.TEAM_SENIORS, ReadinessStatus.COMPLETE, "팀이 없어 선임 필수 칸이 생기지 않습니다.",
            )
            noSenior.isEmpty() -> ReadinessItem(ReadinessKey.TEAM_SENIORS, ReadinessStatus.COMPLETE, "모든 팀에 선임이 있습니다.")
            else -> ReadinessItem(
                ReadinessKey.TEAM_SENIORS, ReadinessStatus.WARNING,
                "${noSenior.joinToString(", ") { it.name }}에 선임 가능한 간호사가 없어 선임 칸이 비게 됩니다.",
                noSenior.map { it.id.toString() },
            )
        }
    }

    private fun requirements(roster: RosterSetupInput): ReadinessItem = when {
        roster.slots.isEmpty() -> ReadinessItem(
            ReadinessKey.REQUIREMENTS, ReadinessStatus.MISSING, "${roster.month} 필요 인원이 입력되지 않았습니다.",
        )
        roster.needsRevalidation -> ReadinessItem(
            ReadinessKey.REQUIREMENTS, ReadinessStatus.WARNING, "설정이 바뀌어 초안을 다시 검사해야 합니다.",
        )
        else -> ReadinessItem(
            ReadinessKey.REQUIREMENTS, ReadinessStatus.COMPLETE,
            "${roster.slots.map { it.date }.distinct().size}일 · ${roster.slots.size}칸",
        )
    }
}
