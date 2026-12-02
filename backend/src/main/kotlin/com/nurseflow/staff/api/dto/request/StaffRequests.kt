package com.nurseflow.staff.api.dto.request

import com.fasterxml.jackson.annotation.JsonProperty
import com.nurseflow.common.error.ErrorCode
import com.nurseflow.common.error.InvalidRequestCode
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.util.UUID

const val YEAR_MONTH_PATTERN = "^\\d{4}-(0[1-9]|1[0-2])$"

data class TeamRequest(
    @field:NotBlank @field:Size(max = 50)
    val name: String,
    @field:Min(1) @field:Max(1000)
    val sortOrder: Int? = null,
)

@InvalidRequestCode(ErrorCode.INVALID_CAREER_POLICY)
data class CareerPolicyRequest(
    /** Lower bounds (months) of stages 2..3, strictly increasing. Default [12, 72]. */
    @field:Size(min = 2, max = 2)
    val stageThresholdMonths: List<@Min(1) @Max(600) Int>,
    @field:Size(min = 1, max = 20)
    val ranks: List<@NotBlank @Size(max = 30) String>,
)

/** Career start (입사 년월, YYYY-MM) and rank chosen from the ward's rank list. */
data class CareerProfileRequest(
    @field:Pattern(regexp = YEAR_MONTH_PATTERN)
    val careerStartedOn: String,
    @field:NotBlank @field:Size(max = 30)
    val rank: String,
)

/** Nurse-submitted month they joined this hospital; career history is administrator-managed. */
data class HospitalJoinMonthRequest(
    @field:Pattern(regexp = YEAR_MONTH_PATTERN)
    val hospitalJoinedOn: String,
)

data class StaffRequest(
    @field:NotBlank @field:Size(max = 100)
    val displayName: String,
    @field:Size(max = 50)
    val qualifications: List<@Size(min = 1, max = 64) String> = emptyList(),
    val active: Boolean = true,
    val teamId: UUID? = null,
)

data class TeamAssignmentRequest(val teamId: UUID?)

/** The team's active nurses, most senior first, as dragged by the admin. */
data class TeamOrderRequest(
    @field:Size(max = 200)
    val nurseIds: List<UUID>,
)

/**
 * Full replacement: both fields are required so a client that only toggles seniority cannot clear the
 * stage override by leaving it out. Send `stageOverride: null` to use the computed stage.
 */
data class RosterSettingsRequest(
    @param:JsonProperty(required = true)
    val seniorEligible: Boolean,
    @param:JsonProperty(required = true) @field:Min(1) @field:Max(3)
    val stageOverride: Int?,
)

/** Full replacement of the administrator-managed duty pattern. */
data class WorkPatternRequest(
    @field:Pattern(regexp = "GENERAL|DAY_EVENING_ONLY|NIGHT_ONLY")
    val workPattern: String,
)

/** Atomic edit with the last loaded editable state for optimistic concurrency. */
data class StaffDetailState(
    @field:NotBlank @field:Size(max = 100) val displayName: String,
    @field:Size(max = 50) val qualifications: List<@Size(min = 1, max = 64) String>,
    @param:JsonProperty(required = true) val teamId: UUID?,
    @param:JsonProperty(required = true) val profile: CareerProfileRequest?,
    val seniorEligible: Boolean,
    @param:JsonProperty(required = true) @field:Min(1) @field:Max(3) val stageOverride: Int?,
    @field:Pattern(regexp = "GENERAL|DAY_EVENING_ONLY|NIGHT_ONLY") val workPattern: String,
)
data class StaffDetailRequest(@field:Valid val expected: StaffDetailState, @field:Valid val value: StaffDetailState)
