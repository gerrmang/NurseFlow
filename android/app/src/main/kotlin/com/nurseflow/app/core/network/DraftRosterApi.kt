package com.nurseflow.app.core.network

import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.http.*

/** B10a admin draft review. The server re-validates every hard rule; the app only checks response shape. */
interface DraftRosterApi {
    @GET("api/v1/wards/{w}/rosters") suspend fun rosters(@Path("w") ward: String, @Query("month") month: String): RosterSummaries
    @GET("api/v1/rosters/{r}") suspend fun roster(@Path("r") roster: String): Response<DraftRoster>
    @GET("api/v1/wards/{w}/roster-eligibility") suspend fun eligibility(@Path("w") ward: String): DraftEligibility
    @GET("api/v1/wards/{w}/teams") suspend fun teams(@Path("w") ward: String): DraftTeams
    @GET("api/v1/wards/{w}/staff?includeInactive=true") suspend fun staff(@Path("w") ward: String): Items<AdminStaff>
    @POST("api/v1/rosters/{r}/generation-jobs") suspend fun startGeneration(@Path("r") roster: String, @Header("If-Match") etag: String, @Header("Idempotency-Key") key: String, @Body body: StartGeneration): GenerationJobDto
    @GET("api/v1/generation-jobs/{j}") suspend fun job(@Path("j") job: String): GenerationJobDto
    @POST("api/v1/generation-jobs/{j}/cancel") suspend fun cancel(@Path("j") job: String, @Header("Idempotency-Key") key: String): GenerationJobDto
    @POST("api/v1/rosters/{r}/assignments/validate") suspend fun validate(@Path("r") roster: String, @Header("If-Match") etag: String, @Body body: ValidateAssignment): AssignmentValidationDto
    @PUT("api/v1/rosters/{r}/slots/{s}/assignment") suspend fun assign(@Path("r") roster: String, @Path("s") slot: String, @Header("If-Match") etag: String, @Header("Idempotency-Key") key: String, @Body body: AssignInput): Response<DraftRoster>
    @DELETE("api/v1/rosters/{r}/slots/{s}/assignment") suspend fun unassign(@Path("r") roster: String, @Path("s") slot: String, @Header("If-Match") etag: String): Response<Unit>
    @GET("api/v1/rosters/{r}/generation-precheck") suspend fun precheck(@Path("r") roster: String): GenerationPrecheckDto
    @GET("api/v1/rosters/{r}/confirmation-check") suspend fun confirmationCheck(@Path("r") roster: String): ConfirmationCheckDto
    /** The month's preferred days off, decided from the draft screen (admin). */
    @GET("api/v1/wards/{w}/off-requests") suspend fun offRequests(@Path("w") ward: String, @Query("month") month: String): OffRequestList
    @POST("api/v1/wards/{w}/off-requests/{id}/confirm") suspend fun confirmOff(@Path("w") ward: String, @Path("id") id: String): OffRequest
    @POST("api/v1/wards/{w}/off-requests/{id}/reject") suspend fun rejectOff(@Path("w") ward: String, @Path("id") id: String): OffRequest
    /** A17: the draft's assignments that break a hard rule now, each with its own slot. */
    @GET("api/v1/rosters/{r}/changes") suspend fun changes(@Path("r") roster: String): DraftChangesDto
    /**
     * A17: with the month's roster already published, the new draft is a revision draft copied from it. Nurses keep
     * seeing the published roster until this draft is confirmed again.
     */
    @POST("api/v1/wards/{w}/rosters") suspend fun createRoster(@Path("w") ward: String, @Header("Idempotency-Key") key: String, @Body body: CreateRosterInput): Response<DraftRoster>
    /** Drops a draft (revision drafts only from this app). The published roster stays in force, untouched. */
    /** The draft's stated rest days (OF, SOF); the ETag is the roster revision. */
    @GET("api/v1/rosters/{r}/rest-days") suspend fun restDays(@Path("r") roster: String): Response<DraftRestDays>
    /** Replaces the list, atomically releasing explicitly named placements replaced by a rest day. Annual leave still blocks. */
    @PUT("api/v1/rosters/{r}/rest-days") suspend fun saveRestDays(@Path("r") roster: String, @Header("If-Match") etag: String, @Body body: DraftRestDaysInput): Response<DraftRestDays>
    /** Approved leave and half-days of the draft, shown as VY/반차 in the grid. Never carries a reason. */
    @GET("api/v1/rosters/{r}/absences") suspend fun absences(@Path("r") roster: String): DraftAbsences

    /** Puts OF on every undecided nurse-day of the draft (no shift, rest day or annual leave); answers the rest days. */
    @POST("api/v1/rosters/{r}/rest-days/fill-off") suspend fun fillOff(@Path("r") roster: String, @Header("If-Match") etag: String): Response<DraftRestDays>
    @DELETE("api/v1/rosters/{r}") suspend fun discard(@Path("r") roster: String, @Header("If-Match") etag: String): Response<Unit>
    @POST("api/v1/rosters/{r}/confirm") suspend fun confirm(@Path("r") roster: String, @Header("If-Match") etag: String, @Header("Idempotency-Key") key: String, @Body body: ConfirmInput): Response<RosterSummaryDto>
}

@Serializable data class StaffingDto(val required: Int, val assigned: Int, val unfilled: Int, val seniorUnfilled: Int? = null, val hardRuleViolations: Int = 0)
@Serializable data class RosterSummaryDto(val rosterId: String, val wardId: String, val month: String, val status: String, val revision: Int, val timeZone: String, val staffing: StaffingDto)
@Serializable data class RosterSummaries(val items: List<RosterSummaryDto>)
@Serializable data class SlotAssignmentDto(val nurseId: String, val displayName: String, val locked: Boolean)
@Serializable data class DraftSlot(
    val slotId: String, val date: String, val shiftTypeId: String, val shiftCode: String, val shiftKind: String,
    val startAt: String, val endAt: String, val teamId: String? = null, val seniorRequired: Boolean = false,
    val status: String, val assignment: SlotAssignmentDto? = null,
)
@Serializable data class DraftRoster(
    val rosterId: String, val wardId: String, val month: String, val status: String, val revision: Int, val timeZone: String,
    val staffing: StaffingDto, val slots: List<DraftSlot>, val needsRevalidation: Boolean = false,
)
@Serializable data class DraftNurse(val nurseId: String, val displayName: String, val eligible: Boolean, val reason: String)
@Serializable data class DraftEligibility(val demoMode: Boolean, val items: List<DraftNurse>)
@Serializable data class DraftTeam(val teamId: String, val name: String)
@Serializable data class DraftTeams(val items: List<DraftTeam>)
@Serializable data class RuleDiagnosticDto(val code: String, val severity: String, val message: String, val affectedDate: String? = null)
@Serializable data class AffectedAssignmentDto(val slotId: String, val date: String, val shiftCode: String, val nurseId: String, val displayName: String? = null, val violations: List<RuleDiagnosticDto>)
@Serializable data class DraftChangesDto(val rosterId: String, val revision: Int, val affectedAssignments: List<AffectedAssignmentDto> = emptyList())
@Serializable data class CreateRosterInput(val month: String)
@Serializable data class StartGeneration(val preserveLockedAssignments: Boolean)
@Serializable data class GenerationJobDto(
    val jobId: String, val rosterId: String, val status: String, val progressPercent: Int? = null, val sourceRosterRevision: Int,
    val resultRosterRevision: Int? = null, val staffing: StaffingDto? = null, val diagnostics: List<RuleDiagnosticDto> = emptyList(),
    val createdAt: String, val finishedAt: String? = null,
) { val terminal: Boolean get() = status in TERMINAL_JOB }
val TERMINAL_JOB = setOf("COMPLETED", "PARTIAL", "TIMED_OUT", "CANCELLED", "FAILED")
@Serializable data class ValidateAssignment(val slotId: String, val nurseId: String)
@Serializable data class AssignmentValidationDto(val allowed: Boolean, val hardViolations: List<RuleDiagnosticDto>, val softWarnings: List<RuleDiagnosticDto>, val rosterRevision: Int)
/** [moveFromSlotId]: the nurse's other slot that day, released in the same transaction (a refused move keeps it). */
@Serializable data class AssignInput(val nurseId: String, val locked: Boolean, val moveFromSlotId: String? = null, val clearRestDay: Boolean = false)
@Serializable data class ReadinessItemDto(val key: String, val status: String, val blocking: Boolean, val message: String, val missing: List<String> = emptyList())
@Serializable data class SeniorCoverageDto(
    val teamId: String, val teamName: String, val shiftKind: String? = null, val requiredSeniorSlots: Int, val availableSeniors: Int,
    val seniorShiftCapacity: Int, val requiredSeniorDays: Int, val shortage: Boolean, val reasons: List<String>, val firstShortDate: String? = null,
)
@Serializable data class GenerationPrecheckDto(val rosterId: String, val month: String, val revision: Int, val ready: Boolean, val items: List<ReadinessItemDto>, val maxShiftsPerNurse: Int, val seniorCoverage: List<SeniorCoverageDto>)
@Serializable data class UnfilledItemDto(val slotId: String, val date: String, val shiftTypeId: String, val shiftCode: String, val teamId: String? = null, val reason: String, val message: String)
@Serializable data class UnfilledGroupDto(val count: Int, val items: List<UnfilledItemDto>)
@Serializable data class HourShortfallDto(val nurseId: String, val displayName: String, val targetMinutes: Int, val creditMinutes: Int, val shortfallMinutes: Int, val reason: String, val message: String)
@Serializable data class HourShortfallGroupDto(val count: Int, val totalShortfallMinutes: Int, val items: List<HourShortfallDto>)
@Serializable data class ConfirmationCheckDto(
    val rosterId: String, val status: String, val revision: Int, val confirmable: Boolean, val blockingViolations: List<RuleDiagnosticDto>,
    val generalUnfilled: UnfilledGroupDto, val seniorUnfilled: UnfilledGroupDto, val hourShortfalls: HourShortfallGroupDto,
)
@Serializable data class HourAck(val nurseId: String, val shortfallMinutes: Int)
@Serializable data class ConfirmAcks(val generalUnfilledSlotIds: List<String>, val seniorUnfilledSlotIds: List<String>, val hourShortfalls: List<HourAck>)
@Serializable data class ConfirmInput(val acknowledgements: ConfirmAcks)

/** Problem body fields beyond the stable code that the draft screens show: rule diagnostics only, never free text. */
@Serializable data class DraftProblemDto(val code: String? = null, val ruleViolations: List<RuleDiagnosticDto> = emptyList(), val currentRevision: Int? = null)

/** A draft API failure: HTTP status (0 when transport or response shape failed), stable code and the server's rule diagnostics. */
class DraftException(val status: Int, val code: String?, val violations: List<RuleDiagnosticDto> = emptyList()) : Exception(code ?: "HTTP_$status") {
    /** The request may have reached the server: network, 5xx or an unreadable answer. */
    val uncertain: Boolean get() = status == 0 || status >= 500
    val denied: Boolean get() = status == 401 || status == 403 || code in setOf("WARD_NOT_FOUND", "USER_NOT_FOUND")
}

/** Like [apiCall], but keeps `ruleViolations` and `currentRevision` from the problem body. */
suspend fun <T> draftCall(block: suspend () -> T): T = try {
    block()
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: DraftException) {
    throw e
} catch (e: retrofit2.HttpException) {
    val problem = e.response()?.errorBody()?.string()?.let { body -> runCatching { ApiJson.json.decodeFromString(DraftProblemDto.serializer(), body) }.getOrNull() }
    throw DraftException(e.code(), problem?.code, problem?.ruleViolations.orEmpty())
} catch (e: ApiException) {
    throw DraftException(e.status, e.code)
} catch (_: java.io.IOException) {
    throw DraftException(0, "NETWORK")
} catch (_: kotlinx.serialization.SerializationException) {
    throw DraftException(0, "INVALID_RESPONSE")
} catch (_: IllegalArgumentException) {
    throw DraftException(0, "INVALID_RESPONSE")
}

/** Reads a tagged roster response; a missing or malformed ETag counts as an unreadable answer. */
@Serializable data class DraftRestDay(val nurseId: String, val date: String, val kind: String, val suggested: Boolean = false)
@Serializable data class DraftRestDays(val items: List<DraftRestDay>)
@Serializable data class DraftRestInput(val nurseId: String, val date: String, val kind: String)
@Serializable data class DraftRestDaysInput(val items: List<DraftRestInput>, val unassignSlotIds: List<String> = emptyList())
@Serializable data class DraftAbsence(val absenceId: String, val nurseId: String, val kind: String, val startsAt: String, val endsAt: String)
@Serializable data class DraftAbsences(val items: List<DraftAbsence>)

fun <T> Response<T>.taggedBody(): Pair<T, String> {
    if (!isSuccessful) throw retrofit2.HttpException(this)
    val value = body() ?: throw DraftException(0, "INVALID_RESPONSE")
    return value to etagOrThrow()
}
fun Response<*>.etagOrThrow(): String {
    if (!isSuccessful) throw retrofit2.HttpException(this)
    val tag = headers()["ETag"] ?: throw DraftException(0, "INVALID_RESPONSE")
    if (!Regex("\"[^\"\\r\\n]+\"").matches(tag)) throw DraftException(0, "INVALID_RESPONSE")
    return tag
}
