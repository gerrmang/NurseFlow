package com.nurseflow.app.core.network

import kotlinx.serialization.Serializable
import retrofit2.http.*

/** Existing A5/A18/roster contracts; no additional fields are exposed to a nurse. */
interface WardOverviewApi {
    @GET("api/v1/wards/{w}/setup-readiness") suspend fun readiness(@Path("w") ward: String): SetupReadinessDto
    @GET("api/v1/wards/{w}/rosters") suspend fun rosters(@Path("w") ward: String, @Query("month") month: String): Items<HomeRosterDto>
    @GET("api/v1/wards/{w}/my-profile") suspend fun profile(@Path("w") ward: String): MyProfileDto
    @PUT("api/v1/wards/{w}/my-profile") suspend fun saveProfile(@Path("w") ward: String, @Body input: JoinMonthDto): MyProfileDto
}
@Serializable data class JoinMonthDto(val hospitalJoinedOn: String)
@Serializable data class MyProfileDto(val nurseId: String, val displayName: String, val active: Boolean, val linkedAccount: Boolean, val profile: AdminCareerProfile, val team: AdminTeam? = null)
@Serializable data class SetupReadinessDto(val ready: Boolean, val completedCount: Int, val totalCount: Int, val items: List<SetupItemDto>)
@Serializable data class SetupItemDto(val key: String, val status: String, val blocking: Boolean, val message: String)
@Serializable data class HomeStaffingDto(val required: Int, val assigned: Int, val unfilled: Int, val hardRuleViolations: Int)
@Serializable data class HomeRosterDto(val rosterId: String, val month: String, val status: String, val revision: Int, val staffing: HomeStaffingDto)
