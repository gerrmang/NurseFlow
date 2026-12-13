package com.nurseflow.app.feature.rules

import androidx.lifecycle.ViewModel
import com.nurseflow.app.core.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import retrofit2.HttpException
import retrofit2.Response
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** Label, unit and allowed range of each Night policy field (the OpenAPI NightPolicyInput ranges). */
val nightFields = listOf(
    Triple("SOF가 필요한 월 Night 횟수", "회", 1..31),
    Triple("기준 도달 시 같은 달 SOF 일수", "일", 0..31),
    Triple("Night 전담 인원", "명", 0..50),
    Triple("전담 순환 개월 수", "개월", 1..12),
    Triple("전담자 월 Night 최소 횟수", "회", 0..31),
)
val termStatusLabels = mapOf("ACTIVE" to "진행·예정", "SHORTENED" to "조기 종료", "CANCELLED" to "시작 전 취소")

fun parseNight(values: List<String>): NightPolicyInput? {
    if (values.size != nightFields.size) return null
    val n = values.mapIndexed { i, v -> v.trim().toIntOrNull()?.takeIf { it in nightFields[i].third } ?: return null }
    return NightPolicyInput(n[0], n[1], n[2], n[3], n[4])
}
fun parseLimit(value: String): Int? = value.trim().toIntOrNull()?.takeIf { it in 1..31 }
fun validMonth(value: String) = Regex("\\d{4}-(0[1-9]|1[0-2])").matches(value)
fun validDate(value: String) = Regex("\\d{4}-\\d{2}-\\d{2}").matches(value) && runCatching { LocalDate.parse(value) }.isSuccess
fun moveMonth(month: String, by: Long): String = YearMonth.parse(month).plusMonths(by).toString()

data class RuleState(
    val loading: Boolean = false, val busy: Boolean = false, val stale: Boolean = true, val forbidden: Boolean = false,
    val notice: String? = null, val error: Boolean = false,
    val night: NightPolicy? = null, val nightTag: String = "", val nightForm: List<String> = emptyList(), val nightDirty: Boolean = false,
    val limit: ConsecutivePolicy? = null, val limitTag: String = "", val limitForm: String = "", val limitDirty: Boolean = false,
    val terms: List<NightTerm> = emptyList(), val includeCancelled: Boolean = false,
    val allowances: List<SupportAllowance> = emptyList(),
    val nurses: List<RuleNurse> = emptyList(), val staff: List<AdminStaff> = emptyList(), val teams: List<AdminTeam> = emptyList(),
) {
    val loaded get() = night != null && limit != null
    /** Writes need a fresh server state: no other write running and nothing unconfirmed since the last read. */
    val editable get() = loaded && !loading && !busy && !stale && !forbidden
    fun nurseName(id: String) = nurses.firstOrNull { it.nurseId == id }?.displayName ?: staff.firstOrNull { it.nurseId == id }?.displayName ?: "간호사"
    fun teamName(id: String) = teams.firstOrNull { it.teamId == id }?.name ?: "팀"
    /** Nurses with a dedicated term covering [month], as the generator counts them. */
    fun dedicatedIn(month: String) = terms.filter { it.status != "CANCELLED" && it.startMonth <= month && month <= it.endMonth }.map { it.nurseId }.toSet()
    fun allowancesIn(month: String) = allowances.filter { it.status == "ACTIVE" && it.startDate <= "$month-31" && it.endDate >= "$month-01" }
}

/**
 * Admin rule settings (web: Night 정책·전담 설정, 근무 규칙·지원근무). The server validates every value and applies the rules
 * to the next auto-assignment and every manual placement; this model only keeps drafts and refuses writes on stale data.
 */
class RuleSettingsViewModel(
    private val api: RuleSettingsApi, private val wardId: String,
    private val memberships: suspend () -> List<MembershipDto>,
    private val sessionValid: () -> Boolean = { true }, private val onSessionInvalid: () -> Unit = {},
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val newKey: () -> String = { UUID.randomUUID().toString() },
) : ViewModel(scope) {
    private val mutable = MutableStateFlow(RuleState())
    val state = mutable.asStateFlow()
    private var active = false
    private var epoch = 0
    private var job: Job? = null
    /** One key per allowance input, so a resend after a lost response cannot create a second allowance. */
    private var allowanceKey: Pair<SupportAllowanceInput, String>? = null

    fun activate() { if (!active) { active = true; reload() } }
    fun deactivate() { active = false; epoch++; job?.cancel(); mutable.value = RuleState() }
    private fun current(e: Int) = active && epoch == e && sessionValid()
    private fun invalid(): Nothing = throw ApiException(0, "INVALID_RESPONSE", "서버 응답을 확인하지 못했어요.")
    private fun <T> tagged(r: Response<T>): Pair<T, String> {
        if (!r.isSuccessful) throw HttpException(r)
        val value = r.body() ?: invalid()
        val tag = r.headers()["ETag"] ?: invalid()
        if (!Regex("\"[^\"\\r\\n]+\"").matches(tag)) invalid()
        return value to tag
    }
    private suspend fun admin(e: Int) {
        if (!current(e)) throw CancellationException()
        val wards = apiCall { memberships() }
        if (!current(e)) throw CancellationException()
        if (wards.none { it.wardId == wardId && it.isAdmin }) throw ApiException(403, "FORBIDDEN", "관리 권한이 없어요.")
    }
    private fun checkTerm(t: NightTerm) {
        if (!validMonth(t.startMonth) || !validMonth(t.endMonth) || !validMonth(t.plannedEndMonth) || t.status !in termStatusLabels) invalid()
    }
    private fun fail(ex: Exception, write: Boolean) {
        val p = ex as? ApiException
        if (p?.status in listOf(401, 403) || p?.code in listOf("WARD_NOT_FOUND", "USER_NOT_FOUND")) {
            mutable.value = RuleState(forbidden = true, notice = "관리 권한 또는 세션이 변경됐어요.", error = true)
            if (p?.status == 401 || p?.code == "USER_NOT_FOUND") onSessionInvalid()
            return
        }
        val conflict = p?.status == 412 || p?.code == "STALE_POLICY_REVISION"
        val uncertain = write && (p == null || p.status == 0 || p.status >= 500)
        val notice = when {
            conflict -> "다른 화면에서 규칙이 바뀌었어요. 입력은 보관했어요. 최신 설정을 조회한 뒤 다시 저장해 주세요."
            uncertain -> "저장 결과가 불확실해요. 최신 설정을 조회해 반영됐는지 확인해 주세요."
            p?.code == "NIGHT_DEDICATED_TERM_OVERLAP" -> "같은 간호사의 전담 기간과 겹쳐요. 기존 기간을 먼저 조정해 주세요."
            p?.code == "INVALID_NIGHT_DEDICATED_TERM" -> "전담 기간은 1~12개월이고, 종료 월은 앞당기기만 할 수 있어요."
            p?.code == "INVALID_NIGHT_POLICY" -> "Night 정책 값이 허용 범위를 벗어났어요."
            p?.code == "INVALID_SUPPORT_ALLOWANCE" -> "지원 기간은 366일 이내, 지원 팀은 간호사의 소속 팀이 아니어야 해요."
            p?.code in listOf("NIGHT_DEDICATED_TERM_NOT_FOUND", "SUPPORT_ALLOWANCE_NOT_FOUND") -> "이미 바뀐 기록이에요. 최신 설정을 조회해 주세요."
            write -> "저장하지 못했어요. 입력을 확인해 주세요."
            else -> "설정을 불러오지 못했어요. 연결을 확인하고 다시 조회해 주세요."
        }
        val stale = state.value.stale || conflict || uncertain || p?.status == 404
        mutable.value = state.value.copy(stale = stale, notice = notice, error = true)
    }

    /** Reads everything; a draft form is kept only when [keepNight]/[keepLimit] says so. */
    private suspend fun load(e: Int, keepNight: Boolean, keepLimit: Boolean, includeCancelled: Boolean): Boolean {
        mutable.value = state.value.copy(loading = true, stale = true)
        return try {
            admin(e)
            val (night, nightTag) = apiCall { tagged(api.nightPolicy(wardId)) }
            if (parseNight(night.input().values().map(Int::toString)) == null || night.policyRevision < 0) invalid()
            val (limit, limitTag) = apiCall { tagged(api.consecutive(wardId)) }
            if (parseLimit(limit.maxConsecutiveWorkDays.toString()) == null) invalid()
            val terms = apiCall { api.terms(wardId, includeCancelled) }.items.onEach(::checkTerm)
            val allowances = apiCall { api.allowances(wardId) }.items
            if (allowances.any { !validDate(it.startDate) || !validDate(it.endDate) }) invalid()
            val nurses = apiCall { api.eligibility(wardId) }.items
            val staff = apiCall { api.staff(wardId) }.items
            val teams = apiCall { api.teams(wardId) }.items
            if (!current(e)) return false
            val s = state.value
            mutable.value = s.copy(
                loading = false, stale = false, forbidden = false, includeCancelled = includeCancelled,
                night = night, nightTag = nightTag, limit = limit, limitTag = limitTag,
                nightForm = if (keepNight && s.nightDirty) s.nightForm else night.input().values().map(Int::toString), nightDirty = keepNight && s.nightDirty,
                limitForm = if (keepLimit && s.limitDirty) s.limitForm else limit.maxConsecutiveWorkDays.toString(), limitDirty = keepLimit && s.limitDirty,
                terms = terms, allowances = allowances, nurses = nurses, staff = staff, teams = teams,
            )
            true
        } catch (ex: CancellationException) { throw ex }
        catch (ex: Exception) { if (current(e)) { fail(ex, write = false); mutable.value = state.value.copy(loading = false) }; false }
    }

    /** Reads the latest settings. Unsaved form values are dropped unless [keepDrafts]. */
    fun reload(keepDrafts: Boolean = false, includeCancelled: Boolean = state.value.includeCancelled) {
        if (!active || !sessionValid() || state.value.busy) return
        job?.cancel(); val e = ++epoch
        mutable.value = state.value.copy(notice = null, error = false)
        job = scope.launch { load(e, keepDrafts, keepDrafts, includeCancelled) }
    }
    fun setIncludeCancelled(value: Boolean) = reload(keepDrafts = true, includeCancelled = value)

    fun editNight(index: Int, value: String) {
        if (!state.value.editable || index !in nightFields.indices || value.length > 3) return
        mutable.value = state.value.copy(nightForm = state.value.nightForm.mapIndexed { i, v -> if (i == index) value else v }, nightDirty = true)
    }
    fun editLimit(value: String) { if (state.value.editable && value.length <= 3) mutable.value = state.value.copy(limitForm = value, limitDirty = true) }

    /** Runs one write; afterwards everything is read again, keeping the other unsaved form. */
    private fun write(saved: String, keepNight: Boolean, keepLimit: Boolean, onDone: (Boolean) -> Unit = {}, block: suspend () -> Unit) {
        if (!active || !sessionValid() || !state.value.editable) return
        val e = ++epoch
        mutable.value = state.value.copy(busy = true, notice = null, error = false)
        job = scope.launch {
            var ok = false
            try {
                admin(e)
                apiCall { block() }
                ok = true
                if (current(e) && load(e, keepNight, keepLimit, state.value.includeCancelled))
                    mutable.value = state.value.copy(notice = "$saved 다음 자동배치와 직접 배치부터 서버가 적용해요. 이미 배치한 초안은 다시 자동배치해야 바뀌어요.", error = false)
            } catch (ex: CancellationException) { throw ex }
            catch (ex: Exception) { if (current(e)) fail(ex, write = !ok) }
            finally { if (current(e)) { mutable.value = state.value.copy(busy = false); onDone(ok) } }
        }
    }

    fun saveNight() {
        val s = state.value
        val input = parseNight(s.nightForm) ?: return
        if (!s.nightDirty) return
        write("Night 정책을 저장했어요.", keepNight = false, keepLimit = true) { tagged(api.saveNightPolicy(wardId, s.nightTag, input)) }
    }
    fun saveLimit() {
        val s = state.value
        val value = parseLimit(s.limitForm) ?: return
        if (!s.limitDirty) return
        write("연속근무 규칙을 저장했어요.", keepNight = true, keepLimit = false) { tagged(api.saveConsecutive(wardId, s.limitTag, ConsecutivePolicyInput(value))) }
    }

    /** The end month an empty end field stands for: the policy's rotation length. */
    fun defaultEnd(start: String): String? = state.value.night?.let { if (validMonth(start)) moveMonth(start, it.dedicatedRotationMonths - 1L) else null }

    fun createTerm(nurseId: String, start: String, end: String?, onDone: (Boolean) -> Unit = {}) {
        if (!validMonth(start) || end != null && (!validMonth(end) || end < start)) return
        val s = state.value
        if (s.nurses.none { it.nurseId == nurseId && it.eligible }) return
        // The shown default period is what gets saved, even if the rotation changes in between.
        val last = end ?: defaultEnd(start) ?: return
        write("전담 기간을 지정했어요.", keepNight = true, keepLimit = true, onDone) { checkTerm(api.createTerm(wardId, NightTermInput(nurseId, start, last))) }
    }
    /** [lastMonth] before the start cancels a term that has not begun. */
    fun endTerm(term: NightTerm, lastMonth: String, onDone: (Boolean) -> Unit = {}) {
        if (!validMonth(lastMonth) || lastMonth >= term.endMonth || lastMonth < moveMonth(term.startMonth, -1)) return
        val saved = if (lastMonth < term.startMonth) "시작 전 전담을 취소했어요." else "전담 종료 월을 $lastMonth(으)로 앞당겼어요."
        write(saved, keepNight = true, keepLimit = true, onDone) { checkTerm(api.endTerm(wardId, term.termId, NightTermEnd(lastMonth))) }
    }

    fun createAllowance(nurseId: String, teamId: String, start: String, end: String, onDone: (Boolean) -> Unit = {}) {
        val s = state.value
        if (!validDate(start) || !validDate(end) || end < start) return
        val nurse = s.staff.firstOrNull { it.nurseId == nurseId && it.active } ?: return
        if (s.teams.none { it.teamId == teamId } || nurse.team?.teamId == teamId) return
        val input = SupportAllowanceInput(nurseId, teamId, start, end)
        val key = allowanceKey?.takeIf { it.first == input }?.second ?: newKey().also { allowanceKey = input to it }
        write("지원 허용을 저장했어요.", keepNight = true, keepLimit = true, { if (it) allowanceKey = null; onDone(it) }) { api.createAllowance(wardId, key, input) }
    }
    fun revokeAllowance(id: String, onDone: (Boolean) -> Unit = {}) {
        if (state.value.allowances.none { it.allowanceId == id && it.status == "ACTIVE" }) return
        write("지원 허용을 철회했어요.", keepNight = true, keepLimit = true, onDone) { api.revokeAllowance(wardId, id) }
    }
}
