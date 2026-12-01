package com.nurseflow.app.feature.ward

import com.nurseflow.app.core.network.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.Headers
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import java.io.IOException
import java.lang.reflect.Proxy

class WardPolicyViewModelTest {
    private class Policy : WardPolicyApi {
        var revision = 1
        var days = 5
        var reads = 0
        var writes = 0
        var lost = false
        var lastTag: String? = null
        private fun value() = buildJsonObject { put("maxConsecutiveWorkDays", days); put("policyRevision", revision) }
        override suspend fun read(path: String): Response<JsonObject> {
            reads++
            return Response.success(value(), Headers.headersOf("ETag", "\"policy-$revision\""))
        }
        override suspend fun replace(path: String, tag: String?, body: JsonObject): Response<JsonObject> {
            writes++; lastTag = tag
            days = body.intField("maxConsecutiveWorkDays")!!; revision++
            if (lost) throw IOException("response lost")
            return read(path)
        }
        override suspend fun create(path: String, key: String?, body: JsonObject) = error("unexpected create")
    }
    private var admin = true
    private var valid = true
    private val memberships = object : NurseFlowApi {
        override suspend fun me() = error("unused")
        override suspend fun wards() = Items(listOf(MembershipDto("virtual-ward", "가상 병동", listOf(if (admin) "WARD_ADMIN" else "WARD_MEMBER"), true)))
        override suspend fun publishedWard(wardId: String, month: String) = error("unused")
        override suspend fun publishedMine(wardId: String, month: String) = error("unused")
    }
    private inline fun <reified T> unused(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ -> error("unexpected administrator endpoint") } as T
    private fun model(api: Policy) = WardPolicyViewModel(api, memberships, unused<StaffAdminApi>(), unused<ScheduleSettingsApi>(), "virtual-ward", "rules", { valid }, {}, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
    private fun change() = PolicyMutation("규칙 변경", "consecutive-work-policy", buildJsonObject { put("maxConsecutiveWorkDays", 4) }, etag = "\"policy-1\"")

    @Test fun nurseCannotReadAdministratorPolicy() {
        admin = false
        val api = Policy(); val model = model(api); model.activate()
        assertTrue(model.state.value.denied)
        assertEquals(0, api.reads)
    }
    @Test fun savingUsesLoadedRevisionAndReloadsServerValue() {
        val api = Policy(); val model = model(api); model.activate(); model.save(change())
        assertEquals("\"policy-1\"", api.lastTag)
        assertEquals(4, model.state.value.value?.intField("maxConsecutiveWorkDays"))
        assertEquals("\"policy-2\"", model.state.value.etag)
    }
    @Test fun lostResponseLocksFurtherWritesUntilReadAndDoesNotReplay() {
        val api = Policy(); val model = model(api); model.activate(); api.lost = true
        model.save(change()); model.save(change())
        assertTrue(model.state.value.uncertain)
        assertEquals(1, api.writes)
        model.reload()
        assertFalse(model.state.value.uncertain)
        assertEquals(4, model.state.value.value?.intField("maxConsecutiveWorkDays"))
        assertEquals(1, api.writes)
    }
    @Test fun changedSessionCannotWritePolicy() {
        val api = Policy(); val model = model(api); model.activate(); valid = false
        model.save(change())
        assertEquals(0, api.writes)
    }
}
