package com.nurseflow.app.core.network

import kotlinx.serialization.json.*

fun JsonObject.textField(name: String): String = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()
fun JsonObject.intField(name: String): Int? = (get(name) as? JsonPrimitive)?.intOrNull
fun JsonObject.boolField(name: String): Boolean? = (get(name) as? JsonPrimitive)?.booleanOrNull
fun JsonObject.objectList(name: String): List<JsonObject> = (get(name) as? JsonArray)?.map { it as? JsonObject ?: throw ApiException(0, "INVALID_RESPONSE", "응답을 확인하지 못했어요.") }
    ?: throw ApiException(0, "INVALID_RESPONSE", "응답을 확인하지 못했어요.")
