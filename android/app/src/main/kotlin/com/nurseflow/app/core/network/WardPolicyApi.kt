package com.nurseflow.app.core.network

import kotlinx.serialization.json.JsonObject
import retrofit2.Response
import retrofit2.http.*

/** URLs are constructed only from the fixed policy routes in WardPolicyViewModel. */
interface WardPolicyApi {
    @GET suspend fun read(@Url path: String): Response<JsonObject>
    @PUT suspend fun replace(@Url path: String, @Header("If-Match") tag: String?, @Body body: JsonObject): Response<JsonObject>
    @POST suspend fun create(@Url path: String, @Header("Idempotency-Key") key: String?, @Body body: JsonObject): Response<JsonObject>
}
