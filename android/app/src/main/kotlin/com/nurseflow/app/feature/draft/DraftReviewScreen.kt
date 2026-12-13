package com.nurseflow.app.feature.draft

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import com.nurseflow.app.core.ui.*
import com.nurseflow.app.ui.theme.NotoSansKr
import com.nurseflow.app.ui.theme.NurseFlowColors as C
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.network.DraftRoster
import com.nurseflow.app.core.network.DraftSlot
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import java.time.YearMonth
import com.nurseflow.app.core.network.RuleDiagnosticDto
import com.nurseflow.app.core.network.UnfilledItemDto

// Agreed type scale: 18 for screen and card titles, 15 for body, 13 for supporting text.
private val TitleStyle = TextStyle(fontFamily = NotoSansKr, fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, color = C.text)
private val SectionStyle = TextStyle(fontFamily = NotoSansKr, fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, color = C.text)
private val BodyStyle = TextStyle(fontFamily = NotoSansKr, fontSize = 14.sp, lineHeight = 20.sp, color = C.text)
private val CaptionStyle = TextStyle(fontFamily = NotoSansKr, fontSize = 12.sp, lineHeight = 16.sp, color = C.secondary)

/** The redesign's card (white, hairline border, 16dp corners) around a screen section; content keeps its own column. */
@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(C.surface).border(1.dp, C.border, RoundedCornerShape(16.dp))) { content() }
}

private val readinessLabels = mapOf("COMPLETE" to "설정됨", "DEFAULT" to "기본값 사용", "WARNING" to "확인 필요", "MISSING" to "설정 필요")
private val shortageReasons = mapOf("NO_SENIOR" to "근무할 수 있는 선임이 없어요", "MONTHLY_CAPACITY" to "이 달 선임 근무일이 모자라요", "SAME_DAY" to "같은 시간 선임 칸이 선임 수보다 많아요")
private val kindLabels = mapOf("DAY" to "Day", "EVENING" to "Evening", "NIGHT" to "Night")

/**
 * Admin review of a draft: find the problem slots, fix them by date or in the nurse × date grid, then publish.
 * The next action is always the one primary button on screen; details open only when asked for.
 */
@Composable
fun DraftReviewScreen(wardName: String, model: DraftReviewViewModel, onBack: () -> Unit, onForbidden: () -> Unit, onScheduleSettings: ((month: String) -> Unit)? = null) {
    val s by model.state.collectAsStateWithLifecycle()
    val activity = generateSequence(LocalContext.current) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()
    DisposableEffect(model) { model.activate(); onDispose { if (activity?.isChangingConfigurations != true) model.deactivate() } }
    LaunchedEffect(s.forbidden) { if (s.forbidden) onForbidden() }
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    var onlyProblems by rememberSaveable { mutableStateOf(false) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    // A confirm waiting to be recovered, or one that published, is handled on the screen, not in the dialog.
    LaunchedEffect(s.published, s.pendingConfirm, s.busy) {
        if (asking == "confirm" && (s.published != null || (s.pendingConfirm != null && !s.busy))) asking = null
    }
    // Leaving while a write's outcome is unknown would drop the recovery; the admin must resolve it here.
    val canLeave = !s.busy && s.pendingStart == null && s.pendingConfirm == null
    BackHandler { if (canLeave) onBack() }
    fun teamOf(teamId: String?) = teamId?.let { s.teams[it] ?: "삭제된 팀" }
    val roster = s.roster
    val placed = roster?.slots?.any { it.assignment != null } == true
    val problems = if (roster != null && s.checkFor == s.etag) draftProblems(s.check, roster, s.affected) else emptyList()
    val publishedHere = s.published?.takeIf { it.month == s.month }
    val step = draftStep(roster, s.running, asking == "confirm", publishedHere != null && roster == null)
    val badge = when { publishedHere != null && roster == null -> "공개됨"; s.revising -> "수정 중"; roster != null -> "작성 중"; s.canRevise -> "공개됨"; s.noDraft -> "초안 없음"; else -> null }
    val changed = s.changedSlots
    val monthNumber = s.month.takeLast(2).toIntOrNull() ?: 0

    Column(Modifier.fillMaxSize().background(C.canvas)) {
    // Month header like the other tabs: ward caption, arrows, month, the stage badge and a refresh.
    Row(Modifier.fillMaxWidth().background(C.surface).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { model.selectMonth(moveDraftMonth(s.month, -1)) }, enabled = !s.locked, modifier = Modifier.semantics { contentDescription = "이전 달" }) { NfIcon(NfIcons.back, if (s.locked) C.borderStrong else C.secondary) }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(wardName, style = CaptionStyle, color = C.muted, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${draftMonthLabel(s.month)} 근무표 검토", style = TitleStyle, modifier = Modifier.semantics { heading() })
                badge?.let { NfBadge(it, when (it) { "공개됨" -> Tone.Success; "수정 중" -> Tone.Info; "작성 중" -> Tone.Warning; else -> Tone.Muted }) }
            }
        }
        IconButton(onClick = { model.selectMonth(moveDraftMonth(s.month, 1)) }, enabled = !s.locked, modifier = Modifier.semantics { contentDescription = "다음 달" }) { NfIcon(NfIcons.chevron, if (s.locked) C.borderStrong else C.secondary) }
    }
    NfDivider()
    if (s.loading || s.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = C.brand, trackColor = C.brandSoft)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NfCard(padding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (step < draftSteps.size) Text("단계 ${step + 1}/${draftSteps.size} · ${draftSteps[step]}", style = SectionStyle, color = C.brandDeep,
                    modifier = Modifier.weight(1f).semantics { contentDescription = "지금 단계: ${draftSteps[step]}" })
                else Text("공개 완료", style = SectionStyle, color = C.success, modifier = Modifier.weight(1f))
                TextButton(onClick = model::reload, enabled = !s.busy && !s.loading && !s.running && s.offBusy == null) { Text("새로고침", color = C.brand) }
            }
            NfStepBar(draftSteps, step)
        }
        s.notice?.takeIf { asking != "confirm" }?.let { NfNote(it, tone = if (s.error) Tone.Danger else Tone.Info) }
        if (s.violations.isNotEmpty() && asking != "confirm") Diagnostics("처리하지 못한 이유", s.violations)

        s.pendingStart?.let {
            NoticeCard("자동배치가 시작됐는지 확인이 필요해요", "응답을 받지 못해 편집을 잠시 막아 두었어요. 아래 버튼을 누르면 이미 시작된 배치를 찾아 이어서 보여 줘요. 두 번 시작되지 않아요.") {
                Button(onClick = model::recoverGeneration, enabled = !s.busy && !s.loading) { Text("자동배치 결과 다시 확인") }
            }
        }
        s.pendingConfirm?.takeIf { !s.busy }?.let {
            NoticeCard("근무표가 공개됐는지 확인이 필요해요", "응답을 받지 못해 편집과 월 이동을 잠시 막아 두었어요. 아래 버튼을 누르면 처음 요청의 결과를 다시 받아요. 두 번 공개되지 않아요.") {
                Button(onClick = model::recoverConfirm, enabled = !s.busy) { Text("확정 결과 다시 확인") }
            }
        }
        if (s.pendingStart == null && s.pendingConfirm == null && (s.uncertain || s.conflict)) {
            NoticeCard(
                if (s.conflict) "다른 곳에서 근무표가 먼저 바뀌었어요" else "방금 한 작업이 저장됐는지 확인이 필요해요",
                if (s.conflict) "최신 근무표를 불러왔어요. 바뀐 내용을 확인한 뒤 다시 해 주세요." else "이미 저장됐을 수 있어요. 최신 근무표에서 결과를 확인한 뒤 이어서 해 주세요.",
            ) { Button(onClick = model::acknowledge, enabled = !s.loading && !s.busy) { Text("최신 근무표를 확인했어요") } }
        }
        // Only the month that was published shows it; another month starts from its own state.
        publishedHere?.let { p ->
            NoticeCard("${draftMonthLabel(p.month)} 근무표를 공개했어요", "간호사 달력에 바로 보여요. 고칠 일이 생기면 \"공개본 수정\"으로 수정 초안을 만들어 고친 뒤 다시 공개해요.") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { model.selectMonth(moveDraftMonth(p.month, 1)) }, enabled = !s.locked) { Text("${draftMonthLabel(moveDraftMonth(p.month, 1)).substringAfter(' ')} 근무표 보기") }
                    if (s.canRevise) OutlinedButton(onClick = { model.clearPublished(); model.startRevision() }, enabled = !s.locked) { Text("공개본 수정") }
                    TextButton(onClick = model::clearPublished) { Text("닫기") }
                }
            }
        }
        // A published month: editing starts from a copy, so nurses keep the published roster until it is confirmed again.
        s.publishedRoster?.takeIf { s.canRevise && !s.loading && publishedHere == null }?.let { p ->
            NoticeCard("${monthNumber}월 근무표가 공개돼 있어요 (v${p.revision})", "${s.focusDay?.let { "${draftDayLabel(it)} 빈 칸을 채우려면 먼저 수정 초안을 만들어요. " } ?: "칸을 고치려면 수정 초안을 만들어요. "}공개본을 그대로 복사해 시작하고, 다시 확정하기 전까지 간호사에게는 지금 공개본이 보여요.") {
                Button(onClick = model::startRevision, enabled = !s.locked, modifier = Modifier.fillMaxWidth()) { Text("공개본 수정 시작") }
            }
        }
        if (!s.loading && s.noDraft && !s.canRevise && !s.forbidden && publishedHere == null) {
            NoticeCard("${monthNumber}월 초안이 아직 없어요", "근무 설정의 \"팀별 필요 인원\"에서 이 달 초안을 만들고 필요 인원을 넣어 주세요. 만들고 나면 여기서 자동배치하고 고쳐서 공개할 수 있어요.") {
                onScheduleSettings?.let { open -> Button(onClick = { open(s.month) }) { Text("근무 설정에서 초안 만들기") } }
            }
        }
        // Readiness: undecided preferred days off are settled before the first placement.
        if (!s.loading && (roster == null || (!placed && !s.running)) && !s.forbidden) PendingOffCard(s, model)
        if (roster == null) return@Column
        val slots = roster.slots.sortedWith(compareBy<DraftSlot> { it.date }.thenBy { it.startAt }.thenBy { it.shiftCode }.thenBy { it.slotId })
        if (slots.isEmpty()) {
            NoticeCard("필요 인원이 아직 없어요", "근무 설정에서 날짜·근무별 필요 인원을 채우면 여기서 자동배치하고 검토할 수 있어요.") {
                onScheduleSettings?.let { open -> Button(onClick = { open(s.month) }) { Text("필요 인원 입력하기") } }
            }
            return@Column
        }
        if (s.revising) RevisionCard(s, changed.size, onDiscard = { asking = "discard" })
        if (roster.needsRevalidation) Text("근무 유형이 바뀌어 배치를 다시 확인해야 해요.", style = BodyStyle)

        GenerationCard(s, placed, onStart = { asking = "generate" }, onCancel = model::cancelGeneration)
        // With nobody placed the slots stay visible, so an empty auto placement can be filled by hand.
        if (s.running) return@Column

        // Step 4: where things stand, and the one action that moves on.
        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val senior = roster.staffing.seniorUnfilled ?: 0
            NfCardHeader("배치 현황", trailing = { NfBadge("고정 ${slots.count { it.assignment?.locked == true }}", Tone.Muted) })
            NfMetricRow(Modifier.semantics(mergeDescendants = true) {
                contentDescription = "필요 ${roster.staffing.required} · 배치 ${roster.staffing.assigned} · 빈 칸 ${roster.staffing.unfilled}" + (if (senior > 0) " (선임 $senior)" else "")
            }) {
                NfMetric("필요", "${roster.staffing.required}", Modifier.weight(1f))
                NfMetric("배치", "${roster.staffing.assigned}", Modifier.weight(1f), tone = Tone.Brand)
                NfMetric("빈 칸", "${roster.staffing.unfilled}", Modifier.weight(1f), tone = if (roster.staffing.unfilled > 0) Tone.Warning else Tone.Success)
                NfMetric("선임 부족", "$senior", Modifier.weight(1f), tone = if (senior > 0) Tone.Danger else Tone.Muted)
            }
            if (roster.staffing.required > 0) LinearProgressIndicator(
                progress = { roster.staffing.assigned.toFloat() / roster.staffing.required }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = C.brand, trackColor = C.subtle, drawStopIndicator = {})
            NfPrimaryButton(if (s.revising) "재확정 전 확인" else "공개 전 확인", { model.openConfirm(); asking = "confirm" }, Modifier.fillMaxWidth(), enabled = !s.locked && s.check != null && s.checkFor == s.etag)
            Text(when {
                s.checkFailed -> "공개 전 확인 항목을 불러오지 못했어요. 새로고침해 주세요."
                s.revising -> "남은 빈 칸을 확인하고 ${monthNumber}월 근무표 새 버전을 공개해요."
                else -> "남은 빈 칸을 확인하고 ${monthNumber}월 근무표를 공개해요."
            },
                style = CaptionStyle, color = if (s.checkFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (placed) {
                NfDivider()
                NfSecondaryButton("근무 없는 날 OF로 채우기", model::fillOff, Modifier.fillMaxWidth(), enabled = !s.locked)
                Text("오프를 따로 적지 않고 만든 근무표라면, 근무·오프·휴가가 없는 날을 한 번에 OF로 채워요. 이미 정한 근무와 오프는 그대로예요.", style = CaptionStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } }

        // Two ways to edit: by date (calendar, slot by slot) or the whole month as a nurse × date grid like the web.
        var view by rememberSaveable { mutableStateOf("calendar") }
        NfSegmented(listOf("날짜별 보기", "간호사×날짜 표"), if (view == "grid") 1 else 0, { view = if (it == 1) "grid" else "calendar" },
            Modifier.testTag("view-switch"))
        if (view == "grid") DraftRosterGrid(s, model)
        else {
        // Calendar first: a marked date shows why it falls short, and its empty slot opens the placement panel below.
        ReviewCalendar(s.month, dayMarks(roster, problems), s.focusDay, enabled = !s.running) { model.selectDay(it) }
        s.focusDay?.let { day ->
            DayPanel(day, roster, dayShortages(roster, problems, day), s, ::teamOf,
                onSelect = { id -> model.selectSlot(if (id == s.selectedSlotId) null else id) }, onClose = { model.selectDay(null) })
        }
        }
        s.selectedSlot?.let { slot -> SlotPanel(slot, teamOf(slot.teamId), s, model, nextProblemSlot(problems, slot.slotId)) }
        ProblemCard(problems, s, ::teamOf) { id -> model.selectSlot(id) }
        if (s.revising) ChangedCard(slots.filter { it.slotId in changed }, s, ::teamOf) { id -> model.selectSlot(id) }
        if (placed) UnmetOffCard(unmetOffRequests(s.offRequests, roster), s, model::reload) { id -> model.selectSlot(id) }

        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("근무 칸", style = SectionStyle, modifier = Modifier.weight(1f).semantics { heading() })
            Text("문제 칸만 보기", style = CaptionStyle)
            Switch(onlyProblems, { onlyProblems = it }, modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = "문제 칸만 보기" })
        }
        val problemIds = problems.mapNotNull { it.slotId }.toSet()
        slots.filter { !onlyProblems || it.assignment == null || it.slotId in problemIds }.groupBy { it.date }.forEach { (date, daySlots) ->
            val totals = dayTotals(roster.slots, date)
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(if (totals.any { it.assigned < it.required }) C.danger else C.success))
                Text(draftDayLabel(date), style = SectionStyle, fontSize = 13.sp, modifier = Modifier.weight(1f))
                // Placed / required per shift code for the whole day, whatever the filter shows.
                Text(totals.joinToString(" · ") { "${it.code} ${it.assigned}/${it.required}" }, style = CaptionStyle,
                    color = if (totals.any { it.assigned < it.required }) C.danger else C.secondary,
                    modifier = Modifier.semantics { contentDescription = "${draftDayLabel(date)} 인원 " + totals.joinToString(" · ") { t -> "${t.code} ${t.assigned}/${t.required}" } })
            }
            daySlots.forEach { slot ->
                val team = teamOf(slot.teamId)
                val differs = slot.slotId in changed
                val label = "${draftDayLabel(date)} ${team?.let { "$it " } ?: ""}${slot.shiftCode} ${slot.assignment?.displayName ?: "빈 칸"}${if (slot.seniorRequired) " 선임 필요" else ""}${if (slot.assignment?.locked == true) " 고정" else ""}${if (differs) " 공개본과 다름" else ""}"
                val isSelected = slot.slotId == s.selectedSlotId
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .background(when { isSelected -> C.brandSoft; slot.assignment == null -> C.dangerSoft; else -> C.surface })
                        .border(1.dp, if (isSelected) C.brand else C.border, RoundedCornerShape(12.dp))
                        .clickable(enabled = !s.running, role = Role.Button) { model.selectSlot(if (isSelected) null else slot.slotId) }
                        .semantics(mergeDescendants = true) { contentDescription = label; selected = isSelected }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ShiftChip(slot.shiftCode)
                    Column(Modifier.weight(1f)) {
                        Text(slot.assignment?.displayName ?: "빈 칸", style = BodyStyle, fontWeight = FontWeight.Medium, color = if (slot.assignment == null) C.danger else C.text)
                        team?.let { Text(it, style = CaptionStyle) }
                    }
                    if (differs) NfBadge("변경", Tone.Info)
                    if (slot.seniorRequired) NfBadge("선임", Tone.Brand)
                    if (slot.assignment?.locked == true) NfBadge("고정", Tone.Muted)
                }
            }
        }

        TextButton(onClick = { showDetails = !showDetails }) { Text(if (showDetails) "자세한 점검 접기" else "자세한 점검 보기") }
        if (showDetails) DetailedChecks(s)
    }
    }
    when (asking) {
        "generate" -> GenerateDialog(s, placed, onDismiss = { asking = null }, onStart = { preserve -> asking = null; model.startGeneration(preserve) })
        "discard" -> AlertDialog(onDismissRequest = { asking = null }, title = { Text("수정을 취소할까요?") },
            text = { Text("이 수정 초안에서 고친 내용을 모두 버려요. 간호사에게는 지금 공개본(v${s.publishedRoster?.revision ?: "-"})이 그대로 보여요. 되돌릴 수 없어요.", style = BodyStyle) },
            confirmButton = { TextButton(onClick = { asking = null; model.discardRevision() }, enabled = !s.locked) { Text("수정 취소하고 공개본 유지") } },
            dismissButton = { TextButton(onClick = { asking = null }) { Text("계속 고치기") } })
        "confirm" -> ConfirmDialog(s, model, monthNumber, ::teamOf, onClose = { asking = null },
            onGoToSlot = { slotId -> asking = null; model.selectSlot(slotId) })
    }
}

/** Sunday-first month of the draft: an amber dot marks empty slots, a red one a placed slot breaking a rule. */
@Composable
private fun ReviewCalendar(month: String, marks: Map<String, DayMark>, focus: String?, enabled: Boolean, onSelect: (String?) -> Unit) {
    val ym = runCatching { YearMonth.parse(month) }.getOrNull() ?: return
    val toFix = marks.count { it.value != DayMark.OK }
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("날짜별 보기", style = SectionStyle, modifier = Modifier.weight(1f).semantics { heading() })
            if (toFix > 0) NfBadge("채울 날 ${toFix}일", Tone.Warning) else NfBadge("모두 채워짐", Tone.Success)
        }
        Text("점이 있는 날을 누르면 부족한 이유와 빈 칸이 보여요. 빈 칸을 눌러 간호사를 배치해요.", style = CaptionStyle)
        Row(Modifier.fillMaxWidth()) {
            listOf("일", "월", "화", "수", "목", "금", "토").forEachIndexed { i, d ->
                Text(d, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = CaptionStyle,
                    color = when (i) { 0 -> C.danger; 6 -> C.info; else -> C.muted })
            }
        }
        val lead = ym.atDay(1).dayOfWeek.value % 7
        val cells = List(lead) { null } + (1..ym.lengthOfMonth()).map { ym.atDay(it) }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                (0 until 7).forEach { i ->
                    val day = week.getOrNull(i)
                    Box(Modifier.weight(1f).padding(2.dp)) {
                        if (day != null) {
                            val key = day.toString()
                            val mark = marks[key]
                            val isFocus = key == focus
                            Column(
                                Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                                    .background(if (isFocus) C.brandSoft else Color.Transparent)
                                    .then(if (isFocus) Modifier.border(1.dp, C.brand, RoundedCornerShape(10.dp)) else Modifier)
                                    .clickable(enabled = enabled, role = Role.Button) { onSelect(if (isFocus) null else key) }
                                    .semantics {
                                        contentDescription = "${draftDayLabel(key)} " + when (mark) { DayMark.RULE -> "규칙 위반 있음"; DayMark.SHORT -> "인원 부족"; DayMark.OK -> "모두 배치됨"; null -> "근무 칸 없음" }
                                        selected = isFocus
                                    }
                                    .testTag("review-day-${day.dayOfMonth}")
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text("${day.dayOfMonth}", style = BodyStyle, fontWeight = if (isFocus) FontWeight.Bold else FontWeight.Medium,
                                    color = if (mark == null) C.muted else C.text)
                                Box(Modifier.size(6.dp).clip(CircleShape).background(when (mark) { DayMark.RULE -> C.danger; DayMark.SHORT -> C.warning; else -> Color.Transparent }))
                            }
                        }
                    }
                }
            }
        }
    } }
}

/** The picked date: placed/required per shift, then each slot to fix with the reason it falls short. */
@Composable
private fun DayPanel(date: String, roster: DraftRoster, shortages: List<DayShortage>, s: DraftReviewState, teamOf: (String?) -> String?,
                     onSelect: (String) -> Unit, onClose: () -> Unit) {
    val totals = dayTotals(roster.slots, date)
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(draftDayLabel(date), style = SectionStyle, modifier = Modifier.weight(1f).semantics { heading() })
            TextButton(onClick = onClose) { Text("닫기", color = C.brand) }
        }
        if (totals.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            totals.forEach { t ->
                Row(Modifier.clip(RoundedCornerShape(8.dp)).background(if (t.assigned < t.required) C.dangerSoft else C.successSoft).padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ShiftChip(t.code, size = 20.dp)
                    Text("${t.assigned}/${t.required}", style = CaptionStyle, fontWeight = FontWeight.Bold, color = if (t.assigned < t.required) C.danger else C.success)
                }
            }
        }
        if (shortages.isEmpty()) Text(if (totals.isEmpty()) "이 날은 필요한 근무 칸이 없어요." else "이 날은 필요한 칸이 모두 채워졌어요.", style = BodyStyle)
        shortages.forEach { item ->
            val slot = item.slot
            val isSelected = slot.slotId == s.selectedSlotId
            val who = slot.assignment?.displayName ?: "빈 칸"
            NfItemRow(listOfNotNull(teamOf(slot.teamId), who).joinToString(" · "), subtitle = item.reason, subtitleColor = C.danger,
                selected = isSelected, onClick = { onSelect(slot.slotId) }, enabled = !s.running,
                description = "${slot.shiftCode} ${teamOf(slot.teamId) ?: ""} $who${if (slot.seniorRequired) " 선임 필요" else ""}. ${item.reason}",
                leading = { ShiftChip(slot.shiftCode) },
                trailing = {
                    if (slot.seniorRequired) NfBadge("선임", Tone.Danger)
                    Text(if (slot.assignment == null) "배치" else "고치기", style = BodyStyle, color = C.brand, fontWeight = FontWeight.Medium)
                })
        }
    } }
}

/** Where a revision stands: which version nurses see, how much differs, and the way back to the published roster. */
@Composable
private fun RevisionCard(s: DraftReviewState, changedCount: Int, onDiscard: () -> Unit) {
    val roster = s.roster ?: return
    val published = s.publishedRoster ?: return
    Card(Modifier.fillMaxWidth().semantics { contentDescription = "수정 초안 상태" }) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("수정 초안 v${roster.revision}", style = SectionStyle, modifier = Modifier.semantics { heading() })
        Text("간호사에게는 공개본 v${published.revision}이 그대로 보여요. 다시 확정하기 전까지 바뀌지 않아요.", style = BodyStyle)
        Text(when {
            s.publishedSlots == null -> "공개본을 불러오지 못해 달라진 칸을 표시하지 못했어요. 새로고침해 주세요."
            changedCount == 0 -> "아직 공개본과 달라진 칸이 없어요."
            else -> "공개본과 다른 칸 ${changedCount}개 (● 표시)"
        }, style = CaptionStyle, color = if (s.publishedSlots == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = onDiscard, enabled = !s.locked) { Text("수정 취소하고 공개본으로 되돌리기") }
    } }
}

/** The revision's changes against the published roster, so the admin can look them over before publishing again. */
@Composable
private fun ChangedCard(changed: List<DraftSlot>, s: DraftReviewState, teamOf: (String?) -> String?, onSelect: (String) -> Unit) {
    if (changed.isEmpty()) return
    Card(Modifier.fillMaxWidth().semantics { contentDescription = "공개본과 다른 칸" }) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NfCardHeader("공개본과 다른 칸 ${changed.size}개", "다시 공개하면 이 칸을 맡은 간호사에게 변경으로 표시돼요.", trailing = { NfBadge("변경", Tone.Info) })
        changed.forEach { slot ->
            val text = "${draftDayLabel(slot.date)}${teamOf(slot.teamId)?.let { " · $it" } ?: ""} · ${slot.shiftCode} · ${slot.assignment?.displayName ?: "빈 칸"}"
            NfItemRow(slot.assignment?.displayName ?: "빈 칸", subtitle = "${draftDayLabel(slot.date)}${teamOf(slot.teamId)?.let { " · $it" } ?: ""}",
                selected = slot.slotId == s.selectedSlotId, onClick = { onSelect(slot.slotId) }, enabled = !s.running, description = "$text 공개본과 다름",
                leading = { ShiftChip(slot.shiftCode) }, trailing = { NfIcon(NfIcons.chevron, C.muted, 18.dp) })
        }
    } }
}

@Composable
private fun PendingOffCard(s: DraftReviewState, model: DraftReviewViewModel) {
    if (s.offFailed && s.offRequests == null) {
        NoticeCard("희망 오프를 불러오지 못했어요", "새로고침하면 다시 불러와요.") { NfSecondaryButton("다시 불러오기", model::reload, enabled = !s.loading) }
        return
    }
    val pending = pendingOffRequests(s.offRequests)
    if (pending.isEmpty()) return
    val names = s.nurses.associate { it.nurseId to it.displayName }
    // Asked before either decision: a confirmed day blocks placement and a rejection is shown to the nurse.
    var asking by remember { mutableStateOf<Pair<com.nurseflow.app.core.network.OffRequest, Boolean>?>(null) }
    asking?.let { (r, confirm) ->
        val name = names[r.nurseId] ?: "편성 대상이 아닌 간호사"
        AlertDialog(onDismissRequest = { asking = null },
            title = { Text(if (confirm) "희망 오프를 확정하시겠습니까?" else "희망 오프를 반려하시겠습니까?") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("$name · ${draftDayLabel(r.date)}", style = BodyStyle, fontWeight = FontWeight.Bold)
                Text(if (confirm) "확정하면 그날은 근무가 배치되지 않아요." else "반려하면 간호사에게 반려로 표시되고, 그날은 희망으로도 반영되지 않아요.", style = BodyStyle)
            } },
            confirmButton = { TextButton(onClick = { asking = null; model.decideOff(r.requestId, confirm) }, enabled = !s.locked && s.offBusy == null) { Text(if (confirm) "확정" else "반려") } },
            dismissButton = { TextButton(onClick = { asking = null }) { Text("취소") } })
    }
    Card(Modifier.fillMaxWidth().semantics { contentDescription = "검토할 희망 오프" }) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NfCardHeader("검토할 희망 오프 ${pending.size}건", "확정한 날은 배치하지 않고, 확정하지 않은 희망은 가능한 만큼만 지켜요. 자동배치 전에 정해 두면 결과가 더 정확해요.",
            trailing = { NfBadge("확인 필요", Tone.Warning) })
        pending.forEach { r ->
            val name = names[r.nurseId] ?: "편성 대상이 아닌 간호사"
            val who = "$name · ${draftDayLabel(r.date)}${if (r.afterDeadline) " · 마감 뒤 요청" else ""}"
            val enabled = !s.locked && s.offBusy == null
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, C.border, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NfAvatar(name, 34.dp)
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(name, style = BodyStyle, fontWeight = FontWeight.Bold, maxLines = 1)
                            if (r.afterDeadline) NfBadge("마감 뒤", Tone.Warning)
                            if (r.source == "ADMIN") NfBadge("대신 신청", Tone.Muted)
                        }
                        Text(draftDayLabel(r.date), style = CaptionStyle)
                    }
                    OffDecision("반려", false, enabled, "$who 희망 오프 반려") { asking = r to false }
                    OffDecision("확정", true, enabled, "$who 희망 오프 확정") { asking = r to true }
                }
                r.note?.let { Text("사유 · $it", style = CaptionStyle, color = C.text, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(C.subtle).padding(horizontal = 10.dp, vertical = 6.dp)) }
            }
        }
    } }
}

/** Compact confirm/reject pill kept on the request's own row so the list stays one line per request. */
@Composable
private fun OffDecision(text: String, primary: Boolean, enabled: Boolean, description: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.heightIn(min = 40.dp).widthIn(min = 52.dp).clip(shape)
            .background(if (!enabled) C.subtle else if (primary) C.brand else C.surface)
            .border(1.dp, if (primary && enabled) C.brand else C.borderStrong, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.titleSmall, color = if (!enabled) C.muted else if (primary) Color.White else C.text) }
}

@Composable
private fun UnmetOffCard(unmet: List<UnmetOff>, s: DraftReviewState, onRetry: () -> Unit, onSelect: (String) -> Unit) {
    // Without the list nobody can tell whether every request was kept: say so instead of showing nothing.
    if (s.offFailed && s.offRequests == null) {
        NoticeCard("반영하지 못한 희망 오프", "희망 오프를 불러오지 못해 배치에 반영됐는지 확인할 수 없어요.") { NfSecondaryButton("다시 불러오기", onRetry, enabled = !s.loading) }
        return
    }
    if (unmet.isEmpty()) return
    val names = s.nurses.associate { it.nurseId to it.displayName }
    val confirmed = unmet.count { it.request.status == "CONFIRMED" }
    Card(Modifier.fillMaxWidth().semantics { contentDescription = "반영하지 못한 희망 오프" }) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NfCardHeader("반영하지 못한 희망 오프 ${unmet.size}건",
            if (confirmed > 0) "확정한 희망 오프와 겹친 배치 ${confirmed}건은 공개할 수 없어요. 배치를 바꿔 주세요." else "희망한 날에 근무가 배치됐어요. 바꿀 수 있으면 칸을 눌러 다른 간호사로 바꿔 주세요.",
            trailing = { if (confirmed > 0) NfBadge("공개 차단 $confirmed", Tone.Danger) })
        unmet.forEach { u ->
            val name = names[u.request.nurseId] ?: u.slot.assignment?.displayName ?: "간호사"
            val text = "${draftDayLabel(u.request.date)} · $name · ${u.slot.shiftCode}"
            val isConfirmed = u.request.status == "CONFIRMED"
            NfItemRow(name, subtitle = draftDayLabel(u.request.date), onClick = { onSelect(u.slot.slotId) }, enabled = !s.running,
                selected = u.slot.slotId == s.selectedSlotId, description = "$text ${if (isConfirmed) "확정 희망 오프" else "희망 오프"}",
                leading = { ShiftChip(u.slot.shiftCode) }, trailing = { NfBadge(if (isConfirmed) "확정 희망 오프" else "희망 오프", if (isConfirmed) Tone.Danger else Tone.Warning) })
        }
    } }
}

@Composable
private fun NoticeCard(title: String, body: String, actions: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = SectionStyle, modifier = Modifier.semantics { heading() })
        Text(body, style = BodyStyle, color = C.secondary)
        actions()
    } }
}

@Composable
private fun Diagnostics(title: String, items: List<RuleDiagnosticDto>) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = SectionStyle)
        items.forEach { d ->
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NfBadge(if (d.severity == "HARD") "꼭 지킬 규칙" else "참고", if (d.severity == "HARD") Tone.Danger else Tone.Muted)
                Text("${d.affectedDate?.let { "${draftDayLabel(it)} " } ?: ""}${d.message}", style = BodyStyle, modifier = Modifier.weight(1f))
            }
        }
    } }
}

/** Step 3 as the main action before anyone is placed; afterwards a quiet "run again". */
@Composable
private fun GenerationCard(s: DraftReviewState, placed: Boolean, onStart: () -> Unit, onCancel: () -> Unit) {
    val roster = s.roster ?: return
    val blocking = s.precheck?.items?.filter { it.blocking && it.status == "MISSING" }.orEmpty()
    if (s.running) {
        val job = s.job
        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("자동배치하고 있어요", style = TitleStyle)
            LinearProgressIndicator(progress = { (job?.progressPercent ?: 0) / 100f }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "자동배치 진행률" })
            Text(if (job?.status == "QUEUED") "곧 시작해요. 진행 중에는 초안을 고칠 수 없어요." else "${job?.progressPercent ?: 0}% 진행됐어요. 진행 중에는 초안을 고칠 수 없어요.", style = BodyStyle)
            OutlinedButton(onClick = onCancel, enabled = !s.busy) { Text("자동배치 취소") }
            Text("취소하면 기존 배치는 그대로 남아요.", style = CaptionStyle)
        } }
        return
    }
    if (!placed) {
        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("필요 인원 ${roster.staffing.required}칸을 자동으로 채워요", style = TitleStyle)
            Text("근무 규칙, 승인된 휴가와 희망 오프를 지키며 배치해요. 결과는 공개 전까지 관리자에게만 보여요.", style = BodyStyle, color = C.secondary)
            NfMetricRow {
                NfMetric("필요", "${roster.staffing.required}", Modifier.weight(1f), unit = "칸")
                NfMetric("배치", "${roster.staffing.assigned}", Modifier.weight(1f), unit = "칸")
                NfMetric("확정 희망 오프", "${s.offRequests?.count { it.status == "CONFIRMED" } ?: 0}", Modifier.weight(1f), tone = Tone.Brand, unit = "건")
            }
            if (blocking.isNotEmpty()) {
                NfNote("자동배치 전에 근무 설정에서 정할 항목이 있어요.\n" + blocking.joinToString("\n") { "· ${it.message}" }, tone = Tone.Danger)
            }
            NfPrimaryButton("자동배치 시작", onStart, Modifier.fillMaxWidth(), enabled = !s.locked && blocking.isEmpty())
            Text("자동배치 대신 아래 목록에서 칸을 골라 직접 배치할 수도 있어요.", style = CaptionStyle)
        } }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("배치를 처음부터 다시 하고 싶다면", style = CaptionStyle, modifier = Modifier.weight(1f))
            NfSecondaryButton("다시 자동배치", onStart, enabled = !s.locked && blocking.isEmpty())
        }
    }
}

@Composable
private fun GenerateDialog(s: DraftReviewState, placed: Boolean, onDismiss: () -> Unit, onStart: (Boolean) -> Unit) {
    var preserve by rememberSaveable { mutableStateOf(true) }
    val lockedCount = s.roster?.slots?.count { it.assignment?.locked == true } ?: 0
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (placed) "다시 자동배치할까요?" else "자동배치를 시작할까요?") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (placed) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(preserve, { preserve = it }); Text("고정한 배치는 그대로 두기", style = BodyStyle) }
            Text(when { !placed -> "빈 칸을 모두 자동으로 채워요."; preserve -> "고정한 ${lockedCount}칸을 빼고 지금 배치를 지운 뒤 다시 채워요."; else -> "고정 여부와 관계없이 지금 배치를 모두 지우고 다시 채워요." }, style = BodyStyle)
        } },
        confirmButton = { TextButton(onClick = { onStart(preserve) }) { Text("시작") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } })
}

/** Problems in working order, grouped by date so a long month reads as a list of days. Tapping one opens that slot below. */
@Composable
private fun ProblemCard(problems: List<DraftProblem>, s: DraftReviewState, teamOf: (String?) -> String?, onSelect: (String) -> Unit) {
    Card(Modifier.fillMaxWidth().semantics { contentDescription = "문제 칸" }) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val rules = problems.count { it.kind == ProblemKind.RULE }
        val seniors = problems.count { it.kind == ProblemKind.SENIOR }
        val slotProblems = problems.size - rules
        val blocking = s.check?.blockingViolations.orEmpty()
        if (problems.isEmpty() && blocking.isEmpty()) {
            NfCardHeader("문제 칸", trailing = { NfBadge("모두 채워짐", Tone.Success) })
            Text("비어 있는 칸이 없어요. 공개 전 확인으로 넘어가면 돼요.", style = BodyStyle, color = C.secondary)
            return@Column
        }
        NfCardHeader("문제 칸", if (rules > 0) "규칙 위반은 고치기 전에는 공개할 수 없어요." else if (seniors > 0) "선임이 필요한 빈 칸을 먼저 채워 주세요." else "빈 칸을 채우거나, 비워 둔 채 공개할 수도 있어요.")
        NfMetricRow {
            NfMetric("규칙 위반", "$rules", Modifier.weight(1f), tone = if (rules > 0) Tone.Danger else Tone.Muted)
            NfMetric("선임 필요", "$seniors", Modifier.weight(1f), tone = if (seniors > 0) Tone.Danger else Tone.Muted)
            NfMetric("빈 칸", "${slotProblems - seniors}", Modifier.weight(1f), tone = if (slotProblems - seniors > 0) Tone.Warning else Tone.Muted)
        }
        // Reasons the server blocks publishing on that no slot was named for (e.g. rest days against the next
        // published month) stay listed beside the slot-linked ones; a slot is never guessed from the date.
        val unlinked = unlinkedBlocking(s.check, s.affected)
        if (unlinked.isNotEmpty()) {
            Text(if (rules == 0) "꼭 고쳐야 할 규칙 위반 ${unlinked.size}건" else "칸으로 찾을 수 없는 공개 차단 사유 ${unlinked.size}건", style = SectionStyle, color = C.danger)
            unlinked.forEach { d -> Text("· ${d.affectedDate?.let { "${draftDayLabel(it)} " } ?: ""}${d.message}", style = BodyStyle) }
            Text(if (s.affected == null) "어느 칸이 어긋났는지 불러오지 못했어요. 새로고침해 주세요." else "특정 칸에 묶이지 않은 사유예요. 앞뒤 달 근무표와 함께 확인해 주세요.", style = CaptionStyle)
        }
        if (rules > 0) Text("꼭 고쳐야 할 규칙 위반 ${rules}건", style = SectionStyle, color = C.danger)
        problems.filter { it.kind == ProblemKind.RULE }.forEach { p -> ProblemRow(p, "규칙", "${draftDayLabel(p.date)} · ${p.message}", null, s, onSelect) }
        if (slotProblems > 0) Text("문제 칸 ${slotProblems}개", style = SectionStyle)
        var expanded by rememberSaveable { mutableStateOf(false) }
        val byDate = problems.filter { it.kind != ProblemKind.RULE }.groupBy { it.date }.toList()
        val shown = if (expanded) byDate else byDate.take(5)
        shown.forEach { (date, items) ->
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(draftDayLabel(date), style = SectionStyle, fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (items.any { it.kind == ProblemKind.SENIOR }) NfBadge("선임 ${items.count { it.kind == ProblemKind.SENIOR }}", Tone.Danger)
                NfBadge("${items.size}칸", Tone.Warning)
            }
            items.forEach { p ->
                ProblemRow(p, if (p.kind == ProblemKind.SENIOR) "선임 필요" else "빈 칸", "${draftDayLabel(p.date)}${teamOf(p.teamId)?.let { " · $it" } ?: ""} · ${p.shiftCode}", teamOf(p.teamId), s, onSelect)
            }
        }
        if (byDate.size > 5) TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text(if (expanded) "접기" else "나머지 ${byDate.size - 5}일 더 보기 (${byDate.drop(5).sumOf { it.second.size }}칸)", color = C.brand)
        }
    } }
}

@Composable
private fun ProblemRow(p: DraftProblem, kind: String, text: String, team: String?, s: DraftReviewState, onSelect: (String) -> Unit) {
    val id = p.slotId
    val tone = when (p.kind) { ProblemKind.GENERAL -> Tone.Warning; else -> Tone.Danger }
    NfItemRow(if (p.kind == ProblemKind.RULE) p.message else team ?: "팀 미지정",
        subtitle = if (p.kind == ProblemKind.RULE) draftDayLabel(p.date) else null,
        selected = id != null && id == s.selectedSlotId, onClick = { id?.let(onSelect) }, enabled = id != null && !s.running,
        description = "$text $kind",
        leading = { p.shiftCode?.let { ShiftChip(it) } ?: NfIcon(NfIcons.clock, C.danger, 22.dp) },
        trailing = { NfBadge(kind, tone) })
}

@Composable
private fun SlotPanel(slot: DraftSlot, team: String?, s: DraftReviewState, model: DraftReviewViewModel, next: String?) {
    var showBlocked by rememberSaveable(slot.slotId) { mutableStateOf(false) }
    val candidates = s.candidates?.takeIf { it.slotId == slot.slotId }?.items
    val allowed = candidates?.filter { it.allowed && it.nurseId != slot.assignment?.nurseId }.orEmpty()
    val blocked = candidates?.filter { !it.allowed && it.nurseId != slot.assignment?.nurseId }.orEmpty()
    Card(Modifier.fillMaxWidth().semantics { contentDescription = "선택한 근무 칸" }) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${draftDayLabel(slot.date)} ${slot.shiftCode}${team?.let { " · $it" } ?: ""}${if (slot.seniorRequired) " · 선임 필요" else ""}", style = SectionStyle)
        slot.assignment?.let { a ->
            Text("지금 배치: ${a.displayName}${if (a.locked) " · 고정" else ""}", style = BodyStyle)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = model::toggleLock, enabled = !s.locked) { Text(if (a.locked) "고정 해제" else "고정") }
                OutlinedButton(onClick = model::unassign, enabled = !s.locked) { Text("배치 해제") }
            }
            Text("고정한 배치는 다시 자동배치해도 바뀌지 않아요.", style = CaptionStyle)
        } ?: Text("아직 아무도 배치되지 않은 칸이에요.", style = BodyStyle)
        Text(if (slot.assignment != null) "다른 간호사로 바꾸기" else "배치할 간호사", style = SectionStyle)
        if (s.candidatesLoading) Text("배치할 수 있는 간호사를 확인하고 있어요…", style = CaptionStyle)
        if (candidates != null && allowed.isEmpty()) Text("지금 배치할 수 있는 간호사가 없어요. 아래 이유를 확인해 주세요.", style = BodyStyle)
        allowed.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.displayName, style = BodyStyle)
                    c.soft.forEach { Text("참고: ${it.message}", style = CaptionStyle) }
                }
                Button(onClick = { model.assign(c.nurseId) }, enabled = !s.locked, modifier = Modifier.semantics { contentDescription = "${c.displayName} 배치" }) { Text("배치") }
            }
        }
        if (blocked.isNotEmpty()) {
            TextButton(onClick = { showBlocked = !showBlocked }) { Text("배치할 수 없는 ${blocked.size}명 ${if (showBlocked) "숨기기" else "이유 보기"}") }
            if (showBlocked) BlockedCandidates(blocked)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (next != null) Button(onClick = { model.selectSlot(next) }, enabled = !s.locked) { Text("다음 문제 칸") }
            TextButton(onClick = { model.selectSlot(null) }) { Text("닫기") }
        }
    } }
}

/** Senior shortage and readiness detail behind one toggle; for reference only. */
@Composable
private fun DetailedChecks(s: DraftReviewState) {
    val p = s.precheck ?: run { Text("자세한 점검을 불러오지 못했어요.", style = CaptionStyle); return }
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("설정 점검", style = SectionStyle)
        val open = p.items.filter { it.status != "COMPLETE" }.sortedByDescending { it.blocking }
        if (open.isEmpty()) Text("모든 항목이 설정돼 있어요.", style = BodyStyle)
        open.forEach { Text("${readinessLabels[it.status] ?: it.status} · ${it.message}", style = BodyStyle) }
        val shortages = p.seniorCoverage.filter { it.shortage }
        if (shortages.isNotEmpty()) {
            Text("선임 부족 예상", style = SectionStyle)
            shortages.forEach { c ->
                Text("${c.teamName} ${c.shiftKind?.let { kindLabels[it] ?: it } ?: "전체"}: ${c.reasons.joinToString(" · ") { shortageReasons[it] ?: it }}. 필요 ${c.requiredSeniorDays}일 · 가능 ${c.seniorShiftCapacity}일 (선임 ${c.availableSeniors}명)${c.firstShortDate?.let { " · 처음 부족한 날 ${draftDayLabel(it)}" } ?: ""}", style = BodyStyle)
            }
            Text("부족이 없어도 휴식·연차 때문에 선임 칸이 빌 수 있어요. 참고용이라 공개를 막지 않아요.", style = CaptionStyle)
        }
    } }
}

/** Step 5: acknowledge what stays as it is, then publish. A refusal stays here with a way back to the problems. */
@Composable
private fun ConfirmDialog(s: DraftReviewState, model: DraftReviewViewModel, month: Int, teamOf: (String?) -> String?, onClose: () -> Unit, onGoToSlot: (String) -> Unit) {
    Dialog(onDismissRequest = { if (!s.busy) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().padding(16.dp).semantics { contentDescription = "확정 전 확인" }, shape = MaterialTheme.shapes.large) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (s.revising) "${draftMonthLabel(s.month)} 근무표를 다시 공개할까요?" else "${draftMonthLabel(s.month)} 근무표를 공개할까요?", style = TitleStyle, modifier = Modifier.semantics { heading() })
                Text(if (s.revising) "공개하면 간호사 달력이 이 버전으로 바뀌고 공개본(v${s.publishedRoster?.revision ?: "-"})과 달라진 날짜가 표시돼요. 남은 항목을 확인했다고 체크해 주세요."
                    else "공개하면 간호사 달력에 바로 보여요. 아래 남은 칸을 확인하고 체크해 주세요.", style = BodyStyle)
                val c = s.check
                if (c == null) Text(if (s.checkFailed) "확인 항목을 불러오지 못해 공개할 수 없어요. 새로고침해 주세요." else "확인 항목을 불러오고 있어요…", style = BodyStyle)
                else {
                    val enabled = !s.locked
                    if (c.blockingViolations.isNotEmpty()) Diagnostics("지켜야 하는 근무 규칙을 어긴 곳이 ${c.blockingViolations.size}곳 있어 공개할 수 없어요", c.blockingViolations)
                    AckGroup("선임 빈 칸", "senior", c.seniorUnfilled.items, s, model, enabled, teamOf)
                    AckGroup("빈 칸", "general", c.generalUnfilled.items, s, model, enabled, teamOf)
                    if (c.hourShortfalls.count > 0) {
                        val keys = hourAckIds(c)
                        AckBox("목표 시간 부족 ${c.hourShortfalls.count}명", "${keys.count { it in s.ackedHours }}/${keys.size} 확인", keys.all { it in s.ackedHours }, enabled,
                            "목표 시간 부족 모두 확인", { model.setGroup("hours", it) }, caption = "합계 ${draftHours(c.hourShortfalls.totalShortfallMinutes)} 부족") {
                            c.hourShortfalls.items.forEachIndexed { index, h ->
                                if (index > 0) NfDivider()
                                AckRow("${h.displayName} 목표 ${draftHours(h.targetMinutes)} · 환산 ${draftHours(h.creditMinutes)} · ${draftHours(h.shortfallMinutes)} 부족", hourKey(h.nurseId, h.shortfallMinutes) in s.ackedHours, enabled, { model.toggleHourAck(h.nurseId, h.shortfallMinutes) }) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(h.displayName, style = BodyStyle, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                        NfBadge("${draftHours(h.shortfallMinutes)} 부족", Tone.Warning)
                                    }
                                    Text("목표 ${draftHours(h.targetMinutes)} · 환산 ${draftHours(h.creditMinutes)}", style = CaptionStyle)
                                }
                            }
                        }
                    }
                    if (c.generalUnfilled.count + c.seniorUnfilled.count + c.hourShortfalls.count == 0 && c.blockingViolations.isEmpty()) Text("확인할 빈 칸이나 목표 시간 부족이 없어요.", style = BodyStyle)
                    if (!s.confirmReady && c.confirmable && c.blockingViolations.isEmpty() && !s.error) Text("모든 항목을 확인하면 공개할 수 있어요.", style = CaptionStyle)
                }
                // Only the publish request's own refusal; an earlier generation or save error is not a publish failure.
                val failure = s.confirmFailure?.takeIf { s.pendingConfirm == null }
                val failed = failure != null
                if (failure != null) {
                    Text("공개하지 못했어요. ${failure.message}", style = BodyStyle, color = MaterialTheme.colorScheme.error)
                    failure.violations.forEach { d ->
                        Text("· ${d.affectedDate?.let { "${draftDayLabel(it)} " } ?: ""}${d.message}", style = BodyStyle, color = MaterialTheme.colorScheme.error)
                        // Only a slot the server names for this rule on this date; a date alone never picks a slot.
                        slotForViolation(s.affected, d)?.let { id -> TextButton(onClick = { onGoToSlot(id) }, enabled = !s.busy) { Text("${draftDayLabel(d.affectedDate!!)} 칸 고치러 가기") } }
                    }
                }
                // A refusal leads back to the first slot it names; without a date it returns to the problem list.
                val firstRefused = if (failure != null) (failure.violations + c?.blockingViolations.orEmpty()).firstNotNullOfOrNull { slotForViolation(s.affected, it) } else null
                if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = { firstRefused?.let(onGoToSlot) ?: onClose() }, enabled = !s.busy) { Text(if (failed) "문제 칸으로 돌아가기" else "취소") }
                    Button(onClick = model::confirm, enabled = !s.locked && s.confirmReady) { Text(if (s.busy) "공개하는 중…" else if (s.revising) "${month}월 근무표 다시 공개하기" else "${month}월 근무표 공개하기") }
                }
            }
        }
    }
}

/** One acknowledgement group: a header with its "check all" box, the shared reason once, then one compact row per slot. */
@Composable
private fun AckGroup(title: String, group: String, items: List<UnfilledItemDto>, s: DraftReviewState, model: DraftReviewViewModel, enabled: Boolean, teamOf: (String?) -> String?) {
    if (items.isEmpty()) return
    val acked = items.count { it.slotId in s.ackedSlots }
    val messages = items.map { it.message }.distinct()
    AckBox("$title ${items.size}개", "$acked/${items.size} 확인", acked == items.size, enabled, "$title 모두 확인", { model.setGroup(group, it) },
        caption = messages.singleOrNull()?.let(::plainReason)) {
        items.forEachIndexed { index, i ->
            if (index > 0) NfDivider()
            val team = teamOf(i.teamId)
            AckRow("${draftDayLabel(i.date)} ${team?.let { "$it " } ?: ""}${i.shiftCode} · ${i.message}", i.slotId in s.ackedSlots, enabled, { model.toggleSlotAck(i.slotId) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(draftDayLabel(i.date), style = BodyStyle, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    team?.let { NfBadge(it, Tone.Muted) }
                    ShiftChip(i.shiftCode, size = 26.dp)
                }
                if (messages.size > 1) Text(plainReason(i.message), style = CaptionStyle)
            }
        }
    }
}

/** A bordered group in the publish check: title, progress badge and "check all" on top, rows below. */
@Composable
private fun AckBox(title: String, progress: String, all: Boolean, enabled: Boolean, allLabel: String, onAll: (Boolean) -> Unit, caption: String? = null, rows: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, C.border, shape)) {
        Column(Modifier.fillMaxWidth().background(C.subtle).padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = SectionStyle, modifier = Modifier.weight(1f).semantics { heading() })
                NfBadge(progress, if (all) Tone.Success else Tone.Warning)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(all, onAll, enabled = enabled, modifier = Modifier.semantics { contentDescription = allLabel })
                    Text("모두", style = CaptionStyle, color = C.text, modifier = Modifier.padding(end = 8.dp))
                }
            }
            caption?.let { Text(it, style = CaptionStyle) }
        }
        rows()
    }
}

@Composable
private fun AckRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(end = 12.dp)) {
        Checkbox(checked, onChange, enabled = enabled, modifier = Modifier.semantics { contentDescription = label })
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) { content() }
    }
}

/** Server reasons end in "…입니다." / "…습니다."; the dialog shows them as short plain phrases. */
private fun plainReason(message: String) = message.trim().removeSuffix(".").removeSuffix("입니다").removeSuffix("습니다").trim()

/** Short labels for the hard rules a candidate can break; unknown codes fall back to the server message. */
private val blockReasons = mapOf(
    "SAME_DAY_SHIFT" to "같은 날 근무 있음", "SHIFT_TIME_OVERLAP" to "근무 시간 겹침",
    "SENIOR_REQUIRED" to "선임 아님", "QUALIFICATION_MISSING" to "선임 아님",
    "CROSS_TEAM_NOT_ALLOWED" to "팀 지원 허용 밖", "REST_AFTER_NIGHT" to "전날 Night",
    "REST_AFTER_EVENING" to "전날 Evening", "CONSECUTIVE_WORK_LIMIT" to "연속 근무 한도",
    "REST_DAY_ASSIGNMENT_CONFLICT" to "휴식일", "REST_DAY_CONFLICT" to "휴식일",
    "CONFIRMED_OFF_REQUEST" to "확정 희망 오프", "SHIFT_KIND_NOT_ALLOWED" to "근무 형태 밖",
    "APPROVED_LEAVE_OVERLAP" to "승인 휴가", "APPROVED_HALF_DAY_OVERLAP" to "반차",
    "NURSE_INACTIVE" to "비활성", "STAFF_INACTIVE" to "비활성", "MEMBERSHIP_INACTIVE_OR_MISSING" to "비활성",
)
private fun blockLabel(d: RuleDiagnosticDto) = blockReasons[d.code] ?: plainReason(d.message)

/** Nurses who cannot take the slot: the most common reasons first, then one row per nurse with short reason chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BlockedCandidates(blocked: List<Candidate>) {
    val shape = RoundedCornerShape(12.dp)
    val counts = blocked.flatMap { c -> c.hard.map(::blockLabel).distinct() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
    Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, C.border, shape)) {
        Column(Modifier.fillMaxWidth().background(C.subtle).padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("많은 이유", style = CaptionStyle, fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                counts.forEach { (label, n) -> NfBadge("$label ${n}명", Tone.Brand) }
            }
        }
        blocked.forEachIndexed { index, c ->
            if (index > 0) NfDivider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                    .semantics(mergeDescendants = true) { contentDescription = "${c.displayName} 배치 불가: ${c.hard.joinToString(", ") { it.message }}" },
                verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(c.displayName, style = BodyStyle, fontWeight = FontWeight.Medium, modifier = Modifier.width(64.dp).padding(top = 2.dp))
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    c.hard.map(::blockLabel).distinct().forEach { NfBadge(it, Tone.Danger) }
                }
            }
        }
    }
}


