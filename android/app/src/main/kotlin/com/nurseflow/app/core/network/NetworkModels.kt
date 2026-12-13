package com.nurseflow.app.core.network

import kotlinx.serialization.Serializable

// Mirrors docs/openapi.yaml. Unknown fields are ignored so additive server changes don't break the app.

@Serializable
data class Items<T>(val items: List<T>)

@Serializable
data class ApiProblemDto(val status: Int? = null, val code: String? = null, val detail: String? = null)

// ── Auth ──

@Serializable
data class KakaoLoginBody(val idToken: String, val nonce: String? = null)

@Serializable
data class RefreshTokenBody(val refreshToken: String)

@Serializable
data class SessionDto(
    val accessToken: String,
    val accessTokenExpiresAt: String,
    val refreshToken: String? = null,
    val refreshTokenExpiresAt: String,
    val user: SessionUserDto,
)

@Serializable
data class SessionUserDto(val userId: String, val displayName: String, val newUser: Boolean = false)

@Serializable
data class CurrentUserDto(val userId: String, val displayName: String, val memberships: List<MembershipDto>)

@Serializable
data class MembershipDto(
    val wardId: String,
    val wardName: String,
    val roles: List<String>,
    val canViewWardCalendar: Boolean,
    val hospitalName: String? = null,
) {
    val isAdmin: Boolean get() = "WARD_ADMIN" in roles
}

// ── Published rosters (docs/openapi.yaml: PublishedWardCalendar / PublishedPersonalCalendar) ──
// Only fields the screen needs. Absences, drafts and admin memo are never part of this contract.

@Serializable
data class PublishedWardCalendarDto(
    val month: String,
    val timeZone: String,
    val slots: List<StaffingSlotDto>,
    val wardId: String? = null,
    val revision: Int? = null,
    /** Stated rest days (OF, SOF). A nurse-day with neither a shift nor one of these is unassigned, never OFF. */
    val restDays: List<PublishedRestDayDto> = emptyList(),
    /** Rows in display order: by team, then the admin's order in the team; empty from an older server. */
    val members: List<PublishedMemberDto> = emptyList(),

    /** Approved leave by date: every nurse's for an admin, only the viewer's own for a nurse; empty from an older server. */
    val leaveDays: List<PublishedRestDayDto> = emptyList(),
)

@Serializable
data class PublishedMemberDto(val nurseId: String, val displayName: String, val teamId: String? = null, val teamName: String? = null)

@Serializable
data class PublishedRestDayDto(val nurseId: String, val displayName: String, val date: String, val kind: String)

@Serializable
data class PersonalRestDayDto(val date: String, val kind: String)

@Serializable
data class StaffingSlotDto(
    val date: String,
    val shiftTypeId: String,
    val startAt: String,
    val endAt: String,
    val status: String,
    val assignment: AssignmentDto? = null,
    /** Code stored with the published slot (D, E, N…); empty from an older server. */
    val shiftCode: String = "",
    val teamId: String? = null,
    /** The slot needs a senior-eligible nurse; false from an older server. */
    val seniorRequired: Boolean = false,
)

@Serializable
data class AssignmentDto(val displayName: String, val nurseId: String? = null)

@Serializable
data class PublishedPersonalCalendarDto(
    val month: String,
    val timeZone: String,
    val assignments: List<PersonalAssignmentDto>,
    val wardId: String? = null,
    val revision: Int? = null,
    val restDays: List<PersonalRestDayDto> = emptyList(),
    /** Own approved leave (APPROVED_LEAVE: VY, APPROVED_HALF_DAY: 반차) by date; empty from an older server. */
    val leaveDays: List<PersonalRestDayDto> = emptyList(),
)

@Serializable
data class PersonalAssignmentDto(
    val date: String,
    val shiftType: String,
    val startsAt: String,
    val endsAt: String,
)
