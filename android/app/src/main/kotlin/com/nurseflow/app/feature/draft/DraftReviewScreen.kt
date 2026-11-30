package com.nurseflow.app.feature.draft

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.network.DraftSlot
import com.nurseflow.app.core.network.RuleDiagnosticDto
import com.nurseflow.app.core.network.UnfilledItemDto

private val readinessLabels = mapOf("COMPLETE" to "설정됨", "DEFAULT" to "기본값 사용", "WARNING" to "주의", "MISSING" to "필수 설정 없음")
private val shortageReasons = mapOf("NO_SENIOR" to "가용 선임이 없어요", "MONTHLY_CAPACITY" to "이 달 선임 근무일이 모자라요", "SAME_DAY" to "같은 시간 선임 칸이 선임 수보다 많아요")

@Composable
fun DraftReviewScreen(wardName: String, model: DraftReviewViewModel, onBack: () -> Unit, onForbidden: () -> Unit) {
    val s by model.state.collectAsStateWithLifecycle()
    val activity = generateSequence(LocalContext.current) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()
    DisposableEffect(model) { model.activate(); onDispose { if (activity?.isChangingConfigurations != true) model.deactivate() } }
    LaunchedEffect(s.forbidden) { if (s.forbidden) onForbidden() }
    var month by rememberSaveable(s.month) { mutableStateOf(s.month) }
    var preserve by rememberSaveable { mutableStateOf(true) }
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    // Leaving while a write's outcome is unknown would drop the recovery; the admin must resolve it here.
    val canLeave = !s.busy && s.pendingStart == null && s.pendingConfirm == null
    BackHandler { if (canLeave) onBack() }
    fun teamOf(slot: DraftSlot) = slot.teamId?.let { s.teams[it] ?: "삭제된 팀" }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row {
            TextButton(onClick = onBack, enabled = canLeave) { Text("뒤로") }
            TextButton(onClick = model::reload, enabled = !s.busy && !s.loading && !s.running) { Text("새로고침") }
        }
        Text("$wardName · 근무표 초안", style = MaterialTheme.typography.titleLarge)
        Text("초안은 확정 전까지 간호사에게 공개되지 않아요. 배치 가능 여부와 확정은 서버가 최종 판단해요. 여러 칸을 한 번에 바꾸는 편집은 웹에서 해 주세요.")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(month, { month = it }, label = { Text("대상 월 (YYYY-MM)") }, singleLine = true, enabled = !s.locked, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { model.selectMonth(month) }, enabled = !s.locked) { Text("월 조회") }
        }
        if (s.loading || s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        s.notice?.let { Text(it, color = if (s.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }
        if (s.violations.isNotEmpty()) Diagnostics("서버가 알려 준 사유", s.violations)
        s.published?.let { p ->
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                Text("${p.month} 근무표를 공개했어요", style = MaterialTheme.typography.titleMedium)
                Text("공개 revision ${p.revision}. 내 병동의 공개 근무표에서 간호사에게 보이는 내용을 확인해 주세요.")
                TextButton(onClick = model::clearPublished) { Text("닫기") }
            } }
        }
        s.pendingStart?.let {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                Text("자동배치 시작 요청의 결과를 받지 못했어요. 같은 요청을 다시 보내면 등록된 작업을 찾아 이어서 보여 줘요(중복으로 시작되지 않아요).")
                Button(onClick = model::recoverGeneration, enabled = !s.busy && !s.loading) { Text("같은 시작 요청으로 확인") }
            } }
        }
        s.pendingConfirm?.let {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                Text("확정 요청의 결과를 받지 못했어요. 이미 공개됐을 수 있어 편집을 잠가 두었어요. 같은 요청을 다시 보내면 처음 결과를 돌려받아요(두 번 공개되지 않아요).")
                Button(onClick = model::recoverConfirm, enabled = !s.busy) { Text("같은 확정 요청으로 확인") }
            } }
        }
        if (s.pendingStart == null && s.pendingConfirm == null && (s.uncertain || s.conflict)) {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                Text(if (s.conflict) "다른 변경이 먼저 저장돼 요청을 보내지 않았어요. 최신 근무표를 확인한 뒤 다시 편집해 주세요." else "요청이 처리됐을 수 있어요. 최신 근무표에서 결과를 확인한 뒤 편집을 재개해 주세요.")
                Button(onClick = model::acknowledge, enabled = !s.loading && !s.busy) { Text("최신 근무표를 확인했어요") }
            } }
        }
        if (!s.loading && s.noDraft && !s.forbidden) Text("${s.month} 초안이 없어요. 웹 관리자 화면에서 초안을 만든 뒤 여기서 검토할 수 있어요.")
        val roster = s.roster ?: return@Column
        val slots = roster.slots.sortedWith(compareBy<DraftSlot> { it.date }.thenBy { it.startAt }.thenBy { it.shiftCode }.thenBy { it.slotId })
        Text("${roster.month} 초안 · revision ${roster.revision}", style = MaterialTheme.typography.titleMedium)
        Text("필요 ${roster.staffing.required} · 배정 ${roster.staffing.assigned} · 미충원 ${roster.staffing.unfilled}" + (roster.staffing.seniorUnfilled?.takeIf { it > 0 }?.let { " (선임 $it)" } ?: "") + " · 고정 ${slots.count { it.assignment?.locked == true }}")
        if (roster.needsRevalidation) Text("근무 유형이 바뀌어 이 초안은 다시 검증이 필요해요.")

        // Generation
        Text("자동배치", style = MaterialTheme.typography.titleMedium)
        s.job?.let { job ->
            Text("상태: ${jobLabels[job.status] ?: job.status}" + (job.progressPercent?.takeIf { job.status !in setOf("CANCELLED", "FAILED") }?.let { " · $it%" } ?: ""))
            if (s.running) LinearProgressIndicator(progress = { (job.progressPercent ?: 0) / 100f }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "자동배치 진행률" })
        }
        if (s.running) {
            Text("진행 중에는 초안을 편집할 수 없어요. 취소하면 기존 배정은 바뀌지 않아요.")
            OutlinedButton(onClick = model::cancelGeneration, enabled = !s.busy) { Text("자동배치 취소") }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(preserve, { preserve = it }, enabled = !s.locked); Text("고정한 배치 유지") }
            Button(onClick = { asking = "generate" }, enabled = !s.locked && slots.isNotEmpty()) { Text("자동배치 시작") }
        }

        // Selected slot
        s.selectedSlot?.let { slot -> SlotPanel(slot, teamOf(slot), s, model) }

        Text("근무 칸", style = MaterialTheme.typography.titleMedium)
        if (slots.isEmpty()) Text("근무 칸이 없어요. 근무 설정에서 필요 인원을 먼저 정해 주세요.")
        slots.groupBy { it.date }.forEach { (date, daySlots) ->
            Text(date, style = MaterialTheme.typography.labelLarge)
            daySlots.forEach { slot ->
                val team = teamOf(slot)
                val label = "$date ${team?.let { "$it " } ?: ""}${slot.shiftCode} ${slot.assignment?.displayName ?: "미충원"}${if (slot.seniorRequired) " 선임 필수" else ""}${if (slot.assignment?.locked == true) " 고정" else ""}"
                OutlinedButton(
                    onClick = { model.selectSlot(if (slot.slotId == s.selectedSlotId) null else slot.slotId) }, enabled = !s.running,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = label; selected = slot.slotId == s.selectedSlotId },
                ) { Text("${slot.shiftCode}${team?.let { " · $it" } ?: ""} · ${slot.assignment?.displayName ?: "미충원"}${if (slot.assignment?.locked == true) " · 고정" else ""}${if (slot.seniorRequired) " · 선임" else ""}") }
            }
        }

        // Pre-confirm review
        if (!s.running) ReviewSection(s, model, onAskConfirm = { asking = "confirm" }, teamName = { id -> id?.let { s.teams[it] ?: "삭제된 팀" } })
    }
    when (asking) {
        "generate" -> AlertDialog(onDismissRequest = { asking = null }, title = { Text("자동배치 시작") },
            text = { Text(if (preserve) "고정한 칸을 제외한 기존 배정을 지우고 다시 배치해요. 결과는 비공개 초안으로만 저장돼요." else "고정 여부와 관계없이 기존 배정을 모두 지우고 다시 배치해요. 결과는 비공개 초안으로만 저장돼요.") },
            confirmButton = { TextButton(onClick = { asking = null; model.startGeneration(preserve) }) { Text("시작") } },
            dismissButton = { TextButton(onClick = { asking = null }) { Text("취소") } })
        "confirm" -> AlertDialog(onDismissRequest = { asking = null }, title = { Text("확정하고 공개") },
            text = { Text("${s.month} 근무표를 확정하면 간호사 달력에 바로 공개돼요. 서버가 필수 규칙과 확인 항목을 다시 계산해 다르면 거부해요.") },
            confirmButton = { TextButton(onClick = { asking = null; model.confirm() }) { Text("확정") } },
            dismissButton = { TextButton(onClick = { asking = null }) { Text("취소") } })
    }
}

@Composable
private fun Diagnostics(title: String, items: List<RuleDiagnosticDto>) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        items.forEach { d -> Text("${if (d.severity == "HARD") "필수 규칙" else "참고"} · ${d.affectedDate?.let { "$it " } ?: ""}${d.message}") }
    } }
}

@Composable
private fun SlotPanel(slot: DraftSlot, team: String?, s: DraftReviewState, model: DraftReviewViewModel) {
    var showBlocked by rememberSaveable(slot.slotId) { mutableStateOf(false) }
    val candidates = s.candidates?.takeIf { it.slotId == slot.slotId }?.items
    val allowed = candidates?.filter { it.allowed && it.nurseId != slot.assignment?.nurseId }.orEmpty()
    val blocked = candidates?.filter { !it.allowed && it.nurseId != slot.assignment?.nurseId }.orEmpty()
    Card(Modifier.fillMaxWidth().semantics { contentDescription = "선택한 근무 칸" }) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("${slot.date} ${slot.shiftCode}${team?.let { " · $it" } ?: ""}${if (slot.seniorRequired) " · 선임 필수" else ""}", style = MaterialTheme.typography.titleSmall)
        slot.assignment?.let { a ->
            Text("현재 배치: ${a.displayName}${if (a.locked) " · 고정" else ""}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = model::toggleLock, enabled = !s.locked) { Text(if (a.locked) "고정 해제" else "고정") }
                OutlinedButton(onClick = model::unassign, enabled = !s.locked) { Text("배정 해제") }
            }
        } ?: Text("미충원 칸이에요.")
        Text(if (slot.assignment != null) "다른 간호사로 바꾸기" else "배치할 간호사", style = MaterialTheme.typography.labelLarge)
        if (s.candidatesLoading) Text("후보 사유를 확인하고 있어요…")
        if (candidates != null && allowed.isEmpty()) Text("지금 배치 가능한 간호사가 없어요. 아래 불가 사유를 확인해 주세요.")
        allowed.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.displayName)
                    c.soft.forEach { Text("참고: ${it.message}", style = MaterialTheme.typography.bodySmall) }
                }
                Button(onClick = { model.assign(c.nurseId) }, enabled = !s.locked, modifier = Modifier.semantics { contentDescription = "${c.displayName} 배치" }) { Text("배치") }
            }
        }
        if (blocked.isNotEmpty()) {
            TextButton(onClick = { showBlocked = !showBlocked }) { Text("배치 불가 ${blocked.size}명 ${if (showBlocked) "숨기기" else "사유 보기"}") }
            if (showBlocked) blocked.forEach { c -> Text("${c.displayName}: ${c.hard.joinToString(" · ") { it.message }}", color = MaterialTheme.colorScheme.error) }
        }
        if (s.demoMode) Text("시연 모드 · 가상 간호사가 후보에 포함돼요.", style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { model.selectSlot(null) }) { Text("닫기") }
    } }
}

@Composable
private fun ReviewSection(s: DraftReviewState, model: DraftReviewViewModel, onAskConfirm: () -> Unit, teamName: (String?) -> String?) {
    s.precheck?.let { p ->
        Text("자동배치 전 점검", style = MaterialTheme.typography.titleMedium)
        Text(if (p.ready) "필수 설정이 있어 자동배치를 시작할 수 있어요." else "필수 설정이 빠져 자동배치가 거부돼요.")
        p.items.filter { it.status != "COMPLETE" }.sortedByDescending { it.blocking }.forEach { Text("${readinessLabels[it.status] ?: it.status} · ${it.message}") }
        p.seniorCoverage.filter { it.shortage }.forEach { c ->
            Text("선임 부족 예상 · ${c.teamName} ${c.shiftKind ?: "전체"}: ${c.reasons.joinToString(" · ") { shortageReasons[it] ?: it }}. 필요 ${c.requiredSeniorDays}일 · 가능 ${c.seniorShiftCapacity}일 (선임 ${c.availableSeniors}명)${c.firstShortDate?.let { " · 처음 부족한 날 $it" } ?: ""}")
        }
    }
    Text("확정 전 확인", style = MaterialTheme.typography.titleMedium)
    val c = s.check
    if (c == null) { Text(if (s.checkFailed) "확정 전 확인 항목을 불러오지 못해 확정할 수 없어요. 새로고침해 주세요." else "확인 항목을 불러오고 있어요…"); return }
    val enabled = !s.locked
    if (c.blockingViolations.isNotEmpty()) Diagnostics("필수 근무 규칙 위반 ${c.blockingViolations.size}건 · 확인해도 확정할 수 없어요", c.blockingViolations)
    AckGroup("일반 미충원", "general", c.generalUnfilled.items, s, model, enabled, teamName)
    AckGroup("선임 미충원", "senior", c.seniorUnfilled.items, s, model, enabled, teamName)
    if (c.hourShortfalls.count > 0) {
        Text("목표시간 미달 ${c.hourShortfalls.count}명 · 합계 ${draftHours(c.hourShortfalls.totalShortfallMinutes)}", style = MaterialTheme.typography.titleSmall)
        CheckRow("목표시간 미달 모두 확인", hourAckIds(c).all { it in s.ackedHours }, enabled) { model.setGroup("hours", it) }
        c.hourShortfalls.items.forEach { h ->
            CheckRow("${h.displayName} 목표 ${draftHours(h.targetMinutes)} · 환산 ${draftHours(h.creditMinutes)} · ${draftHours(h.shortfallMinutes)} 부족", hourKey(h.nurseId, h.shortfallMinutes) in s.ackedHours, enabled) { model.toggleHourAck(h.nurseId, h.shortfallMinutes) }
        }
    }
    if (c.generalUnfilled.count + c.seniorUnfilled.count + c.hourShortfalls.count == 0 && c.blockingViolations.isEmpty()) Text("확인할 미충원이나 목표시간 미달이 없어요.")
    if (s.pendingConfirm == null) {
        Button(onClick = onAskConfirm, enabled = enabled && s.confirmReady) { Text("확정하고 공개") }
        if (!s.confirmReady && c.confirmable && c.blockingViolations.isEmpty()) Text("모든 항목을 확인하면 확정할 수 있어요.")
    }
}

@Composable
private fun AckGroup(title: String, group: String, items: List<UnfilledItemDto>, s: DraftReviewState, model: DraftReviewViewModel, enabled: Boolean, teamName: (String?) -> String?) {
    if (items.isEmpty()) return
    Text("$title ${items.size}칸", style = MaterialTheme.typography.titleSmall)
    CheckRow("$title 모두 확인", items.all { it.slotId in s.ackedSlots }, enabled) { model.setGroup(group, it) }
    items.forEach { i -> CheckRow("${i.date} ${teamName(i.teamId)?.let { "$it " } ?: ""}${i.shiftCode} · ${i.message}", i.slotId in s.ackedSlots, enabled) { model.toggleSlotAck(i.slotId) } }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Checkbox(checked, onChange, enabled = enabled, modifier = Modifier.semantics { contentDescription = label })
        Text(label, Modifier.weight(1f))
    }
}
