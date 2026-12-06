package com.nurseflow.app.feature.offrequest

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import com.nurseflow.app.core.ui.*
import com.nurseflow.app.ui.theme.NurseFlowColors as C
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.network.OffRequest
import com.nurseflow.app.core.network.OFF_NOTE_MAX_LENGTH
import com.nurseflow.app.core.network.normalizedOffNote
import com.nurseflow.app.core.network.offNoteValid
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun OffRequestScreen(wardName: String, model: OffRequestViewModel, onBack: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val activity = generateSequence(LocalContext.current) { (it as? android.content.ContextWrapper)?.baseContext }
        .filterIsInstance<android.app.Activity>().firstOrNull()
    DisposableEffect(model) {
        model.activate()
        onDispose { if (activity?.isChangingConfigurations != true) model.deactivate() }
    }
    BackHandler(onBack = onBack)
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(model) { while (true) { now = Instant.now(); delay(1_000) } }
    // Reloads drop old input. Configuration changes retain the form and in-flight ViewModel work.
    var date by rememberSaveable(state.version) { mutableStateOf("") }
    var note by rememberSaveable(state.version) { mutableStateOf("") }
    var target by rememberSaveable(state.version) { mutableStateOf<String?>(null) }
    var limit by rememberSaveable(state.version) { mutableStateOf(state.data?.policy?.value?.monthlyLimit?.toString() ?: "") }
    var deadlineDay by rememberSaveable(state.version) { mutableStateOf(state.data?.policy?.value?.deadlineDay?.toString() ?: "") }
    var nurseFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var statusFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var exceptionsOnly by rememberSaveable { mutableStateOf(false) }
    var choosing by remember { mutableStateOf<String?>(null) }
    var decision by remember(state.version) { mutableStateOf<Pair<OffRequest, String>?>(null) }
    var submitConfirmation by remember(state.version) { mutableStateOf(false) }
    var policyConfirmation by remember(state.version) { mutableStateOf(false) }
    val data = state.data
    val late = data != null && !now.isBefore(Instant.parse(data.list.deadline))
    val eligible = data?.eligibility?.items.orEmpty()
    val names = eligible.associate { it.nurseId to it.displayName }
    fun name(id: String) = names[id] ?: "대상 간호사(목록에서 확인 불가)"

    Column(Modifier.fillMaxSize().background(C.canvas)) {
        // Month header like the roster tab; the role line says whose requests these are.
        Column(Modifier.fillMaxWidth().background(C.surface).padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { model.changeMonth(-1) }, enabled = state.canMoveMonth) { Text("‹ 이전 달", color = C.secondary) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$wardName · 희망 오프", style = MaterialTheme.typography.labelMedium, color = C.muted, maxLines = 1)
                    Text("${state.month.year}년 ${state.month.monthValue}월", style = MaterialTheme.typography.titleLarge, color = C.text, modifier = Modifier.semantics { heading() })
                }
                TextButton(onClick = { model.changeMonth(1) }, enabled = state.canMoveMonth) { Text("다음 달 ›", color = C.secondary) }
            }
        }
        NfDivider()
        if (state.loading || state.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = C.brand, trackColor = C.brandSoft)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp).testTag("off-list"), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NfBadge(if (model.admin) "관리자 취합·판단" else "내 희망 오프", if (model.admin) Tone.Brand else Tone.Muted)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = model::reload, enabled = !state.busy) { Text("새로고침", color = C.brand) }
                }
            }
            if (data != null) {
                item {
                    NfCard(padding = 14.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NfBadge(if (late) "마감 후 접수 중" else "접수 중", if (late) Tone.Warning else Tone.Success)
                            if (!model.admin) Text("본인 신청 ${ownCount(data.list)} / ${data.list.monthlyLimit}일", style = MaterialTheme.typography.titleSmall, color = C.text)
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(offDeadlineLabel(data.list.deadline), style = MaterialTheme.typography.titleMedium, color = C.text, modifier = Modifier.testTag("off-deadline"))
                        Spacer(Modifier.height(4.dp))
                        Text(if (late) "마감 후 신청은 관리자가 확정해야 반영돼요." else "관리자가 확정한 날에는 근무가 배치되지 않아요.", style = MaterialTheme.typography.bodyMedium, color = C.secondary)
                        Text(if (model.admin) "월 본인 신청 한도 ${data.list.monthlyLimit}일 (대리 입력은 제외)" else "반려·철회한 신청은 한도에서 빠져요.", style = MaterialTheme.typography.bodyMedium, color = C.secondary)
                        if (model.admin && data.eligibility == null) Text("편성 대상을 확인하지 못했어요.", style = MaterialTheme.typography.bodyMedium, color = C.warning)
                    }
                }
                item { NfCard {
                    Text(if (model.admin) "희망 오프 대리 입력" else "희망 오프 제출", style = MaterialTheme.typography.titleMedium, color = C.text)
                    Spacer(Modifier.height(4.dp))
                    if (model.admin) NfSecondaryButton(target?.let(::name) ?: "대상 간호사 선택", { choosing = "target" }, Modifier.fillMaxWidth(), enabled = state.editable)
                    Text("날짜를 하나 골라 제출해요. 바꾸려면 철회 후 다시 신청해요.", style = MaterialTheme.typography.bodySmall, color = C.muted)
                    Spacer(Modifier.height(8.dp))
                    // The nurse's own dates already holding a request, coloured by status.
                    val held = if (model.admin) emptyMap() else data.list.items.filter { it.holdsDate }.associate { it.date to it.status }
                    val start = state.month.atDay(1).dayOfWeek.value - 1
                    Row(Modifier.fillMaxWidth()) {
                        listOf("월", "화", "수", "목", "금", "토", "일").forEachIndexed { index, label ->
                            Text(label, Modifier.weight(1f).testTag("off-weekday-${index + 1}"), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall,
                                color = when (index) { 6 -> C.danger; 5 -> C.info; else -> C.muted })
                        }
                    }
                    for (week in 0 until (start + state.month.lengthOfMonth() + 6) / 7) {
                        Row(Modifier.fillMaxWidth()) {
                            for (weekday in 0..6) {
                                val day = week * 7 + weekday - start + 1
                                Box(Modifier.weight(1f).then(if (day in 1..state.month.lengthOfMonth()) Modifier.testTag("off-day-$day") else Modifier)) {
                                    if (day in 1..state.month.lengthOfMonth()) {
                                        val value = state.month.atDay(day).toString()
                                        val chosen = date == value
                                        val status = held[value]
                                        Box(
                                            Modifier.fillMaxWidth().padding(2.dp).heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp))
                                                .background(when { chosen -> C.brand; status == "CONFIRMED" -> C.successSoft; status != null -> C.warningSoft; else -> Color.Transparent })
                                                .selectable(chosen, enabled = state.editable, role = Role.Button) { date = value }
                                                .semantics { if (status != null) stateDescription = statusLabel(status) },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text("$day", style = MaterialTheme.typography.bodyLarge, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium,
                                                color = when { chosen -> Color.White; !state.editable -> C.muted; status == "CONFIRMED" -> C.success; status != null -> C.warning; else -> C.text })
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("선택 날짜: ${date.ifBlank { null }?.let(::offDayLabel) ?: "없음"}", style = MaterialTheme.typography.bodyMedium, color = C.secondary)
                    Spacer(Modifier.height(8.dp))
                    val noteOk = offNoteValid(note)
                    OutlinedTextField(value = note, onValueChange = { note = it.replace("\n", " ") }, label = { Text("사유 (선택)") }, placeholder = { Text("예: 가족 행사, 교육 참석") },
                        enabled = state.editable, singleLine = true, isError = !noteOk, modifier = Modifier.fillMaxWidth().testTag("off-note"),
                        supportingText = { Text(if (noteOk) "건강·진단 같은 민감한 내용은 적지 마세요. 본인과 관리자만 봐요. ${note.trim().codePointCount(0, note.trim().length)}/$OFF_NOTE_MAX_LENGTH" else "사유는 한 줄, ${OFF_NOTE_MAX_LENGTH}자 이내로 적어 주세요.") })
                    Spacer(Modifier.height(8.dp))
                    NfPrimaryButton(if (model.admin) "대리 입력" else "희망 오프 제출", { submitConfirmation = true }, Modifier.fillMaxWidth(),
                        enabled = state.editable && date.isNotBlank() && noteOk && (!model.admin || target != null) && (model.admin || ownCount(data.list) < data.list.monthlyLimit))
                } }
                if (model.admin) item { NfCard(padding = 14.dp) {
                    Text("취합 필터", style = MaterialTheme.typography.titleSmall, color = C.text)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NfSecondaryButton(nurseFilter?.let(::name) ?: "전체 간호사", { choosing = "filter" }, Modifier.weight(1f))
                        NfSecondaryButton(statusFilter?.let(::statusLabel) ?: "전체 상태", { choosing = "status" }, Modifier.weight(1f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = exceptionsOnly, onCheckedChange = { exceptionsOnly = it }, colors = CheckboxDefaults.colors(checkedColor = C.brand))
                        Text("마감 후 신청만", style = MaterialTheme.typography.bodyMedium, color = C.text)
                    }
                } }
                val filtered = data.list.items.filter { (!model.admin || nurseFilter == null || it.nurseId == nurseFilter) && (!model.admin || statusFilter == null || it.status == statusFilter) && (!model.admin || !exceptionsOnly || it.afterDeadline) }.sortedWith(compareBy<OffRequest> { it.date }.thenBy { it.submittedAt })
                item {
                    NfSectionTitle(if (model.admin) "신청·상태·이력 ${filtered.size}건" else "내 신청 ${filtered.size}건")
                    if (filtered.isEmpty()) Text("표시할 희망 오프가 없어요.", style = MaterialTheme.typography.bodyMedium, color = C.secondary)
                }
                items(filtered, key = { it.requestId }) { request ->
                    NfCard(padding = 14.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Keeps "date · status" as one readable line for screen readers and tests.
                            Text("${request.date} · ${statusLabel(request.status)}", style = MaterialTheme.typography.titleSmall, color = C.text, modifier = Modifier.weight(1f))
                            // A colour dot, not a second "확정"/"철회" label that would read like the action buttons.
                            Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(statusTone(request.status).fg))
                        }
                        if (model.admin) Text(name(request.nurseId), style = MaterialTheme.typography.bodyLarge, color = C.text)
                        request.note?.let { Text("사유: $it", style = MaterialTheme.typography.bodyMedium, color = C.text) }
                        Text("${if (request.source == "ADMIN") "관리자 대리 입력" else "본인 신청"}${if (request.afterDeadline) " · 마감 후 신청" else ""}", style = MaterialTheme.typography.bodyMedium, color = C.secondary)
                        Text("접수 ${displayInstant(request.submittedAt)}", style = MaterialTheme.typography.bodySmall, color = C.muted)
                        request.decidedAt?.let { Text("판단 ${displayInstant(it)}", style = MaterialTheme.typography.bodySmall, color = C.muted) }
                        val actions = listOf("confirm", "reject", "withdraw").filter { model.canDecide(request, it, now) }
                        if (actions.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                actions.forEach { action ->
                                    if (action == "confirm") NfPrimaryButton(actionLabel(action), { decision = request to action }, Modifier.weight(1f))
                                    else NfSecondaryButton(actionLabel(action), { decision = request to action }, Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
                if (model.admin && data.policy != null) item { NfCard {
                    Text("희망 오프 정책", style = MaterialTheme.typography.titleMedium, color = C.text)
                    val limitValue = limit.toIntOrNull()
                    val dayValue = deadlineDay.toIntOrNull()
                    val badLimit = limit.isNotEmpty() && (limitValue == null || limitValue !in 0..31)
                    val badDay = deadlineDay.isNotEmpty() && (dayValue == null || dayValue !in 1..28)
                    OutlinedTextField(value = limit, onValueChange = { limit = it }, label = { Text("월 본인 신청 한도 (0~31일)") }, enabled = state.editable, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = badLimit, supportingText = { if (badLimit) Text("월 한도는 0~31일로 입력해 주세요.") })
                    OutlinedTextField(value = deadlineDay, onValueChange = { deadlineDay = it }, label = { Text("대상 월 전달 마감일 (1~28일)") }, enabled = state.editable, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = badDay, supportingText = { if (badDay) Text("마감일은 1~28일로 입력해 주세요.") })
                    Text("마감일 다음 날부터 받은 신청은 관리자가 확정해야 반영돼요. 기존 신청과 공개본은 그대로예요.", style = MaterialTheme.typography.bodySmall, color = C.muted)
                    Spacer(Modifier.height(8.dp))
                    NfPrimaryButton("정책 저장", { policyConfirmation = true }, Modifier.fillMaxWidth(), enabled = state.editable)
                } }
            }
        }
        // Status and recovery stay outside the list so writes from the bottom cannot hide their outcome.
        if (state.notice != null || state.forbidden || state.uncertain || (state.stale && data != null)) {
            Surface(color = C.brandSoft, modifier = Modifier.fillMaxWidth().testTag("off-status")) {
                Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(16.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    state.notice?.let { Text(it) }
                    if (state.forbidden) {
                        Text("병동 목록으로 돌아가 소속과 역할을 다시 확인해 주세요.")
                        TextButton(onClick = onBack) { Text("병동 목록으로 돌아가기") }
                    } else {
                        if (state.stale && data != null) Text("이전 조회 결과예요. 최신 조회 전에는 변경할 수 없어요.")
                        if (state.uncertain && state.notice == null) Text("처리 결과를 확인해야 해요. 최신 목록과 이력을 확인한 뒤 계속해 주세요.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (state.stale || state.uncertain) OutlinedButton(onClick = model::reload, enabled = !state.loading && !state.busy, modifier = Modifier.weight(1f)) { Text("최신 목록 다시 조회") }
                            if (state.uncertain) Button(onClick = model::acknowledge, enabled = !state.stale && !state.loading && !state.busy, modifier = Modifier.weight(1f)) { Text("최신 목록 확인 후 계속") }
                        }
                    }
                }
            }
        }
    }
    choosing?.let { kind ->
        AlertDialog(onDismissRequest = { choosing = null }, title = { Text(when (kind) { "target" -> "편성 대상 간호사"; "status" -> "상태 선택"; else -> "간호사 필터" }) }, text = {
            LazyColumn {
                if (kind != "target") item { TextButton(onClick = { if (kind == "status") statusFilter = null else nurseFilter = null; choosing = null }) { Text("전체") } }
                if (kind == "status") items(listOf("SUBMITTED", "CONFIRMED", "REJECTED", "WITHDRAWN")) { s -> TextButton(onClick = { statusFilter = s; choosing = null }) { Text(statusLabel(s)) } }
                else {
                    val choices = if (kind == "target") eligible.filter { it.eligible } else eligible
                    if (choices.isEmpty()) item { Text("선택할 간호사가 없어요. 구성원·편성 대상을 확인해 주세요.") }
                    items(choices, key = { it.nurseId }) { nurse -> TextButton(onClick = { if (kind == "target") target = nurse.nurseId else nurseFilter = nurse.nurseId; choosing = null }) { Text(nurse.displayName) } }
                }
            }
        }, confirmButton = { TextButton(onClick = { choosing = null }) { Text("닫기") } })
    }
    if (submitConfirmation) AlertDialog(onDismissRequest = { submitConfirmation = false }, title = { Text("${offDayLabel(date)} 희망 오프를 제출할까요?") }, text = { Text("${if (model.admin) "${target?.let(::name)} 님 대신 입력해요. " else ""}${normalizedOffNote(note)?.let { "사유: $it. " } ?: ""}관리자가 확정해야 그날 근무가 빠져요.${if (late) " 마감 후 신청이라 확정 전에는 편성에 반영되지 않아요." else ""}") }, confirmButton = { TextButton(enabled = state.editable, onClick = { submitConfirmation = false; model.submit(date, if (model.admin) target else null, note) }) { Text("제출") } }, dismissButton = { TextButton(onClick = { submitConfirmation = false }) { Text("취소") } })
    decision?.let { (request, action) ->
        val label = actionLabel(action)
        AlertDialog(onDismissRequest = { decision = null },
            title = { Text("희망 오프를 ${label}하시겠습니까?") },
            text = { Text("${if (model.admin) "${name(request.nurseId)} · " else ""}${offDayLabel(request.date)}\n${decisionConsequence(action, request.status)}") },
            confirmButton = { TextButton(enabled = model.canDecide(request, action, now), onClick = { decision = null; model.decide(request.requestId, action) }) { Text(label) } },
            dismissButton = { TextButton(onClick = { decision = null }) { Text("취소") } })
    }
    if (policyConfirmation) AlertDialog(onDismissRequest = { policyConfirmation = false }, title = { Text("정책 저장") }, text = { Text("월 한도 ${limit}일, 전달 ${deadlineDay}일 마감으로 저장할까요? 기존 신청은 유지돼요.") }, confirmButton = { TextButton(enabled = state.editable, onClick = { policyConfirmation = false; model.savePolicy(limit, deadlineDay) }) { Text("저장") } }, dismissButton = { TextButton(onClick = { policyConfirmation = false }) { Text("취소") } })
}

private val WARD_ZONE: ZoneId = ZoneId.of("Asia/Seoul")
private val WEEKDAYS = listOf("월", "화", "수", "목", "금", "토", "일")
private fun weekday(date: LocalDate) = WEEKDAYS[date.dayOfWeek.value - 1]

/** "마감 : 2026/11/15 (일) 까지". The deadline instant is the end of that ward-local day, so one second earlier is still on it. */
internal fun offDeadlineLabel(deadline: String): String = runCatching {
    val day = Instant.parse(deadline).minusSeconds(1).atZone(WARD_ZONE).toLocalDate()
    "마감 : ${day.year}/${"%02d".format(day.monthValue)}/${"%02d".format(day.dayOfMonth)} (${weekday(day)}) 까지"
}.getOrDefault("마감 : $deadline")

/** "12월 5일 (토)" for a YYYY-MM-DD date. */
internal fun offDayLabel(date: String): String = runCatching { LocalDate.parse(date).let { "${it.monthValue}월 ${it.dayOfMonth}일 (${weekday(it)})" } }.getOrDefault(date)

/** "12/1 (화) 09:30" in the ward's local time, without seconds or zone names. */
private fun displayInstant(value: String): String = runCatching {
    val t = Instant.parse(value).atZone(WARD_ZONE)
    "${t.monthValue}/${t.dayOfMonth} (${weekday(t.toLocalDate())}) ${DateTimeFormatter.ofPattern("HH:mm").format(t)}"
}.getOrDefault(value)

private fun decisionConsequence(action: String, status: String) = when {
    action == "confirm" -> "확정하면 그날은 근무가 배치되지 않아요. 초안은 다시 확인해야 해요."
    action == "reject" -> "반려하면 간호사에게 반려로 표시되고, 그날은 희망으로도 반영되지 않아요."
    status == "CONFIRMED" -> "확정을 철회하면 그날도 근무를 배치할 수 있어요. 초안은 다시 확인해야 해요."
    else -> "철회하면 그날을 다시 신청할 수 있어요."
}
internal fun statusLabel(value: String) = when (value) { "SUBMITTED" -> "신청"; "CONFIRMED" -> "확정"; "REJECTED" -> "반려"; "WITHDRAWN" -> "철회"; else -> value }
private fun statusTone(value: String) = when (value) { "CONFIRMED" -> Tone.Success; "REJECTED" -> Tone.Danger; "WITHDRAWN" -> Tone.Muted; else -> Tone.Warning }
private fun actionLabel(value: String) = when (value) { "confirm" -> "확정"; "reject" -> "반려"; else -> "철회" }
