package com.nurseflow.app.core.network

import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.http.*

/** Ward rule settings the server enforces: Night policy and dedicated terms, consecutive work, team support allowances. */
interface RuleSettingsApi {
    @GET("api/v1/wards/{w}/night-policy") suspend fun nightPolicy(@Path("w") ward: String): Response<NightPolicy>
    @PUT("api/v1/wards/{w}/night-policy") suspend fun saveNightPolicy(@Path("w") ward: String, @Header("If-Match") tag: String, @Body input: NightPolicyInput): Response<NightPolicy>
    @GET("api/v1/wards/{w}/night-dedicated-terms") suspend fun terms(@Path("w") ward: String, @Query("includeCancelled") includeCancelled: Boolean): Items<NightTerm>
    /** Repeating the same nurse/start/end returns the existing term, so a retry cannot duplicate it. */
    @POST("api/v1/wards/{w}/night-dedicated-terms") suspend fun createTerm(@Path("w") ward: String, @Body input: NightTermInput): NightTerm
    /** Sending the current end month again returns the record unchanged. */
    @POST("api/v1/wards/{w}/night-dedicated-terms/{id}/end") suspend fun endTerm(@Path("w") ward: String, @Path("id") id: String, @Body input: NightTermEnd): NightTerm
    @GET("api/v1/wards/{w}/consecutive-work-policy") suspend fun consecutive(@Path("w") ward: String): Response<ConsecutivePolicy>
    @PUT("api/v1/wards/{w}/consecutive-work-policy") suspend fun saveConsecutive(@Path("w") ward: String, @Header("If-Match") tag: String, @Body input: ConsecutivePolicyInput): Response<ConsecutivePolicy>
    @GET("api/v1/wards/{w}/support-allowances") suspend fun allowances(@Path("w") ward: String): Items<SupportAllowance>
    @POST("api/v1/wards/{w}/support-allowances") suspend fun createAllowance(@Path("w") ward: String, @Header("Idempotency-Key") key: String, @Body input: SupportAllowanceInput): SupportAllowance
    @POST("api/v1/wards/{w}/support-allowances/{id}/revoke") suspend fun revokeAllowance(@Path("w") ward: String, @Path("id") id: String): SupportAllowanceRevocation
    @GET("api/v1/wards/{w}/roster-eligibility") suspend fun eligibility(@Path("w") ward: String): Items<RuleNurse>
    @GET("api/v1/wards/{w}/staff") suspend fun staff(@Path("w") ward: String): Items<AdminStaff>
    @GET("api/v1/wards/{w}/teams") suspend fun teams(@Path("w") ward: String): Items<AdminTeam>
}

@Serializable data class NightPolicy(
    val sofNightThreshold: Int, val sofDays: Int, val dedicatedHeadcount: Int,
    val dedicatedRotationMonths: Int, val dedicatedMinNights: Int, val policyRevision: Int,
) { fun input() = NightPolicyInput(sofNightThreshold, sofDays, dedicatedHeadcount, dedicatedRotationMonths, dedicatedMinNights) }
@Serializable data class NightPolicyInput(val sofNightThreshold: Int, val sofDays: Int, val dedicatedHeadcount: Int, val dedicatedRotationMonths: Int, val dedicatedMinNights: Int) {
    fun values() = listOf(sofNightThreshold, sofDays, dedicatedHeadcount, dedicatedRotationMonths, dedicatedMinNights)
}
@Serializable data class NightTerm(
    val termId: String, val nurseId: String, val startMonth: String, val plannedEndMonth: String, val endMonth: String,
    val status: String, val createdAt: String, val endedAt: String? = null,
)
@Serializable data class NightTermInput(val nurseId: String, val startMonth: String, val endMonth: String? = null)
@Serializable data class NightTermEnd(val lastMonth: String)
@Serializable data class ConsecutivePolicy(val maxConsecutiveWorkDays: Int, val policyRevision: Int)
@Serializable data class ConsecutivePolicyInput(val maxConsecutiveWorkDays: Int)
@Serializable data class SupportAllowance(
    val allowanceId: String, val nurseId: String, val teamId: String, val startDate: String, val endDate: String,
    val shiftTypeIds: List<String> = emptyList(), val status: String, val createdAt: String,
)
@Serializable data class SupportAllowanceInput(val nurseId: String, val teamId: String, val startDate: String, val endDate: String, val shiftTypeIds: List<String> = emptyList())
@Serializable data class RuleNurse(val nurseId: String, val displayName: String, val eligible: Boolean)
@Serializable data class SupportAllowanceRevocation(val allowance: SupportAllowance, val flaggedDraftCount: Int)
