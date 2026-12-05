package com.nurseflow.app.feature.draft

import androidx.lifecycle.ViewModel
import com.nurseflow.app.core.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.time.YearMonth
import java.util.UUID

data class Candidate(val nurseId: String, val displayName: String, val allowed: Boolean, val hard: List<RuleDiagnosticDto>, val soft: List<RuleDiagnosticDto>)
data class CandidateList(val slotId: String, val etag: String, val items: List<Candidate>)
/** A write whose result is unknown, resent unchanged (same key, If-Match and body) so the server replays the first result. */
data class PendingStart(val rosterId: String, val etag: String, val preserve: Boolean, val key: String)
data class PendingConfirm(val rosterId: String, val etag: String, val key: String, val body: ConfirmInput)
data class Published(val month: String, val revision: Int)
/** Why the last publish request itself was refused; earlier generation or save errors never land here. */
data class ConfirmFailure(val message: String, val violations: List<RuleDiagnosticDto>)

data class DraftReviewState(
    val month: String = YearMonth.now().plusMonths(1).toString(),
    val roster: DraftRoster? = null, val etag: String = "", val noDraft: Boolean = false,
    val nurses: List<DraftNurse> = emptyList(), val teams: Map<String, String> = emptyMap(), val demoMode: Boolean = false,
    val job: GenerationJobDto? = null, val pendingStart: PendingStart? = null,
    val selectedSlotId: String? = null, val candidates: CandidateList? = null, val candidatesLoading: Boolean = false,
    val precheck: GenerationPrecheckDto? = null, val check: ConfirmationCheckDto? = null, val checkFor: String? = null,
    /** Placed slots the server names as breaking a hard rule, for the loaded revision; null when not loaded. */
    val affected: List<AffectedAssignmentDto>? = null, val checkFailed: Boolean = false,
    /** The month's preferred days off; null when not loaded (guidance only, never blocks the draft). */
    val offRequests: List<OffRequest>? = null, val offBusy: String? = null, val offFailed: Boolean = false,
    val ackedSlots: Set<String> = emptySet(), val ackedHours: Set<String> = emptySet(),
    val pendingConfirm: PendingConfirm? = null, val published: Published? = null,
    val loading: Boolean = false, val busy: Boolean = false, val uncertain: Boolean = false, val conflict: Boolean = false,
    val forbidden: Boolean = false, val notice: String? = null, val error: Boolean = false, val violations: List<RuleDiagnosticDto> = emptyList(),
    val confirmFailure: ConfirmFailure? = null,
    /** The month's published roster in force: what nurses see while a revision draft is edited. */
    val publishedRoster: RosterSummaryDto? = null,
    /** That published roster's slots, read only to mark what the revision draft changed; null when not loaded. */
    val publishedSlots: List<DraftSlot>? = null,
    /** The date picked on the review calendar (YYYY-MM-DD in [month]); its slots and shortage reasons are shown. */
    val focusDay: String? = null,
    /** The draft's stated rest days and approved absences for the nurse × date grid; null when they could not be read. */
    val restDays: List<DraftRestDay>? = null, val absences: List<DraftAbsence>? = null,
    /** Actual staff membership, including a known null team; never inferred from support placements. */
    val nurseTeams: Map<String, String?>? = null,
) {
    /** The loaded draft was copied from the published roster: confirming it again publishes a new version. */
    val revising: Boolean get() = roster != null && publishedRoster != null
    /** Only a published roster this month: the admin may open a revision draft from it. */
    val canRevise: Boolean get() = roster == null && noDraft && publishedRoster != null && !forbidden
    val changedSlots: Set<String> get() = if (revising) changedFromPublished(roster, publishedSlots) else emptySet()
    val running: Boolean get() = job != null && !job.terminal
    /**
     * Editing waits for any unknown result, conflict acknowledgement or running generation, and for a preferred day off
     * decision until the draft has been read again with it.
     */
    val locked: Boolean get() = loading || busy || uncertain || conflict || forbidden || pendingStart != null || pendingConfirm != null || running || offBusy != null
    val selectedSlot: DraftSlot? get() = roster?.slots?.firstOrNull { it.slotId == selectedSlotId }
    /** Every listed item is acknowledged and the server reported no blocking violation for this revision. */
    val confirmReady: Boolean get() {
        val c = check ?: return false
        if (checkFor != etag || !c.confirmable || c.status != "DRAFT" || c.blockingViolations.isNotEmpty()) return false
        return slotAckIds(c).all { it in ackedSlots } && hourAckIds(c).all { it in ackedHours }
    }
}

fun hourKey(nurseId: String, minutes: Int) = "$nurseId:$minutes"
fun slotAckIds(c: ConfirmationCheckDto) = (c.generalUnfilled.items + c.seniorUnfilled.items).map { it.slotId }
fun hourAckIds(c: ConfirmationCheckDto) = c.hourShortfalls.items.map { hourKey(it.nurseId, it.shortfallMinutes) }
fun draftHours(minutes: Int) = "${minutes / 60}시간" + if (minutes % 60 != 0) " ${minutes % 60}분" else ""
val jobLabels = mapOf("QUEUED" to "대기 중", "RUNNING" to "배치 중", "COMPLETED" to "완료", "PARTIAL" to "일부 미충원", "TIMED_OUT" to "제한 시간 도달", "CANCELLED" to "취소됨", "FAILED" to "실패")

private val messages = mapOf(
    "STALE_ROSTER_REVISION" to "다른 관리자나 자동배치가 근무표를 먼저 바꿨어요. 최신 근무표를 불러왔으니 확인한 뒤 다시 시도해 주세요.",
    "NOT_DRAFT" to "이 근무표는 이미 확정돼 수정할 수 없어요. 최신 상태를 불러왔어요.",
    "GENERATION_ALREADY_RUNNING" to "이 초안의 자동배치가 이미 진행 중이에요. 끝난 뒤 새로고침해 주세요.",
    "GENERATION_NOT_CANCELLABLE" to "자동배치가 이미 끝나 취소할 수 없어요. 결과를 불러왔어요.",
    "GENERATION_TOO_LARGE" to "자동배치 한도를 넘었어요.",
    "GENERATION_JOB_NOT_FOUND" to "자동배치 작업을 찾을 수 없어요. 새로고침해 결과를 확인해 주세요.",
    "SETUP_INCOMPLETE" to "필수 설정이 빠져 자동배치를 시작할 수 없어요. 아래 항목을 먼저 설정해 주세요.",
    "RULE_VIOLATION" to "필수 근무 규칙 때문에 처리할 수 없어요. 아래 사유를 확인해 주세요.",
    "SLOT_NOT_FOUND" to "근무 칸이 바뀌어 찾을 수 없어요. 최신 근무표를 확인해 주세요.",
    "NURSE_NOT_FOUND" to "선택한 간호사는 현재 편성 대상이 아니에요.",
    "ROSTER_NOT_FOUND" to "근무표를 찾을 수 없어요. 새로고침해 주세요.",
    "CONFIRM_ACK_MISMATCH" to "확인한 뒤 근무표나 설정이 바뀌어 확인 항목이 서버 계산과 달라요. 최신 확인 항목을 다시 확인해 주세요.",
    "UNFILLED_ACK_REQUIRED" to "미충원 칸을 모두 확인해야 확정할 수 있어요.",
    "HOUR_SHORTFALL_ACK_REQUIRED" to "목표시간이 부족한 간호사를 모두 확인해야 확정할 수 있어요.",
    "ROSTER_REQUIREMENTS_REQUIRED" to "근무 칸이 없어 공개할 수 없어요. 근무 설정에서 필요 인원을 먼저 채워 주세요.",
    "DRAFT_EXISTS" to "이 달에는 이미 수정 중인 초안이 있어요. 최신 초안을 불러왔어요.",
    "IDEMPOTENCY_KEY_REUSED" to "같은 요청이 다른 내용으로 처리됐어요. 최신 근무표를 확인해 주세요.",
)
private val conflictCodes = setOf("STALE_ROSTER_REVISION", "NOT_DRAFT", "DRAFT_EXISTS")
private const val ACCESS = "관리 권한 또는 로그인 상태가 변경됐어요. 내 병동 목록을 확인해 주세요."

private fun jobNotice(job: GenerationJobDto): String {
    val s = job.staffing
    val result = if (s == null) "" else " 필요 ${s.required} · 배정 ${s.assigned} · 미충원 ${s.unfilled}${s.seniorUnfilled?.takeIf { it > 0 }?.let { "(선임 $it)" } ?: ""}."
    return when (job.status) {
        "COMPLETED" -> "자동배치가 끝났어요.$result 초안은 아직 공개되지 않았어요."
        "PARTIAL" -> "자동배치가 끝났지만 채우지 못한 칸이 있어요.$result"
        "TIMED_OUT" -> "제한 시간에 도달해 배치를 멈췄어요.$result"
        "CANCELLED" -> "자동배치를 취소했어요. 기존 배정은 바뀌지 않았어요."
        "FAILED" -> "자동배치가 실패했어요. 기존 배정은 바뀌지 않았어요."
        else -> ""
    }
}

/**
 * Admin draft review on Android (B10a): slot-level edits, candidate reasons, generation progress/cancel,
 * pre-confirm checks and per-item acknowledgement before confirming. The nurse × date grid edits cells like the web.
 * Every write carries the loaded If-Match revision; 412/409 reloads and never resends automatically.
 */
class DraftReviewViewModel(
    private val api: DraftRosterApi, private val wardId: String,
    private val memberships: suspend () -> List<MembershipDto>,
    private val sessionValid: () -> Boolean = { true }, private val onSessionInvalid: () -> Unit = {},
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val newKey: () -> String = { UUID.randomUUID().toString() },
    private val pollWait: suspend () -> Unit = { delay(1500) },
) : ViewModel(scope) {
    private val mutable = MutableStateFlow(DraftReviewState())
    val state = mutable.asStateFlow()
    private var active = false
    private var epoch = 0
    private var pollTicket = 0
    private var candidateTicket = 0
    private var pollJob: Job? = null
    private var candidateJob: Job? = null
    /** Keys survive an unknown result so a manual retry of the same edit is deduplicated by the server. */
    private val pendingKeys = mutableMapOf<String, String>()

    private fun patch(f: (DraftReviewState) -> DraftReviewState) { mutable.value = f(mutable.value) }
    /** Result notices after a reload. A reload that found access revoked already reset the screen; nothing is layered on top. */
    private fun report(f: (DraftReviewState) -> DraftReviewState) { if (!state.value.forbidden) patch(f) }
    private fun usable() = active && sessionValid()

    /** Re-entering the screen reloads and resumes progress checks for a generation started before leaving. */
    fun activate() {
        if (active) return
        active = true
        reload()
        if (state.value.running) scope.launch { pollOnce() }
    }
    fun deactivate() {
        active = false; epoch++; pollTicket++; candidateTicket++
        pollJob?.cancel(); candidateJob?.cancel()
        patch { it.copy(loading = false, busy = false, candidates = null, candidatesLoading = false) }
    }

    private fun denied(e: DraftException) {
        pollJob?.cancel()
        patch { DraftReviewState(month = it.month, forbidden = true, error = true, notice = ACCESS) }
        if (e.status == 401 || e.code == "USER_NOT_FOUND") onSessionInvalid()
    }

    fun selectMonth(month: String) {
        val valid = runCatching { Regex("\\d{4}-(0[1-9]|1[0-2])").matches(month) && YearMonth.parse(month).year in 1..9999 }.getOrDefault(false)
        if (!valid || state.value.locked) return
        pendingKeys.clear()
        patch { it.copy(month = month, job = null, selectedSlotId = null, candidates = null, violations = emptyList(), published = null, focusDay = null) }
        reload()
    }

    /** Picks a date of the month on the calendar, or null for all dates; another month's date is ignored. */
    fun selectDay(date: String?) {
        if (date != null && (!date.startsWith(state.value.month + "-") || runCatching { java.time.LocalDate.parse(date) }.isFailure)) return
        if (date == state.value.focusDay) return
        if (state.value.selectedSlot?.date != date) selectSlot(null)
        patch { it.copy(focusDay = date) }
    }

    /** Opens [date]'s month (from the published roster's "fill this day") with that date picked. */
    fun focusDate(date: String) {
        val day = runCatching { java.time.LocalDate.parse(date) }.getOrNull() ?: return
        val month = YearMonth.from(day).toString()
        val s = state.value
        if (month != s.month) {
            // The screen may still be loading its first month; a newer load replaces it. Any write in flight wins.
            if (s.busy || s.uncertain || s.conflict || s.forbidden || s.pendingStart != null || s.pendingConfirm != null || s.running || s.offBusy != null) return
            pendingKeys.clear()
            patch { it.copy(month = month, job = null, selectedSlotId = null, candidates = null, violations = emptyList(), published = null, focusDay = day.toString()) }
            reload()
            return
        }
        selectDay(day.toString())
    }

    fun reload() { if (usable()) scope.launch { load(keep = false) } }

    /** Loads role, the month's draft, eligibility, teams and the review checks for the loaded revision. */
    private suspend fun load(keep: Boolean): Boolean {
        val e = ++epoch
        val month = state.value.month
        patch { it.copy(loading = true).let { s -> if (keep) s else s.copy(notice = null, error = false, violations = emptyList(), conflict = false) } }
        return try {
            val wards = draftCall { memberships() }
            if (e != epoch) return false
            if (wards.none { it.wardId == wardId && it.isAdmin }) throw DraftException(403, "WARD_ADMIN_REQUIRED")
            val summaries = draftCall { api.rosters(wardId, month) }.items
            val eligibility = draftCall { api.eligibility(wardId) }
            val teams = draftCall { api.teams(wardId) }.items
            val draft = summaries.firstOrNull { it.status == "DRAFT" && it.month == month }
            val published = summaries.firstOrNull { it.status == "PUBLISHED" && it.month == month }
            val tagged = draft?.let { d -> draftCall { api.roster(d.rosterId).taggedBody() } }
            if (e != epoch || !usable()) return false
            tagged?.first?.let { r -> if (r.status != "DRAFT" || r.month != month || r.slots.map { it.slotId }.toSet().size != r.slots.size) throw DraftException(0, "INVALID_RESPONSE") }
            val (precheck, check, affected) = tagged?.let { (r, _) -> reviewChecks(r.rosterId, r.revision) } ?: Triple(null, null, null)
            val offRequests = try { draftCall { api.offRequests(wardId, month) }.checked(YearMonth.parse(month)).items } catch (ex: CancellationException) { throw ex } catch (ex: DraftException) { if (ex.denied) throw ex; null } catch (_: IllegalArgumentException) { null }
                // A malformed date in the answer fails only the preferred days off, never the draft.
                catch (_: java.time.DateTimeException) { null }
            // The published copy only marks changed slots: a failed read leaves the marks out, never the draft.
            val publishedSlots = if (tagged == null || published == null) null else try {
                draftCall { api.roster(published.rosterId).taggedBody() }.first.takeIf { it.rosterId == published.rosterId && it.month == month }?.slots
            } catch (ex: CancellationException) { throw ex } catch (ex: DraftException) { if (ex.denied) throw ex; null }
            // The grid needs both: without them an OF would read as unassigned, so a failed read hides the grid instead.
            val rests = tagged?.let { (r, tag) -> optional { api.restDays(r.rosterId).taggedBody().takeIf { it.second == tag }?.first?.items } }
            val absences = tagged?.let { (r, _) -> optional { api.absences(r.rosterId).items } }
            val nurseTeams = tagged?.let { optional { api.staff(wardId).items.associate { it.nurseId to it.team?.teamId } } }
            if (e != epoch || !usable()) return false
            val roster = tagged?.first
            val selected = state.value.selectedSlotId?.takeIf { id -> roster?.slots?.any { it.slotId == id } == true }
            patch { s ->
                s.copy(
                    roster = roster, etag = tagged?.second ?: "", noDraft = roster == null, nurses = eligibility.items, demoMode = eligibility.demoMode,
                    teams = teams.associate { it.teamId to it.name }, loading = false, forbidden = false, selectedSlotId = selected, candidates = null,
                    precheck = precheck, check = check, checkFor = if (check != null) tagged?.second else null, checkFailed = roster != null && check == null, affected = affected,
                    offRequests = offRequests, offFailed = offRequests == null, publishedRoster = published, publishedSlots = publishedSlots,
                    restDays = rests, absences = absences, nurseTeams = nurseTeams,
                    // Acknowledgements survive only for items that are still listed unchanged.
                    ackedSlots = check?.let { c -> s.ackedSlots.intersect(slotAckIds(c).toSet()) } ?: emptySet(),
                    ackedHours = check?.let { c -> s.ackedHours.intersect(hourAckIds(c).toSet()) } ?: emptySet(),
                )
            }
            if (selected != null) loadCandidates(selected)
            true
        } catch (ex: CancellationException) { throw ex }
        catch (ex: DraftException) {
            if (e != epoch) return false
            if (ex.denied || ex.code == "WARD_ADMIN_REQUIRED") { denied(ex); return false }
            patch { it.copy(loading = false, roster = null, etag = "", publishedRoster = null, publishedSlots = null, candidates = null, selectedSlotId = null, error = true, notice = messages[ex.code] ?: "초안을 불러오지 못했어요. 다시 불러와 주세요.") }
            false
        }
    }

    /** A read whose failure only hides one part of the screen; access errors still reset the whole screen. */
    private suspend fun <T> optional(read: suspend () -> T?): T? = try { draftCall { read() } }
        catch (ex: CancellationException) { throw ex } catch (ex: DraftException) { if (ex.denied) throw ex; null }

    /**
     * Pre-generation check, confirmation check and the slots breaking a rule. Failures leave them empty: a missing check
     * keeps confirm disabled, and missing slots mean rule violations are listed without pointing at a slot.
     */
    private suspend fun reviewChecks(rosterId: String, revision: Int): Triple<GenerationPrecheckDto?, ConfirmationCheckDto?, List<AffectedAssignmentDto>?> {
        // Access errors propagate so the caller drops the admin-only draft instead of showing it without checks.
        val precheck = try { draftCall { api.precheck(rosterId) } } catch (ex: CancellationException) { throw ex } catch (ex: DraftException) { if (ex.denied) throw ex; null }
        val check = try { draftCall { api.confirmationCheck(rosterId) }.takeIf { it.rosterId == rosterId } } catch (ex: CancellationException) { throw ex } catch (ex: DraftException) { if (ex.denied) throw ex; null }
        val affected = try { draftCall { api.changes(rosterId) }.takeIf { it.rosterId == rosterId && it.revision == revision }?.affectedAssignments } catch (ex: CancellationException) { throw ex } catch (ex: DraftException) { if (ex.denied) throw ex; null }
        return Triple(precheck, check, affected)
    }

    fun acknowledge() {
        val s = state.value
        if (s.loading || s.busy || s.pendingConfirm != null) return
        pendingKeys.clear()
        patch { it.copy(uncertain = false, conflict = false, error = false, notice = "최신 근무표를 확인했어요. 필요한 작업을 계속해 주세요.") }
    }

    private suspend fun onConflict(ex: DraftException) {
        pendingKeys.clear()
        val loaded = load(keep = true)
        report { it.copy(conflict = true, error = true, notice = messages[ex.code] + if (loaded) "" else " 최신 근무표도 불러오지 못했어요.") }
    }

    // ── Generation ──

    fun startGeneration(preserveLocked: Boolean) {
        val s = state.value
        val roster = s.roster ?: return
        if (!usable() || s.locked) return
        send(PendingStart(roster.rosterId, s.etag, preserveLocked, newKey()))
    }

    /** Resends the unknown-result start exactly as before so the server replays the job it may have registered. */
    fun recoverGeneration() {
        val pending = state.value.pendingStart ?: return
        if (!usable() || state.value.busy || state.value.loading) return
        send(pending)
    }

    private fun send(start: PendingStart) {
        candidateTicket++
        // Recorded before sending: until a definite answer, editing stays locked so a manual save cannot overtake the job.
        patch { it.copy(busy = true, pendingStart = start, notice = null, error = false, violations = emptyList(), candidates = null, candidatesLoading = false) }
        scope.launch {
            try {
                val job = draftCall { api.startGeneration(start.rosterId, start.etag, start.key, StartGeneration(start.preserve)) }
                if (!usable()) return@launch
                patch { it.copy(busy = false, pendingStart = null, job = job, notice = "자동배치를 시작했어요. 진행 중에는 초안을 편집할 수 없어요.") }
                if (job.terminal) finishJob(job) else schedulePoll()
            } catch (ex: CancellationException) { throw ex }
            catch (ex: DraftException) {
                patch { it.copy(busy = false) }
                when {
                    ex.denied -> denied(ex)
                    ex.uncertain -> {
                        val loaded = load(keep = true)
                        report { it.copy(error = true, notice = "자동배치가 시작됐는지 확인하지 못했어요. 이미 시작됐을 수 있어 편집을 잠가 두었어요. \"자동배치 결과 다시 확인\"을 눌러 주세요." + if (loaded) "" else " 최신 근무표도 불러오지 못했어요.") }
                    }
                    else -> {
                        // A definite refusal: the server did not keep this start.
                        patch { it.copy(pendingStart = null) }
                        if (ex.code in conflictCodes) { onConflict(ex); return@launch }
                        val loaded = load(keep = true)
                        report { it.copy(error = true, violations = ex.violations, notice = (messages[ex.code] ?: "자동배치를 시작하지 못했어요.") + if (loaded) "" else " 최신 근무표도 불러오지 못했어요.") }
                    }
                }
            }
        }
    }

    fun cancelGeneration() {
        val job = state.value.job ?: return
        if (job.terminal || state.value.busy || !usable()) return
        val keyName = "cancel:${job.jobId}"
        val key = pendingKeys.getOrPut(keyName) { newKey() }
        patch { it.copy(busy = true, notice = null, error = false) }
        scope.launch {
            try {
                val next = draftCall { api.cancel(job.jobId, key) }
                pendingKeys.remove(keyName)
                pollTicket++
                if (settled(job.jobId)) { patch { it.copy(busy = false) }; return@launch }
                patch { it.copy(busy = false, job = next, notice = if (next.terminal) null else "취소를 요청했어요. 진행 중인 배치가 멈추면 결과를 알려 드릴게요.") }
                // The cancel answer superseded any in-flight poll, so a still-running job needs a fresh poll.
                if (next.terminal) finishJob(next) else schedulePoll()
            } catch (ex: CancellationException) { throw ex }
            catch (ex: DraftException) {
                patch { it.copy(busy = false) }
                if (ex.denied) { denied(ex); return@launch }
                patch { it.copy(error = true, notice = messages[ex.code] ?: "취소 요청 결과가 불명확해요. 진행 상태를 계속 확인할게요.") }
                if (ex.code == "GENERATION_NOT_CANCELLABLE") pollOnce()
            }
        }
    }

    private fun schedulePoll() {
        pollJob?.cancel()
        pollJob = scope.launch { pollWait(); pollOnce() }
    }

    private fun settled(jobId: String) = state.value.job?.let { it.jobId == jobId && it.terminal } == true

    /** Reads job progress. Transport errors keep polling; access errors stop it. A finished job never reopens. */
    suspend fun pollOnce() {
        val job = state.value.job ?: return
        if (job.terminal || !usable()) return
        val ticket = ++pollTicket
        fun stale() = !usable() || ticket != pollTicket || state.value.job?.jobId != job.jobId || settled(job.jobId)
        try {
            val next = draftCall { api.job(job.jobId) }
            if (stale()) return
            patch { it.copy(job = next) }
            if (next.terminal) finishJob(next) else schedulePoll()
        } catch (ex: CancellationException) { throw ex }
        catch (ex: DraftException) {
            if (stale()) return
            when {
                ex.denied -> denied(ex)
                ex.code == "GENERATION_JOB_NOT_FOUND" -> patch { it.copy(job = null, error = true, notice = messages[ex.code]) }
                else -> { patch { it.copy(error = true, notice = "진행 상태를 확인하지 못했어요. 잠시 후 다시 확인할게요.") }; schedulePoll() }
            }
        }
    }

    private suspend fun finishJob(job: GenerationJobDto) {
        val notice = jobNotice(job)
        val loaded = load(keep = true)
        report { it.copy(notice = if (loaded) notice else "$notice 최신 근무표는 불러오지 못했어요.", error = job.status == "FAILED" || !loaded, violations = if (job.status == "FAILED") job.diagnostics else emptyList()) }
    }

    // ── Slot edits ──

    fun selectSlot(slotId: String?) {
        if (slotId == state.value.selectedSlotId) return
        candidateTicket++
        candidateJob?.cancel()
        patch { it.copy(selectedSlotId = slotId, candidates = null, candidatesLoading = false, violations = emptyList()) }
        if (slotId != null && state.value.roster != null && !state.value.running) loadCandidates(slotId)
    }

    /** Asks the server, per eligible nurse, whether the slot can take them and why not. Read only. */
    private fun loadCandidates(slotId: String) {
        val s = state.value
        val roster = s.roster ?: return
        val ticket = ++candidateTicket
        val etag = s.etag
        patch { it.copy(candidatesLoading = true) }
        candidateJob = scope.launch {
            try {
                val results = s.nurses.filter { it.eligible }.map { n ->
                    val v = draftCall { api.validate(roster.rosterId, etag, ValidateAssignment(slotId, n.nurseId)) }
                    if (ticket != candidateTicket) return@launch
                    Candidate(n.nurseId, n.displayName, v.allowed, v.hardViolations, v.softWarnings)
                }.sortedWith(compareByDescending<Candidate> { it.allowed }.thenBy { it.soft.size }.thenBy { it.displayName })
                if (ticket != candidateTicket || !usable()) return@launch
                patch { it.copy(candidates = CandidateList(slotId, etag, results), candidatesLoading = false) }
            } catch (ex: CancellationException) { throw ex }
            catch (ex: DraftException) {
                if (ticket != candidateTicket) return@launch
                patch { it.copy(candidatesLoading = false) }
                when {
                    ex.denied -> denied(ex)
                    ex.code in conflictCodes -> onConflict(ex)
                    else -> patch { it.copy(error = true, notice = "후보 사유를 불러오지 못했어요. 칸을 다시 선택해 주세요.") }
                }
            }
        }
    }

    fun assign(nurseId: String, locked: Boolean = false) {
        val s = state.value
        val roster = s.roster ?: return
        val slotId = s.selectedSlotId ?: return
        val name = s.nurses.firstOrNull { it.nurseId == nurseId }?.displayName ?: "간호사"
        write("assign:$slotId:$nurseId:$locked:${s.etag}", "배치") { key ->
            val (next, tag) = api.assign(roster.rosterId, slotId, s.etag, key, AssignInput(nurseId, locked)).taggedBody()
            patch { it.copy(roster = next, etag = tag) }
            if (locked) "${name}의 배치를 고정했어요." else "${name}을(를) 배치했어요. 서버가 필수 규칙을 다시 확인해 저장했어요."
        }
    }

    fun toggleLock() {
        val a = state.value.selectedSlot?.assignment ?: return
        if (a.locked) {
            val s = state.value
            val roster = s.roster ?: return
            val slotId = s.selectedSlotId ?: return
            write("assign:$slotId:${a.nurseId}:false:${s.etag}", "고정 해제") { key ->
                val (next, tag) = api.assign(roster.rosterId, slotId, s.etag, key, AssignInput(a.nurseId, false)).taggedBody()
                patch { it.copy(roster = next, etag = tag) }
                "고정을 해제했어요."
            }
        } else assign(a.nurseId, locked = true)
    }

    // ── Revision of a published roster ──

    /**
     * Opens a revision draft copied from the month's published roster. Nurses keep seeing the published roster until
     * the draft is confirmed again. An unknown result keeps the key, so a retry returns the draft already made.
     */
    fun startRevision() {
        val s = state.value
        val published = s.publishedRoster ?: return
        if (!s.canRevise) return
        write("create:${s.month}", "수정 초안 만들기") { key ->
            val (draft, _) = api.createRoster(wardId, key, CreateRosterInput(s.month)).taggedBody()
            "공개본 v${published.revision}을 복사해 수정 초안 v${draft.revision}을 만들었어요. 다시 확정하기 전까지 간호사에게는 공개본이 그대로 보여요."
        }
    }

    /** Drops the revision draft: the published roster nurses saw all along stays in force. */
    fun discardRevision() {
        val s = state.value
        val roster = s.roster ?: return
        val published = s.publishedRoster ?: return
        write("discard:${s.etag}", "수정 취소") {
            val response = api.discard(roster.rosterId, s.etag)
            if (!response.isSuccessful) throw retrofit2.HttpException(response)
            "고친 내용을 버렸어요. 간호사에게는 공개본 v${published.revision}이 그대로 보여요."
        }
    }

    /**
     * The grid's cell edit, as on the web: [code] is a shift code (D, E, N…) or null for unassigned. A stated OFF on the
     * day and the old placement are released in the same server transaction as the new assignment. The nurse's
     * actual home team is preferred. The server re-checks every hard rule.
     */
    fun setCell(nurseId: String, date: String, code: String?) {
        val s = state.value
        val roster = s.roster ?: return
        val rests = s.restDays ?: return
        val current = RosterGridModel.slotOf(roster.slots, nurseId, date)
        val rest = rests.firstOrNull { it.nurseId == nurseId && it.date == date }
        if (current?.shiftCode == code && (code != null || rest == null)) return
        val name = s.nurses.firstOrNull { it.nurseId == nurseId }?.displayName ?: "간호사"
        val day = date.takeLast(2).trimStart('0')
        if (code != null && s.nurseTeams?.containsKey(nurseId) != true) {
            patch { it.copy(error = true, notice = "소속 팀 정보를 확인하지 못했어요. 새로고침 후 다시 변경해 주세요.") }; return
        }
        val target = code?.let { RosterGridModel.pickOpenSlot(roster.slots, date, it, s.nurseTeams?.get(nurseId)) }
        if (code != null && current?.shiftCode != code && target == null) { patch { it.copy(error = true, notice = "${day}일 $code 근무에 빈 칸이 없어요. 필요 인원을 늘리거나 다른 사람을 먼저 빼 주세요.") }; return }
        write("cell:$nurseId:$date:${code ?: "-"}:${s.etag}", "근무 변경") { key ->
            when {
                target != null -> api.assign(roster.rosterId, target.slotId, s.etag, key, AssignInput(nurseId, true, current?.slotId, clearRestDay = rest != null)).etagOrThrow()
                current != null -> api.unassign(roster.rosterId, current.slotId, s.etag).etagOrThrow()
                rest != null -> api.saveRestDays(roster.rosterId, s.etag, DraftRestDaysInput(rests.filter { it !== rest }.map { DraftRestInput(it.nurseId, it.date, it.kind) })).etagOrThrow()
            }
            "$name ${day}일을 ${code ?: "미배정"}(으)로 바꿨어요." + if (s.revising) " 다시 확정하기 전까지 간호사에게는 공개본이 보여요." else ""
        }
    }

    /** States OFF for the nurse's day: the day's shift is released (its slot stays unfilled) and an OF is saved. */
    fun setOff(nurseId: String, date: String) {
        val s = state.value
        val roster = s.roster ?: return
        val rests = s.restDays ?: return
        val current = RosterGridModel.slotOf(roster.slots, nurseId, date)
        if (current == null && rests.any { it.nurseId == nurseId && it.date == date && it.kind == "OF" }) return
        val name = s.nurses.firstOrNull { it.nurseId == nurseId }?.displayName ?: "간호사"
        write("off:$nurseId:$date:${s.etag}", "OFF 지정") {
            val kept = rests.filterNot { it.nurseId == nurseId && it.date == date }.map { DraftRestInput(it.nurseId, it.date, it.kind) }
            api.saveRestDays(roster.rosterId, s.etag, DraftRestDaysInput(kept + DraftRestInput(nurseId, date, "OF"), listOfNotNull(current?.slotId))).etagOrThrow()
            "$name ${date.takeLast(2).trimStart('0')}일을 OFF로 지정했어요." + if (current != null) " 빠진 근무 칸은 미충원으로 남아요." else ""
        }
    }

    /**
     * For a roster made before OFF was stated: the server puts OF on every day a nurse has no shift, rest day or annual
     * leave. Placed shifts and existing rest days stay as they are.
     */
    fun fillOff() {
        val s = state.value
        val roster = s.roster ?: return
        write("fill-off:${s.etag}", "빈 날 OF 채우기") {
            if (api.fillOff(roster.rosterId, s.etag).etagOrThrow() == s.etag) "근무도 오프도 없는 날이 없어요." else "근무도 오프도 없던 날을 모두 OF로 채웠어요."
        }
    }

    fun unassign() {
        val s = state.value
        val roster = s.roster ?: return
        val slotId = s.selectedSlotId ?: return
        if (s.selectedSlot?.assignment == null) return
        write("unassign:$slotId:${s.etag}", "배정 해제") {
            api.unassign(roster.rosterId, slotId, s.etag).etagOrThrow()
            "배정을 해제했어요."
        }
    }

    private fun write(keyName: String, label: String, operation: suspend (String) -> String) {
        if (!usable() || state.value.locked) return
        val key = pendingKeys.getOrPut(keyName) { newKey() }
        candidateTicket++
        patch { it.copy(busy = true, notice = null, error = false, violations = emptyList(), candidates = null, candidatesLoading = false) }
        scope.launch {
            try {
                val notice = draftCall { operation(key) }
                pendingKeys.remove(keyName)
                patch { it.copy(busy = false) }
                val loaded = load(keep = true)
                report { it.copy(notice = if (loaded) notice else "$notice 최신 근무표는 불러오지 못했어요.", error = !loaded) }
            } catch (ex: CancellationException) { throw ex }
            catch (ex: DraftException) {
                patch { it.copy(busy = false) }
                if (ex.denied) { denied(ex); return@launch }
                if (ex.code in conflictCodes) { onConflict(ex); return@launch }
                if (!ex.uncertain) pendingKeys.remove(keyName)
                val loaded = load(keep = true)
                report {
                    it.copy(uncertain = ex.uncertain, error = true, violations = ex.violations,
                        notice = (if (ex.uncertain) "$label 결과가 불명확해요. 이미 처리됐을 수 있으니 최신 근무표에서 결과를 확인해 주세요." else messages[ex.code] ?: "${label}을(를) 처리하지 못했어요.") +
                            if (loaded) "" else " 최신 근무표도 불러오지 못했어요.")
                }
            }
        }
    }

    // ── Acknowledgement and confirm ──

    fun toggleSlotAck(slotId: String) { if (state.value.pendingConfirm == null) patch { it.copy(ackedSlots = if (slotId in it.ackedSlots) it.ackedSlots - slotId else it.ackedSlots + slotId) } }
    fun toggleHourAck(nurseId: String, minutes: Int) {
        val id = hourKey(nurseId, minutes)
        if (state.value.pendingConfirm == null) patch { it.copy(ackedHours = if (id in it.ackedHours) it.ackedHours - id else it.ackedHours + id) }
    }
    fun setGroup(group: String, on: Boolean) {
        val c = state.value.check ?: return
        if (state.value.pendingConfirm != null) return
        when (group) {
            "hours" -> { val ids = hourAckIds(c).toSet(); patch { it.copy(ackedHours = if (on) it.ackedHours + ids else it.ackedHours - ids) } }
            "general", "senior" -> {
                val ids = (if (group == "general") c.generalUnfilled else c.seniorUnfilled).items.map { it.slotId }.toSet()
                patch { it.copy(ackedSlots = if (on) it.ackedSlots + ids else it.ackedSlots - ids) }
            }
        }
    }

    /** A fresh publish dialog starts without the previous request's refusal. */
    fun openConfirm() { patch { it.copy(confirmFailure = null) } }

    /** Sends exactly the items the server listed, each acknowledged by the admin, with the loaded If-Match revision. */
    fun confirm() {
        val s = state.value
        val roster = s.roster ?: return
        val c = s.check ?: return
        if (!usable() || s.locked || !s.confirmReady) return
        val body = ConfirmInput(ConfirmAcks(
            c.generalUnfilled.items.map { it.slotId }, c.seniorUnfilled.items.map { it.slotId },
            c.hourShortfalls.items.map { HourAck(it.nurseId, it.shortfallMinutes) },
        ))
        sendConfirm(PendingConfirm(roster.rosterId, s.etag, newKey(), body))
    }

    /** Resends the unknown-result confirm unchanged; a confirm that already happened is replayed, never repeated. */
    fun recoverConfirm() {
        val pending = state.value.pendingConfirm ?: return
        if (!usable() || state.value.busy) return
        sendConfirm(pending)
    }

    private fun sendConfirm(request: PendingConfirm) {
        val s0Revising = state.value.revising
        patch { it.copy(busy = true, pendingConfirm = request, notice = null, error = false, violations = emptyList(), confirmFailure = null) }
        scope.launch {
            try {
                val response = draftCall { api.confirm(request.rosterId, request.etag, request.key, request.body).taggedBody() }.first
                patch { it.copy(busy = false, pendingConfirm = null, published = Published(response.month, response.revision), check = null, checkFor = null, affected = null, ackedSlots = emptySet(), ackedHours = emptySet()) }
                pendingKeys.clear()
                val notice = if (s0Revising) "${draftMonthLabel(response.month)} 근무표 새 버전(v${response.revision})을 공개했어요. 간호사 달력이 바뀌고 변경 내역이 표시돼요."
                    else "${draftMonthLabel(response.month)} 근무표를 공개했어요. 간호사 달력에 바로 보여요."
                val loaded = load(keep = true)
                patch { it.copy(notice = if (loaded) notice else "$notice 최신 상태는 불러오지 못했어요.", error = !loaded) }
            } catch (ex: CancellationException) { throw ex }
            catch (ex: DraftException) {
                patch { it.copy(busy = false) }
                if (ex.uncertain) {
                    patch { it.copy(error = true, notice = "공개됐는지 확인하지 못했어요. 이미 공개됐을 수 있어 편집을 잠가 두었어요. \"확정 결과 다시 확인\"을 눌러 주세요.") }
                    return@launch
                }
                // A definite answer: the server did not publish with this request.
                patch { it.copy(pendingConfirm = null) }
                when {
                    ex.denied -> denied(ex)
                    ex.code in conflictCodes || ex.code == "ROSTER_NOT_FOUND" -> onConflict(DraftException(ex.status, if (ex.code == "ROSTER_NOT_FOUND") "STALE_ROSTER_REVISION" else ex.code))
                    else -> {
                        load(keep = true)
                        if (ex.code == "CONFIRM_ACK_MISMATCH") report { it.copy(ackedSlots = emptySet(), ackedHours = emptySet()) }
                        val message = messages[ex.code] ?: "확정하지 못했어요. 최신 상태를 확인해 주세요."
                        report { it.copy(error = true, violations = ex.violations, notice = message, confirmFailure = ConfirmFailure(message, ex.violations)) }
                    }
                }
            }
        }
    }

    /** Confirms or rejects one preferred day off, then reloads so readiness and the draft reflect it. */
    fun decideOff(requestId: String, confirm: Boolean) {
        val s = state.value
        if (s.locked || s.offBusy != null || !usable()) return
        patch { it.copy(offBusy = requestId, notice = null, error = false) }
        scope.launch {
            try {
                val value = draftCall { if (confirm) api.confirmOff(wardId, requestId) else api.rejectOff(wardId, requestId) }
                // offBusy stays set (everything locked) until the draft and readiness are read again with the decision.
                patch { st -> st.copy(offRequests = st.offRequests?.map { if (it.requestId == requestId) value else it }) }
                try { load(keep = true) } finally { patch { it.copy(offBusy = null) } }
            } catch (ex: CancellationException) { throw ex }
            catch (ex: DraftException) {
                if (ex.denied) { denied(ex); return@launch }
                patch { it.copy(offBusy = null, error = true, notice = "희망 오프를 처리하지 못했어요. 다른 곳에서 먼저 바뀌었을 수 있어요. 새로고침해 주세요.") }
            }
        }
    }

    fun clearPublished() { patch { it.copy(published = null) } }
}
