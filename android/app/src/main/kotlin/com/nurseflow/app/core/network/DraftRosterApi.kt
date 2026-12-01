package com.nurseflow.app.core.network

import kotlinx.serialization.json.JsonObject
import retrofit2.Response
import retrofit2.http.*

/** Administrator endpoints. Each instance is bound to one authenticated session and never retries writes. */
interface DraftRosterApi {
    @GET suspend fun read(@Url path: String): Response<JsonObject>
    @POST suspend fun post(@Url path: String, @Header("If-Match") tag: String?, @Header("Idempotency-Key") key: String, @Body input: JsonObject): Response<JsonObject>
    @PUT suspend fun put(@Url path: String, @Header("If-Match") tag: String, @Header("Idempotency-Key") key: String, @Body input: JsonObject): Response<JsonObject>
    @DELETE suspend fun remove(@Url path: String, @Header("If-Match") tag: String): Response<Unit>
    @POST suspend fun cancel(@Url path: String, @Header("Idempotency-Key") key: String): Response<JsonObject>
}
