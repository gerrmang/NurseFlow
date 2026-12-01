package com.nurseflow.app.feature.ward

import androidx.lifecycle.ViewModel
import com.nurseflow.app.core.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*
import retrofit2.HttpException
import retrofit2.Response

val policyTitles = mapOf("rules" to "근무 규칙", "night" to "Night 전담 · SOF", "career" to "경력 기준 · 직급", "support" to "팀 간 지원 허용", "eligibility" to "편성 대상")
private val policyPaths = mapOf("rules" to "consecutive-work-policy", "night" to "night-policy", "career" to "career-policy", "support" to "support-allowances", "eligibility" to "roster-eligibility")
data class PolicyMutation(val title: String, val path: String, val body: JsonObject, val method: String = "PUT", val etag: String? = null, val key: String? = null)
data class WardPolicyState(
    val loading: Boolean = true, val busy: Boolean = false, val denied: Boolean = false, val uncertain: Boolean = false,
    val error: String? = null, val notice: String? = null, val version: Int = 0,
    val value: JsonObject? = null, val etag: String? = null, val records: List<JsonObject> = emptyList(),
    val staff: List<AdminStaff> = emptyList(), val teams: List<AdminTeam> = emptyList(), val shifts: List<ScheduleShift> = emptyList(),
) { val editable get() = !loading && !busy && !denied && !uncertain && value != null }

class WardPolicyViewModel(
    private val api: WardPolicyApi, private val memberships: NurseFlowApi,
    private val staffApi: StaffAdminApi, private val scheduleApi: ScheduleSettingsApi,
    val wardId: String, val kind: String, private val sessionValid: () -> Boolean,
    private val onSessionInvalid: () -> Unit,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private val mutable = MutableStateFlow(WardPolicyState())
    val state = mutable.asStateFlow()
    private var active = false
    private var ticket = 0
    private var read: Job? = null
    private var pending: PolicyMutation? = null
    private val base = "api/v1/wards/${java.net.URLEncoder.encode(wardId, "UTF-8").replace("+", "%20")}/"
    val canRecover get() = pending != null && mutable.value.uncertain
    init { require(kind in policyPaths) }
    fun activate() { active = true; if (!mutable.value.busy) reload() }
    fun deactivate() { active = false; ++ticket; read?.cancel() }
    private fun body(response: Response<JsonObject>): JsonObject {
        if (!response.isSuccessful) throw HttpException(response)
        return response.body() ?: throw ApiException(0, "INVALID_RESPONSE", "응답을 확인하지 못했어요.")
    }
    private suspend fun readObject(path: String) = apiCall { body(api.read(base + path)) }
    private suspend fun admin() {
        if (!sessionValid()) throw ApiException(401, "SESSION_CHANGED", "로그인 상태가 바뀌었어요.")
        if (apiCall { memberships.wards() }.items.none { it.wardId == wardId && it.isAdmin }) throw ApiException(403, "WARD_ADMIN_REQUIRED", "관리자만 볼 수 있어요.")
    }
    fun reload() = load()
    private fun load(notice: String? = null) {
        if (!active || !sessionValid() || mutable.value.busy) return
        read?.cancel()
        val mine = ++ticket
        mutable.value = WardPolicyState(version = mutable.value.version, notice = notice)
        read = scope.launch {
            try {
                admin()
                if (!active || mine != ticket || !sessionValid()) return@launch
                val path = policyPaths.getValue(kind) + if (kind == "support") "?includeRevoked=true" else ""
                val response = apiCall { api.read(base + path) }
                val value = apiCall { body(response) }
                val etag = if (kind in listOf("rules", "night", "eligibility")) {
                    val revision = value.intField("policyRevision")
                    val tag = response.headers()["ETag"]
                    if (revision == null || revision < 0 || tag != "\"policy-$revision\"") throw ApiException(0, "INVALID_RESPONSE", "설정 버전을 확인하지 못했어요.")
                    tag
                } else null
                val staff = if (kind in listOf("night", "career", "support")) apiCall { staffApi.staff(wardId) }.items else emptyList()
                val teams = if (kind in listOf("night", "career", "support")) apiCall { staffApi.teams(wardId) }.items else emptyList()
                val records = when (kind) { "support" -> value.objectList("items"); "night" -> readObject("night-dedicated-terms?includeCancelled=true").objectList("items"); else -> emptyList() }
                if (kind == "support" && records.any { row -> listOf("allowanceId", "nurseId", "teamId", "startDate", "endDate").any { row.textField(it).isBlank() } || row.textField("status") !in listOf("ACTIVE", "REVOKED") || (row["shiftTypeIds"] as? JsonArray)?.all { it is JsonPrimitive && it.isString } != true }) throw ApiException(0, "INVALID_RESPONSE", "지원 허용 응답을 확인하지 못했어요.")
                if (kind == "night" && records.any { row -> listOf("termId", "nurseId", "startMonth", "endMonth", "plannedEndMonth").any { row.textField(it).isBlank() } || row.textField("status") !in listOf("ACTIVE", "SHORTENED", "CANCELLED") }) throw ApiException(0, "INVALID_RESPONSE", "전담 기간 응답을 확인하지 못했어요.")
                val shifts = if (kind == "support") {
                    val r = apiCall { scheduleApi.shifts(wardId) }
                    if (!r.isSuccessful) throw HttpException(r)
                    r.body()?.items?.filter { it.active } ?: throw ApiException(0, "INVALID_RESPONSE", "근무 유형을 확인하지 못했어요.")
                } else emptyList()
                validate(value)
                if (active && mine == ticket && sessionValid()) {
                    pending = null
                    mutable.value = WardPolicyState(loading = false, value = value, etag = etag, staff = staff, teams = teams, records = records, shifts = shifts, version = mutable.value.version + 1, notice = notice)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (active && mine == ticket && sessionValid()) {
                    mutable.value = WardPolicyState(loading = false, denied = e is ApiException && (e.status == 401 || e.status == 403 || e.code == "WARD_NOT_FOUND"), error = e.userMessage(), version = mutable.value.version)
                    if (e is ApiException && e.status == 401) onSessionInvalid()
                }
            }
        }
    }
    private fun validate(value: JsonObject) {
        val valid = when (kind) {
            "rules" -> value.intField("maxConsecutiveWorkDays") in 1..31
            "night" -> listOf("sofNightThreshold" to 1..31, "sofDays" to 0..31, "dedicatedHeadcount" to 0..50, "dedicatedRotationMonths" to 1..12, "dedicatedMinNights" to 0..31).all { (k, range) -> value.intField(k) in range }
            "career" -> {
                val thresholds = value["stageThresholdMonths"] as? JsonArray
                val ranks = value["ranks"] as? JsonArray
                thresholds?.size == 4 && thresholds.all { it is JsonPrimitive && it.intOrNull in 1..600 } && thresholds.zipWithNext().all { (a, b) -> a.jsonPrimitive.int < b.jsonPrimitive.int } && ranks != null && ranks.size in 1..20 && ranks.all { it is JsonPrimitive && it.isString && it.content.trim().length in 1..30 } && ranks.distinct().size == ranks.size && value.boolField("isDefault") != null
            }
            "eligibility" -> value.boolField("demoMode") != null && value.objectList("items").all { it.boolField("eligible") != null && it.textField("nurseId").isNotBlank() }
            "support" -> value.objectList("items").all { it.textField("status") in listOf("ACTIVE", "REVOKED") }
            else -> false
        }
        if (!valid) throw ApiException(0, "INVALID_RESPONSE", "설정 응답을 확인하지 못했어요.")
    }
    fun recover() { pending?.let { save(it, true) } }
    fun save(input: PolicyMutation, recovery: Boolean = false) {
        val current = mutable.value
        if (!active || !sessionValid() || current.busy || current.denied || current.loading || (!current.editable && !recovery)) return
        pending = input
        mutable.value = current.copy(busy = true, error = null, notice = null)
        scope.launch {
            try {
                admin()
                if (!sessionValid()) return@launch
                val result = apiCall { body(if (input.method == "POST") api.create(base + input.path, input.key, input.body) else api.replace(base + input.path, input.etag, input.body)) }
                if (!sessionValid()) return@launch
                val notice = result.intField("flaggedDraftCount")?.let { "해제했어요. 초안 ${it}개에 재검증 표시를 달았어요." } ?: "저장했어요. 최신 설정을 확인해 주세요."
                mutable.value = mutable.value.copy(busy = false, value = null, notice = notice)
                pending = null
                if (active) load(notice)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (!sessionValid()) return@launch
                val ex = e as? ApiException
                val denied = ex?.status in listOf(401, 403) || ex?.code == "WARD_NOT_FOUND"
                val uncertain = ex == null || ex.status == 0 || ex.status >= 500 || ex.status in listOf(409, 412)
                if (ex?.status in listOf(409, 412)) pending = null
                mutable.value = mutable.value.copy(busy = false, denied = denied, uncertain = uncertain, value = if (denied) null else mutable.value.value,
                    error = e.userMessage(), notice = if (uncertain) "저장됐거나 다른 변경이 먼저 반영됐을 수 있어요. 최신 설정을 조회한 뒤 다시 확인해 주세요." else null)
                if (ex?.status == 401) onSessionInvalid()
            }
        }
    }
}
