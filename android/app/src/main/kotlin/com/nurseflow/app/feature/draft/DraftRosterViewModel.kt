package com.nurseflow.app.feature.draft

import androidx.lifecycle.ViewModel
import com.nurseflow.app.core.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import retrofit2.HttpException
import retrofit2.Response
import java.time.YearMonth
import java.util.UUID

data class DraftPending(val path: String, val input: JsonObject, val tag: String?, val key: String, val kind: String)
data class DraftCandidate(val nurse: JsonObject, val validation: JsonObject)
data class MobileDraftState(
    val month: YearMonth, val loading: Boolean = false, val busy: Boolean = false, val denied: Boolean = false, val stale: Boolean = true,
    val uncertain: Boolean = false, val conflict: Boolean = false, val notice: String? = null,
    val roster: JsonObject? = null, val tag: String? = null, val readiness: JsonObject? = null,
    val precheck: JsonObject? = null, val check: JsonObject? = null, val hours: JsonObject? = null, val night: JsonObject? = null,
    val staff: List<JsonObject> = emptyList(), val teams: List<JsonObject> = emptyList(),
    val job: JsonObject? = null, val selectedSlot: String? = null, val candidates: List<DraftCandidate>? = null,
    val candidatesLoading: Boolean = false, val ackSlots: Set<String> = emptySet(), val ackHours: Set<String> = emptySet(),
    val pending: DraftPending? = null, val published: JsonObject? = null, val failures: Set<String> = emptySet(),
) {
    val running get() = job?.textField("status") in listOf("QUEUED", "RUNNING")
    val editable get() = !stale && !loading && !busy && !denied && !uncertain && !conflict && !running && pending == null
    val slots get() = roster?.objectList("slots").orEmpty()
}

/** Administrator-only, session-owned editor. Server validation and revision are authoritative. */
class DraftRosterViewModel(
    private val api: DraftRosterApi, private val memberships: NurseFlowApi, val wardId: String,
    private val sessionValid: () -> Boolean, private val onSessionInvalid: () -> Unit,
    initialMonth: YearMonth = YearMonth.now().plusMonths(1),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val pollMillis: Long = 1500,
) : ViewModel(scope) {
    private val mutable = MutableStateFlow(MobileDraftState(initialMonth))
    val state = mutable.asStateFlow()
    private var active = false
    private var ticket = 0
    private var candidateTicket = 0
    private var readJob: Job? = null
    private var pollJob: Job? = null
    private val ward = "api/v1/wards/${encode(wardId)}"
    private fun rosterPath(id: String) = "api/v1/rosters/${encode(id)}"
    private fun jobPath(id: String) = "api/v1/generation-jobs/${encode(id)}"
    private fun valid(mine: Int) = active && sessionValid() && mine == ticket
    private fun invalid(): Nothing = throw ApiException(0, "INVALID_RESPONSE", "초안 응답을 확인하지 못했어요.")
    private fun body(r: Response<JsonObject>): JsonObject { if (!r.isSuccessful) throw HttpException(r); return r.body() ?: invalid() }
    private suspend fun get(path: String) = apiCall { body(api.read(path)) }
    private suspend fun admin() {
        if (!sessionValid()) throw ApiException(401, "SESSION_CHANGED", "로그인 상태가 바뀌었어요.")
        if (apiCall { memberships.wards() }.items.none { it.wardId == wardId && it.isAdmin }) throw ApiException(403, "WARD_ADMIN_REQUIRED", "병동 관리자만 편성할 수 있어요.")
    }
    private fun handleAccess(e: Exception): Boolean {
        val ex = e as? ApiException
        if (ex?.status !in listOf(401, 403) && ex?.code != "WARD_NOT_FOUND") return false
        ++ticket; ++candidateTicket; pollJob?.cancel()
        mutable.value = MobileDraftState(mutable.value.month, denied = true, notice = "병동 관리 권한이나 로그인 상태를 다시 확인해 주세요.")
        if (ex?.status == 401) onSessionInvalid()
        return true
    }
    fun activate() { if (!active) { active = true; reload() } }
    fun deactivate() { active = false; ++ticket; ++candidateTicket; readJob?.cancel(); pollJob?.cancel() }
    fun month(month: YearMonth) {
        if (!mutable.value.editable || month.year !in 1..9999) return
        pollJob?.cancel(); mutable.value = MobileDraftState(month); reload()
    }
    private fun validateRoster(value: JsonObject, tag: String?) {
        val id = value.textField("rosterId"); val revision = value.intField("revision") ?: invalid()
        if (id.isBlank() || value.textField("wardId") != wardId || value.textField("month") != mutable.value.month.toString() || value.textField("status") != "DRAFT" || revision < 1 || tag != "\"roster-$id-r$revision\"") invalid()
        val slots = value.objectList("slots")
        if (slots.map { it.textField("slotId") }.distinct().size != slots.size || slots.any { it.textField("slotId").isBlank() || !it.textField("date").startsWith("${mutable.value.month}-") || it.textField("shiftCode").isBlank() || it.textField("status") !in listOf("FILLED", "UNFILLED") || ((it["assignment"] is JsonObject) != (it.textField("status") == "FILLED")) }) invalid()
        if (slots.any { row -> runCatching { java.time.LocalDate.parse(row.textField("date")).let { YearMonth.from(it) == mutable.value.month } }.getOrDefault(false).not() || (row["assignment"] as? JsonObject)?.let { it.textField("nurseId").isBlank() || it.textField("displayName").isBlank() || it.boolField("locked") == null } == true }) invalid()
    }
    private fun diagnosis(value: JsonObject, id: String, revision: Int) {
        if (value.textField("rosterId") != id || value.intField("revision") != revision) invalid()
    }
    private fun validateCheck(value: JsonObject) {
        value.objectList("blockingViolations")
        if (value.boolField("confirmable") == null || value.textField("status") != "DRAFT") invalid()
        for (group in listOf("generalUnfilled", "seniorUnfilled", "hourShortfalls")) {
            val g = value[group] as? JsonObject ?: invalid()
            val rows = g.objectList("items")
            if (g.intField("count") != rows.size || rows.any { if (group == "hourShortfalls") it.textField("nurseId").isBlank() || (it.intField("shortfallMinutes") ?: 0) <= 0 else it.textField("slotId").isBlank() }) invalid()
        }
    }
    fun reload() {
        if (!active || !sessionValid() || mutable.value.busy) return
        readJob?.cancel(); ++candidateTicket
        val mine = ++ticket
        mutable.value = mutable.value.copy(loading = true, stale = true, roster = null, tag = null, candidates = null, check = null, ackSlots = emptySet(), ackHours = emptySet(), failures = emptySet())
        readJob = scope.launch {
            try {
                admin()
                if (!valid(mine)) return@launch
                val summaries = get("$ward/rosters?month=${mutable.value.month}").objectList("items")
                val draft = summaries.filter { it.textField("status") == "DRAFT" }
                if (draft.size > 1) invalid()
                val readiness = get("$ward/setup-readiness").also { it.objectList("items") }
                if (!valid(mine)) return@launch
                if (draft.isEmpty()) {
                    mutable.value = mutable.value.copy(loading = false, stale = false, roster = null, tag = null, readiness = readiness, precheck = null, check = null, hours = null, night = null, selectedSlot = null)
                    return@launch
                }
                val id = draft.single().textField("rosterId")
                val response = apiCall { api.read(rosterPath(id)) }
                val roster = apiCall { body(response) }; val tag = response.headers()["ETag"]
                validateRoster(roster, tag)
                val revision = roster.intField("revision")!!
                val eligibility = get("$ward/roster-eligibility").objectList("items").filter { it.boolField("eligible") == true }
                val teams = get("$ward/teams").objectList("items")
                val failures = mutableSetOf<String>()
                suspend fun optional(path: String, versioned: Boolean = true): JsonObject? = try {
                    get("${rosterPath(id)}/$path").also { if (versioned) diagnosis(it, id, revision); if (path == "confirmation-check") validateCheck(it) }
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    if (e is ApiException && (e.status in listOf(401, 403) || e.code == "WARD_NOT_FOUND")) throw e
                    failures.add(path); null
                }
                val precheck = optional("generation-precheck")
                val check = optional("confirmation-check")
                val hours = optional("hour-diagnostics")?.also { it.objectList("items") }
                val night = optional("night-diagnostics")?.also { it.objectList("items") }
                if (!valid(mine)) return@launch
                mutable.value = mutable.value.copy(loading = false, stale = false, roster = roster, tag = tag, readiness = readiness, precheck = precheck, check = check, hours = hours, night = night, staff = eligibility, teams = teams, failures = failures,
                    selectedSlot = mutable.value.selectedSlot?.takeIf { selected -> roster.objectList("slots").any { it.textField("slotId") == selected } })
                if (mutable.value.running) poll()
                else if (mutable.value.editable) mutable.value.selectedSlot?.let { selectSlot(it) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (valid(mine) && !handleAccess(e)) mutable.value = mutable.value.copy(loading = false, notice = e.userMessage()) }
        }
    }
    fun acknowledge() { if (active && sessionValid() && !mutable.value.stale && !mutable.value.denied && !mutable.value.loading && !mutable.value.busy && mutable.value.pending == null) mutable.value = mutable.value.copy(uncertain = false, conflict = false, notice = "최신 초안을 확인했어요.") }
    private fun pending(path: String, body: JsonObject, kind: String, tag: String? = mutable.value.tag) = DraftPending(path, body, tag, UUID.randomUUID().toString(), kind)
    fun createDraft() { if (mutable.value.roster == null && mutable.value.editable) send(pending("$ward/rosters", buildJsonObject { put("month", mutable.value.month.toString()) }, "create", null)) }
    fun start(preserve: Boolean) {
        val s = mutable.value; val id = s.roster?.textField("rosterId") ?: return
        if (!s.editable) return
        send(pending("${rosterPath(id)}/generation-jobs", buildJsonObject { put("preserveLockedAssignments", preserve) }, "generate"))
    }
    fun recover() { mutable.value.pending?.let { if (!mutable.value.busy && !mutable.value.denied) send(it) } }
    private fun send(request: DraftPending) {
        if (!active || !sessionValid() || mutable.value.busy) return
        ++ticket; ++candidateTicket; readJob?.cancel()
        mutable.value = mutable.value.copy(busy = true, pending = request, candidates = null, notice = null)
        scope.launch {
            try {
                admin()
                if (!sessionValid()) return@launch
                val response = apiCall { api.post(request.path, request.tag, request.key, request.input) }
                val value = apiCall { body(response) }
                if (!sessionValid()) return@launch
                when (request.kind) {
                    "generate" -> {
                        validateJob(value)
                        mutable.value = mutable.value.copy(busy = false, pending = null, uncertain = false, job = value, notice = "자동배치를 시작했어요. 초안은 아직 공개되지 않아요.")
                        if (active) { if (mutable.value.running) poll() else reload() }
                    }
                    "confirm" -> {
                        if (value.textField("status") != "PUBLISHED" || value.textField("wardId") != wardId || value.textField("month") != mutable.value.month.toString() || value.intField("revision") == null) invalid()
                        mutable.value = mutable.value.copy(busy = false, pending = null, uncertain = false, published = value, roster = null, check = null, tag = null, notice = "근무표를 확정해 간호사에게 공개했어요.")
                        if (active) reload()
                    }
                    else -> { mutable.value = mutable.value.copy(busy = false, pending = null, notice = "초안을 만들었어요."); if (active) reload() }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (!sessionValid() || handleAccess(e)) return@launch
                val ex = e as? ApiException
                val unknown = ex == null || ex.status == 0 || ex.status >= 500
                mutable.value = mutable.value.copy(busy = false, pending = if (unknown) request else null, uncertain = unknown, conflict = ex?.status in listOf(409, 412), notice = if (unknown) "처리됐을 수 있어요. 같은 요청으로 결과를 확인해 주세요." else "${e.userMessage()} 최신 초안과 확인 항목을 다시 조회해 주세요.")
                if (!unknown && active) reload()
            }
        }
    }
    private fun validateJob(value: JsonObject) {
        val expected = mutable.value.roster?.textField("rosterId") ?: mutable.value.pending?.takeIf { it.kind == "generate" }?.path?.substringBefore("/generation-jobs")?.substringAfterLast('/')?.let { java.net.URLDecoder.decode(it, "UTF-8") }
        if (value.textField("jobId").isBlank() || value.textField("rosterId") != expected || value.textField("status") !in listOf("QUEUED", "RUNNING", "COMPLETED", "PARTIAL", "TIMED_OUT", "CANCELLED", "FAILED")) invalid()
    }
    private fun poll() {
        pollJob?.cancel()
        if (!active || !sessionValid()) return
        pollJob = scope.launch {
            while (active && sessionValid() && mutable.value.running) {
                delay(pollMillis)
                if (mutable.value.loading) continue
                val id = mutable.value.job?.textField("jobId") ?: break
                try {
                    val value = get(jobPath(id)); validateJob(value)
                    if (!active || !sessionValid()) return@launch
                    mutable.value = mutable.value.copy(job = value)
                    if (!mutable.value.running) { mutable.value = mutable.value.copy(notice = "자동배치 ${jobLabels[value.textField("status")]}. 결과를 검토한 뒤 확정해 주세요."); reload(); return@launch }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { if (active && sessionValid() && !handleAccess(e)) mutable.value = mutable.value.copy(notice = "진행 상태를 확인하지 못했어요. 새로고침하면 이어서 확인해요."); return@launch }
            }
        }
    }
    fun cancelGeneration() {
        val id = mutable.value.job?.textField("jobId") ?: return
        if (!mutable.value.running || mutable.value.busy || !active) return
        mutate("자동배치 취소", allowRunning = true) { val result = apiCall { body(api.cancel("${jobPath(id)}/cancel", UUID.randomUUID().toString())) }; validateJob(result); mutable.value = mutable.value.copy(job = result) }
    }
    fun selectSlot(id: String?) {
        val s = mutable.value
        if (id == null) { ++candidateTicket; mutable.value = s.copy(selectedSlot = null, candidates = null, candidatesLoading = false); return }
        if (!s.editable || s.slots.none { it.textField("slotId") == id }) return
        val mine = ++candidateTicket; val readVersion = ticket
        mutable.value = s.copy(selectedSlot = id, candidates = null, candidatesLoading = true)
        scope.launch {
            try {
                admin()
                val rosterId = s.roster!!.textField("rosterId")
                val candidates = mutableListOf<DraftCandidate>()
                for (nurse in s.staff) {
                    if (!valid(readVersion) || mine != candidateTicket) return@launch
                    val validation = apiCall { body(api.post("${rosterPath(rosterId)}/assignments/validate", s.tag, UUID.randomUUID().toString(), buildJsonObject { put("slotId", id); put("nurseId", nurse.textField("nurseId")) })) }
                    if (validation.intField("rosterRevision") != s.roster.intField("revision") || validation.boolField("allowed") == null) invalid()
                    validation.objectList("hardViolations"); validation.objectList("softWarnings")
                    candidates.add(DraftCandidate(nurse, validation))
                }
                if (valid(readVersion) && mine == candidateTicket) mutable.value = mutable.value.copy(candidates = candidates, candidatesLoading = false)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (valid(readVersion) && mine == candidateTicket && !handleAccess(e)) mutable.value = mutable.value.copy(candidatesLoading = false, notice = "후보를 확인하지 못했어요. 최신 초안에서 칸을 다시 선택해 주세요.") }
        }
    }
    fun assign(nurseId: String, locked: Boolean = false) {
        val s = mutable.value; val slot = s.selectedSlot ?: return; val rosterId = s.roster?.textField("rosterId") ?: return
        if (s.candidates?.none { it.nurse.textField("nurseId") == nurseId && it.validation.boolField("allowed") == true } != false) return
        mutate("배치") { apiCall { body(api.put("${rosterPath(rosterId)}/slots/${encode(slot)}/assignment", s.tag!!, UUID.randomUUID().toString(), buildJsonObject { put("nurseId", nurseId); put("locked", locked) })) } }
    }
    fun unassign() {
        val s = mutable.value; val slot = s.slots.firstOrNull { it.textField("slotId") == s.selectedSlot } ?: return
        if (slot["assignment"] !is JsonObject) return
        mutate("배정 해제") { apiCall { val response = api.remove("${rosterPath(s.roster!!.textField("rosterId"))}/slots/${encode(slot.textField("slotId"))}/assignment", s.tag!!); if (!response.isSuccessful) throw HttpException(response); if (response.code() != 204) invalid() } }
    }
    fun toggleLock() {
        val s = mutable.value
        val slot = s.slots.firstOrNull { it.textField("slotId") == s.selectedSlot } ?: return
        val assignment = slot["assignment"] as? JsonObject ?: return
        val locked = assignment.boolField("locked") ?: return
        mutate(if (locked) "고정 해제" else "배정 고정") {
            apiCall { body(api.put("${rosterPath(s.roster!!.textField("rosterId"))}/slots/${encode(slot.textField("slotId"))}/assignment", s.tag!!, UUID.randomUUID().toString(), buildJsonObject { put("nurseId", assignment.textField("nurseId")); put("locked", !locked) })) }
        }
    }
    private fun mutate(label: String, allowRunning: Boolean = false, operation: suspend () -> Unit) {
        val s = mutable.value
        if (!active || !sessionValid() || (!s.editable && !(allowRunning && s.running && !s.busy && !s.loading && !s.uncertain && s.pending == null))) return
        ++ticket; ++candidateTicket; readJob?.cancel()
        mutable.value = s.copy(busy = true, notice = null, candidates = null)
        scope.launch {
            var notice = "$label 완료. 최신 초안을 확인해 주세요."
            try { admin(); if (!sessionValid()) return@launch; apiCall { operation() } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (!sessionValid() || handleAccess(e)) return@launch
                val ex = e as? ApiException
                val unknown = ex == null || ex.status == 0 || ex.status >= 500
                mutable.value = mutable.value.copy(uncertain = unknown, conflict = ex?.status in listOf(409, 412))
                notice = if (unknown) "$label 결과가 불명확해요. 다시 보내지 말고 최신 초안을 확인해 주세요." else "${e.userMessage()} 최신 초안을 확인해 주세요."
            }
            if (!sessionValid()) return@launch
            mutable.value = mutable.value.copy(busy = false, notice = notice)
            if (active) reload()
        }
    }
    fun toggleSlot(id: String) { if (mutable.value.editable) mutable.value = mutable.value.copy(ackSlots = mutable.value.ackSlots.let { if (id in it) it - id else it + id }) }
    fun toggleHour(id: String) { if (mutable.value.editable) mutable.value = mutable.value.copy(ackHours = mutable.value.ackHours.let { if (id in it) it - id else it + id }) }
    val confirmReady: Boolean get() {
        val s = mutable.value; val check = s.check ?: return false
        return s.editable && check.boolField("confirmable") == true && check.objectList("blockingViolations").isEmpty() && check.intField("revision") == s.roster?.intField("revision") &&
            listOf("generalUnfilled", "seniorUnfilled").all { group -> (check[group] as JsonObject).objectList("items").all { it.textField("slotId") in s.ackSlots } } &&
            (check["hourShortfalls"] as JsonObject).objectList("items").all { hourKey(it) in s.ackHours }
    }
    fun confirm() {
        if (!confirmReady) return
        val s = mutable.value; val check = s.check!!
        val ack = buildJsonObject {
            put("generalUnfilledSlotIds", JsonArray((check["generalUnfilled"] as JsonObject).objectList("items").map { JsonPrimitive(it.textField("slotId")) }))
            put("seniorUnfilledSlotIds", JsonArray((check["seniorUnfilled"] as JsonObject).objectList("items").map { JsonPrimitive(it.textField("slotId")) }))
            put("hourShortfalls", JsonArray((check["hourShortfalls"] as JsonObject).objectList("items").map { buildJsonObject { put("nurseId", it.textField("nurseId")); put("shortfallMinutes", it.intField("shortfallMinutes")!!) } }))
        }
        send(pending("${rosterPath(s.roster!!.textField("rosterId"))}/confirm", buildJsonObject { put("acknowledgements", ack) }, "confirm"))
    }
}

internal fun encode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")
fun hourKey(value: JsonObject) = "${value.textField("nurseId")}:${value.intField("shortfallMinutes")}" 
val jobLabels = mapOf("QUEUED" to "대기 중", "RUNNING" to "진행 중", "COMPLETED" to "완료", "PARTIAL" to "일부 미충원", "TIMED_OUT" to "제한 시간 도달", "CANCELLED" to "취소됨", "FAILED" to "실패")
