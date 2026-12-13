package com.nurseflow.app.feature.schedule

import com.nurseflow.app.core.ui.*
import com.nurseflow.app.ui.theme.NurseFlowColors as NfC
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.network.*
import kotlinx.serialization.encodeToString
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

private val scheduleTabs = listOf("근무 유형", "팀별 필요 인원", "승인 부재", "근무 형태")

/**
 * 근무 설정 (S08). UseCase: the ward admin defines shift types once, then for a month sets how many nurses each team
 * needs per shift, enters approved absences and each nurse's work pattern, before auto-assigning the draft. The server
 * stays the authority: every save goes through it and the screen re-reads the result.
 */
@Composable
fun ScheduleSettingsScreen(wardName: String, model: ScheduleSettingsViewModel, onBack: () -> Unit, onForbidden: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(scheduleTabs[0]) }
    var month by rememberSaveable(state.month) { mutableStateOf(state.month) }
    val activity = generateSequence(LocalContext.current) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()
    DisposableEffect(model) { model.activate(); onDispose { if (activity?.isChangingConfigurations != true) model.deactivate() } }
    LaunchedEffect(state.forbidden) { if (state.forbidden) onForbidden() }
    BackHandler { onBack() }
    NfPage("근무 설정", onBack, caption = wardName, spacing = 12.dp,
        trailing = { TextButton(onClick = model::reload, enabled = !state.busy && !state.loading) { Text("새로고침", color = NfC.brand) } }) {
        NfTabs(scheduleTabs, scheduleTabs.indexOf(tab).coerceAtLeast(0), { tab = scheduleTabs[it]; model.clearPreview() }, enabled = !state.busy)
        if (state.busy || state.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = NfC.brand, trackColor = NfC.brandSoft)
        state.notice?.let { NfNote(it, Modifier.testTag("schedule-notice"), Tone.Info) }
        if (state.uncertain) NfCard {
            NfCardHeader("변경 결과를 확인해야 계속할 수 있어요", "응답을 받지 못했어요. 이미 저장됐을 수 있으니 최신 결과를 확인해 주세요.")
            NfSecondaryButton("최신 결과 확인했어요", model::acknowledge, Modifier.fillMaxWidth(), enabled = !state.stale && !state.busy && !state.loading)
        }
        if (tab == "팀별 필요 인원" || tab == "승인 부재") MonthCard(state, month, { month = it }, model)
        state.data?.let { data ->
            // New server snapshots invalidate old forms/confirmations. Saveable fields survive rotation.
            key(state.version, tab) {
                when (tab) {
                    "근무 유형" -> ShiftPanel(data, state, model)
                    "팀별 필요 인원" -> if (data.draft != null) DemandPanel(data, state, model)
                    "승인 부재" -> if (data.draft != null) AbsencePanel(data, state, model)
                    "근무 형태" -> PatternPanel(data, state, model)
                }
            }
        }
        Text("저장한 설정은 서버에서 다시 조회해요. 공개된 근무표는 재확정 전까지 유지돼요.", style = MaterialTheme.typography.bodySmall, color = NfC.muted)
    }
}

/** The month being set up and its draft at a glance; without a draft the one action is to create it. */
@Composable
private fun MonthCard(state: ScheduleState, month: String, change: (String) -> Unit, model: ScheduleSettingsViewModel) {
    NfCard {
        NfCardHeader("대상 월", "필요 인원과 승인 부재는 월마다 따로 정해요.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(month, change, label = { Text("대상 월 (YYYY-MM)") }, enabled = !state.busy && !state.uncertain,
                singleLine = true, modifier = Modifier.weight(1f))
            NfSecondaryButton("월 조회", { model.setMonth(month) }, enabled = !state.busy && !state.uncertain && !state.loading)
        }
        state.data?.draft?.value?.let { draft ->
            NfDivider()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${draft.month} 초안", style = MaterialTheme.typography.titleSmall, color = NfC.text)
                NfBadge("revision ${draft.revision}", Tone.Muted)
                if (draft.needsRevalidation) NfBadge("재검증 필요", Tone.Warning)
                Spacer(Modifier.weight(1f))
                Text(draft.timeZone, style = MaterialTheme.typography.labelMedium, color = NfC.muted)
            }
            NfMetricRow {
                NfMetric("필요", "${draft.staffing.required}", Modifier.weight(1f), unit = "명")
                NfMetric("미충원", "${draft.staffing.unfilled}", Modifier.weight(1f), tone = if (draft.staffing.unfilled > 0) Tone.Warning else Tone.Muted, unit = "명")
                NfMetric("선임 미충원", "${draft.staffing.seniorUnfilled}", Modifier.weight(1f), tone = if (draft.staffing.seniorUnfilled > 0) Tone.Danger else Tone.Muted, unit = "명")
            }
            if (draft.needsRevalidation) NfNote("설정 변경으로 재검증이 필요한 초안이에요.", tone = Tone.Warning)
        }
        if (state.data != null && state.data.draft == null) {
            NfNote("이 달의 초안이 없어요. 설정을 입력하려면 초안을 만들어 주세요.", tone = Tone.Warning)
            NfPrimaryButton("선택한 월 초안 만들기", model::createDraft, Modifier.fillMaxWidth(), enabled = state.editable)
        }
    }
}

@Composable
private fun Field(label: String, value: String, enabled: Boolean, modifier: Modifier = Modifier.fillMaxWidth(), number: Boolean = false,
                  suffix: String? = null, help: String? = null, change: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = change, label = { Text(label) }, enabled = enabled, modifier = modifier, singleLine = true,
        suffix = suffix?.let { { Text(it, color = NfC.secondary) } }, supportingText = help?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text))
}
private fun attempt(model: ScheduleSettingsViewModel, action: () -> Unit) {
    try { action() } catch (e: IllegalArgumentException) { model.message(e.message ?: "입력값을 확인해 주세요.") }
    catch (_: java.time.DateTimeException) { model.message("날짜·시각과 병동 시간대를 확인해 주세요.") }
}
/** Minutes typed in a field read back as hours, so 480 is checked as 8시간 at a glance. */
private fun minutesHint(text: String): String? = text.toIntOrNull()?.let { m -> if (m % 60 == 0) "${m / 60}시간" else "${m / 60}시간 ${m % 60}분" }

private val kindLabels = listOf("DAY" to "Day", "EVENING" to "Evening", "NIGHT" to "Night")

@Composable
private fun ShiftPanel(data: ScheduleData, state: ScheduleState, model: ScheduleSettingsViewModel) {
    var selected by rememberSaveable { mutableStateOf("") }
    val shift = data.shifts.value.items.firstOrNull { it.shiftTypeId == selected }
    NfCard {
        NfCardHeader("근무 유형", "고칠 유형을 고르거나 새 유형을 만들어요.")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NfChoiceChip("+ 새 근무 유형", selected == "", { selected = ""; model.clearPreview() }, enabled = state.editable)
            data.shifts.value.items.forEach { item ->
                NfChoiceChip("${item.code} · ${item.displayName}${if (item.active) "" else " (비활성)"}", selected == item.shiftTypeId,
                    { selected = item.shiftTypeId; model.clearPreview() }, enabled = state.editable)
            }
        }
    }
    key(selected) {
        var code by rememberSaveable { mutableStateOf(shift?.code ?: "") }
        var name by rememberSaveable { mutableStateOf(shift?.displayName ?: "") }
        var kind by rememberSaveable { mutableStateOf(shift?.kind ?: "DAY") }
        var start by rememberSaveable { mutableStateOf(shift?.startTime ?: "07:00") }
        var end by rememberSaveable { mutableStateOf(shift?.endTime ?: "15:00") }
        var midnight by rememberSaveable { mutableStateOf(shift?.spansMidnight ?: false) }
        var rest by rememberSaveable { mutableStateOf((shift?.breakMinutes ?: 0).toString()) }
        var recognized by rememberSaveable { mutableStateOf((shift?.recognizedMinutes ?: 480).toString()) }
        var credit by rememberSaveable { mutableStateOf((shift?.targetCreditMinutes ?: 480).toString()) }
        var active by rememberSaveable { mutableStateOf(shift?.active ?: true) }
        var confirmDeactivate by rememberSaveable { mutableStateOf(false) }
        val editable = state.editable && kind != "OTHER"
        fun changed(action: () -> Unit) { action(); model.clearPreview() }
        if (kind == "OTHER") NfNote("기존 특수 근무는 조회·비활성화만 가능해요.", tone = Tone.Warning)
        NfCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ShiftChip(code.ifBlank { "?" }, size = 36.dp)
                Column(Modifier.weight(1f)) {
                    Text(if (shift == null) "새 근무 유형" else name.ifBlank { shift.displayName }, style = MaterialTheme.typography.titleMedium, color = NfC.text)
                    Text("$start ~ $end${if (midnight) " (다음 날)" else ""}", style = MaterialTheme.typography.bodySmall, color = NfC.secondary)
                }
                if (shift != null) NfBadge(if (shift.active) "사용 중" else "비활성", if (shift.active) Tone.Success else Tone.Muted)
            }
            NfDivider()
            Text("기본 정보", style = MaterialTheme.typography.titleSmall, color = NfC.text)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("코드", code, editable, Modifier.weight(1f), help = "영문 대문자·숫자·_") { changed { code = it } }
                Field("표시 이름", name, editable, Modifier.weight(1f), help = "1~64자") { changed { name = it } }
            }
            Text("종류", style = MaterialTheme.typography.labelMedium, color = NfC.secondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                kindLabels.forEach { (id, label) -> NfChoiceChip(label, kind == id, { changed { kind = id } }, enabled = editable) }
                if (kind == "OTHER") NfChoiceChip("특수", true, {}, enabled = false)
            }
        }
        NfCard {
            NfCardHeader("근무 시간", "시각은 24시간 HH:mm으로 입력해요.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("시작 (HH:mm)", start, editable, Modifier.weight(1f)) { changed { start = it } }
                Field("종료 (HH:mm)", end, editable, Modifier.weight(1f)) { changed { end = it } }
            }
            NfSwitchRow("종료는 다음 날", midnight, { changed { midnight = it } }, help = "Night처럼 자정을 넘기는 근무예요.", enabled = editable)
            Field("휴게 시간 (분)", rest, editable, number = true, suffix = "분", help = minutesHint(rest)) { changed { rest = it } }
        }
        NfCard {
            NfCardHeader("시간 인정", "근무 시간 집계와 월 목표 계산에 쓰는 값이에요.")
            Field("실제 인정 시간 (분)", recognized, editable, number = true, suffix = "분", help = minutesHint(recognized)) { changed { recognized = it } }
            Field("월 목표 환산 시간 (분)", credit, editable, number = true, suffix = "분", help = minutesHint(credit)) { changed { credit = it } }
            if (shift != null) NfSwitchRow("활성", active, { changed { active = it } }, help = "끄면 새 배치에 쓰지 않아요.", enabled = editable)
        }
        fun input(): ScheduleShiftInput {
            require(Regex("[A-Z0-9_]{1,32}").matches(code)) { "코드는 영문 대문자·숫자·_ 1~32자예요." }
            require(name.isNotBlank() && name.length <= 64) { "이름은 1~64자로 입력해 주세요." }
            require(Regex("\\d{2}:\\d{2}").matches(start) && Regex("\\d{2}:\\d{2}").matches(end)) { "시각은 HH:mm으로 입력해 주세요." }
            val s = LocalTime.parse(start); val e = LocalTime.parse(end)
            require(s != e && midnight == (e < s)) { "시작·종료 시각과 자정 경과 여부를 확인해 주세요." }
            val duration = (e.toSecondOfDay() - s.toSecondOfDay()) / 60 + if (midnight) 1440 else 0
            val b = rest.toIntOrNull(); val r = recognized.toIntOrNull(); val c = credit.toIntOrNull()
            require(b != null && b in 0..240 && r != null && r in 1..(duration - b) && c != null && c in 0..1440) { "휴게·인정·환산 시간 범위를 확인해 주세요." }
            return ScheduleShiftInput(code, name, kind, start, end, midnight, b, r, c, active)
        }
        state.preview?.let { preview ->
            NfCard {
                NfCardHeader("변경 영향", trailing = { NfBadge(if (preview.flagsDrafts) "재검증 필요" else "영향 확인됨", if (preview.flagsDrafts) Tone.Warning else Tone.Success) })
                NfMetricRow {
                    NfMetric("영향 초안", "${preview.affectedDrafts.size}", Modifier.weight(1f), unit = "개")
                    NfMetric("유지되는 공개본", "${preview.publishedRostersUsingType}", Modifier.weight(1f), unit = "개")
                }
                preview.affectedDrafts.forEach { NfLabelValue(it.month, "${it.slots}칸 (배치 ${it.assignedSlots}칸)") }
                Text("영향 초안 ${preview.affectedDrafts.size}개 · 공개본 ${preview.publishedRostersUsingType}개는 유지돼요. " +
                    if (preview.rewritesDraftSlotTimes) "초안의 근무 시각이 갱신돼요." else "초안의 근무 시각을 다시 쓰지 않아요.",
                    style = MaterialTheme.typography.bodySmall, color = NfC.secondary)
                if (preview.flagsDrafts) NfNote("영향받는 초안은 다시 검증해야 해요.", tone = Tone.Warning)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (shift != null) NfSecondaryButton("변경 영향 확인", { attempt(model) { model.preview(shift.shiftTypeId, input()) } }, Modifier.fillMaxWidth(), enabled = editable)
            NfPrimaryButton(if (shift == null) "근무 유형 만들기" else "영향 확인 후 저장", { attempt(model) { model.saveShift(shift?.shiftTypeId, input()) } },
                Modifier.fillMaxWidth(), enabled = editable && (shift == null || state.preview != null))
            if (shift == null) Text("만든 뒤에는 바꿀 때마다 초안 영향부터 확인해요.", style = MaterialTheme.typography.bodySmall, color = NfC.muted)
            else if (state.preview == null) Text("저장 전에 \"변경 영향 확인\"으로 영향받는 초안을 확인해요.", style = MaterialTheme.typography.bodySmall, color = NfC.muted)
            if (shift?.active == true) {
                TextButton(onClick = { confirmDeactivate = true }, enabled = state.editable, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("비활성화", color = NfC.danger) }
                if (confirmDeactivate) AlertDialog(onDismissRequest = { confirmDeactivate = false }, title = { Text("근무 유형 비활성화") }, text = { Text("기존 칸은 유지되고 관련 초안은 재검증 대상이 돼요. 공개본은 유지돼요.") }, confirmButton = { TextButton(enabled = state.editable, onClick = { confirmDeactivate = false; model.deactivateShift(shift.shiftTypeId) }) { Text("비활성화 확인") } }, dismissButton = { TextButton(onClick = { confirmDeactivate = false }) { Text("취소") } })
            }
        }
    }
}

@Composable
private fun DemandPanel(data: ScheduleData, state: ScheduleState, model: ScheduleSettingsViewModel) {
    val draft = data.draft!!.value
    val month = draft.month
    val slots = draft.slots.orEmpty()
    val off = data.offDays
    val shifts = data.shifts.value.items
    var encoded by rememberSaveable {
        mutableStateOf(ApiJson.json.encodeToString(DemandPlanModel.initial(data.plan, data.template, slots, data.teams, shifts)))
    }
    val plan = ApiJson.json.decodeFromString<DemandPlan>(encoded)
    fun update(next: DemandPlan) { encoded = ApiJson.json.encodeToString(next) }
    var split by rememberSaveable { mutableStateOf(plan.rows.any { it.offdayCount != null }) }
    var day by rememberSaveable { mutableStateOf("") }
    var releaseEncoded by rememberSaveable { mutableStateOf("[]") }
    val release = ApiJson.json.decodeFromString<List<String>>(releaseEncoded)
    var confirm by rememberSaveable { mutableStateOf(false) }
    val enabled = state.editable
    fun teamName(id: String?) = data.teams.firstOrNull { it.teamId == id }?.name ?: "팀 미지정"
    fun codeOf(row: DemandRow) = shifts.firstOrNull { it.shiftTypeId == row.shiftTypeId }?.code ?: "근무"
    fun label(row: DemandRow) = "${teamName(row.teamId)} · ${codeOf(row)}"
    fun setRow(index: Int, change: (DemandRow) -> DemandRow) = update(plan.copy(rows = plan.rows.mapIndexed { i, r -> if (i == index) change(r) else r }))

    NfCard {
        NfCardHeader("팀별 기본 인원", "팀과 근무마다 하루에 필요한 인원이에요. 선임 칸은 서버가 정해요.")
        NfSwitchRow("주말·공휴일 기준 따로 설정", split, { on -> split = on; if (!on) update(plan.copy(rows = plan.rows.map { it.copy(offdayCount = null) })) },
            help = "켜면 평일과 주말·공휴일 인원을 따로 입력해요.", enabled = enabled, tag = "demand-split")
    }
    // One card per team; inside, each shift is a single line with its steppers.
    plan.rows.withIndex().groupBy { it.value.teamId }.forEach { (teamId, rows) ->
        NfCard(padding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(teamName(teamId), style = MaterialTheme.typography.titleSmall, color = NfC.text, modifier = Modifier.weight(1f))
                NfBadge("하루 ${rows.sumOf { it.value.requiredCount }}명", Tone.Brand)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                Text(if (split) "평일" else "매일", Modifier.width(120.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, color = NfC.secondary)
                if (split) Text("주말·공휴일", Modifier.padding(start = 8.dp).width(120.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, color = NfC.secondary)
            }
            rows.forEach { (index, row) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ShiftChip(codeOf(row))
                        Text(shifts.firstOrNull { it.shiftTypeId == row.shiftTypeId }?.displayName ?: "", style = MaterialTheme.typography.bodySmall, color = NfC.secondary, maxLines = 1)
                    }
                    NfStepper(row.requiredCount, { n -> setRow(index) { it.copy(requiredCount = n) } }, "${label(row)} ${if (split) "평일" else "매일"} 인원",
                        Modifier.width(120.dp), enabled = enabled, tag = "demand-daily-$index")
                    if (split) NfStepper(row.offdayCount ?: row.requiredCount, { n -> setRow(index) { it.copy(offdayCount = n) } }, "${label(row)} 주말·공휴일 인원",
                        Modifier.width(120.dp), enabled = enabled, tag = "demand-offday-$index")
                }
            }
        }
    }
    val total = DemandPlanModel.total(plan, month, off)
    NfCard {
        NfMetricRow(Modifier.testTag("demand-total")) {
            NfMetric("월 전체", "$total", Modifier.weight(1f), tone = Tone.Brand, unit = "칸")
            NfMetric("평일 하루 합계", "${plan.rows.sumOf { it.requiredCount }}", Modifier.weight(1f), unit = "명")
        }
        NfSecondaryButton("다음 달 기본값 저장", { model.saveDefaults(plan.rows) }, Modifier.fillMaxWidth(), enabled = enabled && data.template != null)
        NfSecondaryButton("저장된 기본값 가져오기", { data.template?.let { update(DemandPlanModel.withDefaults(plan, it)); split = it.rows.any { r -> r.offdayCount != null } } },
            Modifier.fillMaxWidth(), enabled = enabled && data.template?.rows?.isNotEmpty() == true)
    }

    NfCard {
        NfCardHeader("날짜별 예외", "특정 날짜만 인원이 다르면 날짜를 골라 바꿔요.")
        DemandCalendar(month, off, plan.overrides.map { it.date }.toSet(), day, enabled) { day = if (day == it) "" else it }
        NfLegend(listOf(Triple("평일", NfC.surface, NfC.border), Triple("주말·공휴일", NfC.dangerSoft, NfC.dangerSoft), Triple("예외 있음", NfC.brandSoft, NfC.brand)))
        if (day.isNotEmpty()) {
            NfDivider()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(day, style = MaterialTheme.typography.titleSmall, color = NfC.text)
                if (day in off) NfBadge("주말·공휴일", Tone.Danger)
                if (plan.overrides.any { it.date == day }) NfBadge("예외", Tone.Brand)
            }
            plan.rows.forEachIndexed { index, row ->
                val value = DemandPlanModel.countOn(plan, row, day, off)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ShiftChip(codeOf(row))
                    Text(teamName(row.teamId), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = NfC.text)
                    NfStepper(value, { n -> update(DemandPlanModel.setOverride(plan, day, row, n)) }, "$day ${label(row)} 인원",
                        Modifier.width(120.dp), enabled = enabled, tag = "demand-override-$index")
                }
            }
            TextButton(onClick = { update(plan.copy(overrides = plan.overrides.filterNot { it.date == day })) }, enabled = enabled && plan.overrides.any { it.date == day }) { Text("이 날짜 기본값으로 되돌리기") }
        }
    }

    val changes = DemandPlanModel.changes(plan, month, off, slots)
    val releasable = DemandPlanModel.releasable(changes, slots)
    val invalid = DemandPlanModel.invalid(plan, month, off)
    NfCard {
        NfCardHeader("이번 달 적용 미리보기", trailing = { if (changes.isNotEmpty()) NfBadge("${changes.size}곳 변경", Tone.Info) })
        invalid?.let { NfNote(it, tone = Tone.Danger) }
        if (changes.isEmpty()) Text("현재 초안과 달라지는 칸이 없어요.", style = MaterialTheme.typography.bodyMedium, color = NfC.secondary, modifier = Modifier.testTag("demand-no-change"))
        else {
            NfMetricRow(Modifier.testTag("demand-change-summary")) {
                NfMetric("달라지는 칸", "${changes.size}", Modifier.weight(1f), unit = "곳")
                NfMetric("늘어남", "${changes.sumOf { maxOf(0, it.after - it.before) }}", Modifier.weight(1f), tone = Tone.Success, unit = "칸")
                NfMetric("줄어듦", "${changes.sumOf { maxOf(0, it.before - it.after) }}", Modifier.weight(1f), tone = Tone.Warning, unit = "칸")
            }
            changes.take(10).forEach { c ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(c.date.takeLast(5), style = MaterialTheme.typography.labelMedium, color = NfC.secondary, modifier = Modifier.width(44.dp))
                    ShiftChip(codeOf(c.row), size = 24.dp)
                    Text(teamName(c.row.teamId), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = NfC.text)
                    Text("${c.before} → ${c.after}명", style = MaterialTheme.typography.titleSmall, color = if (c.after > c.before) NfC.success else NfC.warning)
                }
            }
            if (changes.size > 10) Text("외 ${changes.size - 10}곳", style = MaterialTheme.typography.bodySmall, color = NfC.muted)
        }
        if (releasable.isNotEmpty()) {
            NfNote("인원이 줄어드는 칸에 배치가 있어요. 해제할 배치를 골라 주세요. 고정 배치는 먼저 고정을 풀어야 해요.", tone = Tone.Warning)
            releasable.forEach { slot ->
                val a = slot.assignment!!
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(slot.slotId in release, onCheckedChange = { on -> releaseEncoded = ApiJson.json.encodeToString(if (on) release + slot.slotId else release - slot.slotId) },
                        enabled = enabled && !a.locked, modifier = Modifier.testTag("demand-release-${slot.slotId}"))
                    ShiftChip(slot.shiftCode, size = 24.dp)
                    Text("${slot.date.takeLast(5)} · ${a.displayName}", Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    if (a.locked) NfBadge("고정", Tone.Muted)
                }
            }
        }
        NfPrimaryButton("확인하고 이번 달 적용", { confirm = true }, Modifier.fillMaxWidth(), enabled = enabled && changes.isNotEmpty() && invalid == null)
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("이번 달 필요 인원을 바꿀까요?") },
        text = { Text("${month} 초안의 ${changes.size}곳이 바뀌어요.${if (release.isNotEmpty()) " 선택한 배치 ${release.size}건은 해제돼요." else ""} 공개된 근무표는 재확정 전까지 그대로예요.") },
        confirmButton = { TextButton(onClick = { confirm = false; model.applyPlan(plan, release.filter { id -> releasable.any { it.slotId == id } }) }, enabled = enabled) { Text("적용") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("취소") } })
}

/** Sunday-first month: weekends and holidays tinted, a date with its own counts outlined in brand. */
@Composable
private fun DemandCalendar(month: String, off: Set<String>, changed: Set<String>, selected: String, enabled: Boolean, onPick: (String) -> Unit) {
    val dates = DemandPlanModel.dates(month)
    val first = runCatching { LocalDate.parse(dates.first()) }.getOrNull() ?: return
    Row(Modifier.fillMaxWidth()) {
        listOf("일", "월", "화", "수", "목", "금", "토").forEachIndexed { i, d ->
            Text(d, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                color = when (i) { 0 -> NfC.danger; 6 -> NfC.info; else -> NfC.muted })
        }
    }
    val cells = List(first.dayOfWeek.value % 7) { null } + dates
    cells.chunked(7).forEach { week ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (0 until 7).forEach { i ->
                val d = week.getOrNull(i)
                Box(Modifier.weight(1f).height(40.dp)) {
                    if (d != null) {
                        val isOff = d in off; val isChanged = d in changed; val on = d == selected
                        val shape = RoundedCornerShape(8.dp)
                        Box(
                            Modifier.fillMaxSize().clip(shape)
                                .background(when { on -> NfC.brand; isChanged -> NfC.brandSoft; isOff -> NfC.dangerSoft; else -> NfC.surface })
                                .border(1.dp, when { on -> NfC.brand; isChanged -> NfC.brand; else -> NfC.border }, shape)
                                .clickable(enabled = enabled, role = Role.Button) { onPick(d) }
                                .semantics { contentDescription = "$d${if (isOff) " 주말·공휴일" else ""}${if (isChanged) " 예외 있음" else ""}"; this.selected = on }
                                .testTag("demand-day-$d"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(d.takeLast(2).trimStart('0'), fontSize = 13.sp, fontWeight = if (on || isChanged) FontWeight.Bold else FontWeight.Medium,
                                color = when { on -> Color.White; isOff -> NfC.danger; else -> NfC.text })
                            if (isChanged && !on) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(5.dp).clip(CircleShape).background(NfC.brand))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AbsencePanel(data: ScheduleData, state: ScheduleState, model: ScheduleSettingsViewModel) {
    val zone = data.draft!!.value.timeZone
    var selected by rememberSaveable { mutableStateOf("") }
    fun nurseName(id: String) = data.staff.firstOrNull { n -> n.nurseId == id }?.displayName ?: "간호사"
    fun kindLabel(kind: String) = if (kind == "APPROVED_LEAVE") "VY" else "반차"
    val absence = data.absences.firstOrNull { it.absenceId == selected }
    NfCard {
        NfCardHeader("승인 부재", "승인된 휴가(VY)와 반차만 입력해요. 사유는 적지 않아요.", trailing = { NfBadge("${data.absences.size}건", Tone.Muted) })
        NfItemRow("새 부재 입력", selected = selected == "", onClick = { selected = "" }, enabled = state.editable,
            leading = { NfIcon(NfIcons.plus, NfC.brand, 20.dp) })
        data.absences.forEach { a ->
            NfItemRow("${nurseName(a.nurseId)} · ${ScheduleTime.local(a.startsAt, zone)} · ${kindLabel(a.kind)}", subtitle = "~ ${ScheduleTime.local(a.endsAt, zone)}",
                selected = selected == a.absenceId, onClick = { selected = a.absenceId }, enabled = state.editable,
                leading = { ShiftChip(if (a.kind == "APPROVED_LEAVE") "VY" else "반차") })
        }
    }
    key(selected) {
        var nurse by rememberSaveable { mutableStateOf(absence?.nurseId ?: "") }
        var kind by rememberSaveable { mutableStateOf(absence?.kind ?: "APPROVED_LEAVE") }
        var start by rememberSaveable { mutableStateOf(absence?.let { ScheduleTime.local(it.startsAt, zone) } ?: "${state.month}-01T09:00") }
        var end by rememberSaveable { mutableStateOf(absence?.let { ScheduleTime.local(it.endsAt, zone) } ?: "${state.month}-01T13:00") }
        var confirmDelete by rememberSaveable { mutableStateOf(false) }
        NfCard {
            NfCardHeader(if (absence == null) "새 부재" else "부재 수정", "병동 시간대: $zone · 승인된 일정만 입력해 주세요.")
            NfSelectField("간호사", data.staff.firstOrNull { it.nurseId == nurse }?.let { "${it.displayName}${if (it.active) "" else " (비활성)"}" },
                data.staff.map { it.nurseId to "${it.displayName}${if (it.active) "" else " (비활성)"}" }, { nurse = it }, enabled = state.editable)
            Text("구분", style = MaterialTheme.typography.labelMedium, color = NfC.secondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("APPROVED_LEAVE" to "승인 VY", "APPROVED_HALF_DAY" to "승인 반차").forEach { (id, label) ->
                    NfChoiceChip(label, kind == id, { kind = id }, enabled = state.editable)
                }
            }
            Field("시작 (YYYY-MM-DDTHH:mm)", start, state.editable) { start = it }
            Field("종료 (YYYY-MM-DDTHH:mm)", end, state.editable) { end = it }
            NfPrimaryButton("승인 부재 저장", { attempt(model) {
                require(nurse.isNotEmpty()) { "간호사를 선택해 주세요." }
                val s = ScheduleTime.endpoint(start, absence?.startsAt, zone); val e = ScheduleTime.endpoint(end, absence?.endsAt, zone)
                require(Instant.parse(s) < Instant.parse(e)) { "종료는 시작보다 뒤여야 해요." }
                model.saveAbsence(absence?.absenceId, ScheduleAbsenceInput(nurse, kind, s, e))
            } }, Modifier.fillMaxWidth(), enabled = state.editable)
            if (absence != null) {
                TextButton(onClick = { confirmDelete = true }, enabled = state.editable, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("부재 삭제", color = NfC.danger) }
                if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("승인 부재를 삭제할까요?") }, text = { Text("선택한 초안의 승인 부재가 삭제돼요.") }, confirmButton = { TextButton(onClick = { confirmDelete = false; model.deleteAbsence(absence.absenceId) }, enabled = state.editable) { Text("삭제 확인") } }, dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("취소") } })
            }
        }
    }
}

@Composable
private fun PatternPanel(data: ScheduleData, state: ScheduleState, model: ScheduleSettingsViewModel) {
    val labels = listOf("GENERAL" to "일반", "DAY_EVENING_ONLY" to "D/E 전담", "NIGHT_ONLY" to "N 전담")
    var selected by rememberSaveable(state.nurseId, state.pattern) { mutableStateOf(state.pattern ?: "") }
    NfCard {
        NfCardHeader("근무 형태", "간호사마다 일반, D/E 전담, N 전담 중 하나로 배치해요.")
        NfSelectField("간호사", data.staff.firstOrNull { it.nurseId == state.nurseId }?.displayName, data.staff.map { it.nurseId to it.displayName },
            { model.selectNurse(it) }, enabled = state.editable)
        if (state.nurseId != null && state.pattern == null) {
            NfNote("근무 형태를 확인하지 못했어요. 일반 근무로 추정하지 않아요.", tone = Tone.Warning)
            NfSecondaryButton("근무 형태 다시 조회", { model.selectNurse(state.nurseId) }, Modifier.fillMaxWidth(), enabled = state.editable)
        }
        if (state.pattern != null) {
            NfLabelValue("현재 서버 값", "", valueContent = { NfBadge(labels.first { it.first == state.pattern }.second, Tone.Brand) })
            Text("바꿀 형태", style = MaterialTheme.typography.labelMedium, color = NfC.secondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.forEach { (id, label) -> NfChoiceChip(label, selected == id, { selected = id }, enabled = state.editable) }
            }
            NfNote("같은 간호사의 근무 형태는 마지막 저장값이 적용돼요. 변경 시 초안은 재검증 대상이 돼요.")
            NfPrimaryButton("근무 형태 저장", { model.savePattern(selected) }, Modifier.fillMaxWidth(), enabled = state.editable)
        }
    }
}
