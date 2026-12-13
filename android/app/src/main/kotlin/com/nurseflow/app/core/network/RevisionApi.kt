package com.nurseflow.app.core.network

import kotlinx.serialization.Serializable
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

interface RevisionApi {
    @GET("api/v1/wards/{wardId}/published-rosters/history")
    suspend fun history(@Path("wardId") wardId: String, @Query("month") month: String): RevisionHistoryDto
    @GET("api/v1/wards/{wardId}/published-rosters/mine/changes")
    suspend fun mine(@Path("wardId") wardId: String, @Query("month") month: String): PersonalChangesDto
    @GET("api/v1/wards/{wardId}/published-rosters/changes")
    suspend fun ward(@Path("wardId") wardId: String, @Query("month") month: String): WardChangesDto
}
@Serializable data class PublishedRevisionDto(val revision: Int, val publishedAt: String, val current: Boolean)
@Serializable data class RevisionHistoryDto(val wardId: String, val month: String, val items: List<PublishedRevisionDto>)
@Serializable data class PersonalChangeDto(val date: String, val before: List<PersonalAssignmentDto>, val after: List<PersonalAssignmentDto>)
@Serializable data class PersonalChangesDto(val wardId: String, val month: String, val timeZone: String, val revision: Int, val previousRevision: Int? = null, val changes: List<PersonalChangeDto>)
@Serializable data class ChangeAssigneeDto(val nurseId: String, val displayName: String? = null, val shiftCode: String, val startsAt: String, val endsAt: String)
@Serializable data class ShiftChangeDto(val date: String, val shiftTypeId: String, val shiftCode: String, val before: List<ChangeAssigneeDto>, val after: List<ChangeAssigneeDto>)
@Serializable data class WardChangesDto(val wardId: String, val month: String, val timeZone: String, val revision: Int, val previousRevision: Int? = null, val changedDates: List<String>, val changes: List<ShiftChangeDto>)
