package com.nurseflow.app.feature.rules

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.network.NightTerm
import com.nurseflow.app.core.ui.*
import com.nurseflow.app.ui.theme.NurseFlowColors as C
import java.time.YearMonth

/**
 * 근무 규칙·Night (web: Night 정책·전담 설정 + 근무 규칙·지원근무). UseCase: the ward admin sets the SOF/Night-dedicated
 * policy, assigns nurses to Night-dedicated months, sets the consecutive-work limit and allows a nurse to support another
 * team for a period. Each change applies from the next auto-assignment; the server stays the authority for every rule.
 */
@Composable
fun RuleSettingsScreen(wardName: String, model: RuleSettingsViewModel, onBack: () -> Unit, onForbidden: () -> Unit) {
    val s by model.state.collectAsStateWithLifecycle()
    val activity = generateSequence(LocalContext.current) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()
    DisposableEffect(model) { model.activate(); onDispose { if (activity?.isChangingConfigurations != true) model.deactivate() } }
    LaunchedEffect(s.forbidden) { if (s.forbidden) onForbidden() }
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    val dirty = s.nightDirty || s.limitDirty
    fun leave() { if (!s.busy) { if (dirty) confirm = "leave" else onBack() } }
    BackHandler { leave() }
    val planMonth = YearMonth.now().plusMonths(1).toString()
    NfPage("근무 규칙·Night", onBack = { leave() }, caption = wardName,
        trailing = { TextButton(onClick = { if (dirty) confirm = "reload" else model.reload() }, enabled = !s.busy && !s.loading) { Text("최신 설정 조회", color = C.brand) } }) {
        if (s.loading || s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        s.notice?.let { Text(it, Modifier.testTag("rules-notice"), color = if (s.error) C.danger else C.success, style = MaterialTheme.typography.bodyMedium) }
        if (s.stale && s.loaded) Text("최신 설정을 조회하기 전까지 저장할 수 없어요.", color = C.warning)
        val night = s.night; val limit = s.limit
        if (night == null || limit == null) { if (!s.loading && s.notice == null) NfLoading(); return@NfPage }
        NfCard(Modifier.testTag("rules-summary")) {
            Text("$planMonth 적용 기준", style = MaterialTheme.typography.titleMedium, color = C.text)
            Text("· Night 전담 ${s.dedicatedIn(planMonth).size}명 지정 (목표 ${night.dedicatedHeadcount}명)")
            Text("· 월 Night ${night.sofNightThreshold}회 이상이면 SOF ${night.sofDays}일 제안")
            Text("· 연속근무 최대 ${limit.maxConsecutiveWorkDays}일")
            Text("· 팀 간 지원 허용 ${s.allowancesIn(planMonth).size}건")
            Text("저장하면 다음 자동배치와 직접 배치부터 서버가 적용해요. 값은 병원·병동이 정하는 기준이에요(법정 기준 아님).",
                style = MaterialTheme.typography.bodySmall, color = C.secondary)
        }

        NfSectionTitle("Night 정책")
        NfCard {
            Text("일반 간호사가 한 달에 Night를 기준 횟수 이상 하면 같은 달에 SOF를 제안해요. SOF 일수를 0으로 두면 SOF 진단을 꺼요. 전담자는 SOF 규칙에서 빠지고 월 최소 Night 횟수를 확인해요.",
                style = MaterialTheme.typography.bodySmall, color = C.secondary)
            nightFields.forEachIndexed { i, (label, unit, range) ->
                val value = s.nightForm.getOrElse(i) { "" }
                val ok = value.trim().toIntOrNull()?.let { it in range } == true
                NumberField("$label ($unit)", value, s.editable, "night-$i", error = !ok,
                    hint = "${range.first}~${range.last}$unit" + if (s.nightDirty && night.input().values()[i].toString() != value) " · 저장값 ${night.input().values()[i]}$unit" else "") { model.editNight(i, it) }
            }
            NfPrimaryButton("Night 정책 저장", { confirm = "night" }, Modifier.fillMaxWidth().testTag("night-save"),
                enabled = s.editable && s.nightDirty && parseNight(s.nightForm) != null)
        }

        NfSectionTitle("연속근무 규칙")
        NfCard {
            Text("이 일수를 넘겨 연속으로 근무하도록 배치할 수 없어요. 자동배치와 칸 직접 배치 모두 서버가 막아요.", style = MaterialTheme.typography.bodySmall, color = C.secondary)
            NumberField("최대 연속근무 일수 (일)", s.limitForm, s.editable, "limit", error = parseLimit(s.limitForm) == null, hint = "1~31일") { model.editLimit(it) }
            NfPrimaryButton("연속근무 규칙 저장", { confirm = "limit" }, Modifier.fillMaxWidth().testTag("limit-save"),
                enabled = s.editable && s.limitDirty && parseLimit(s.limitForm) != null)
        }

        NfSectionTitle("Night 전담 기간")
        TermsCard(s, model, planMonth)

        NfSectionTitle("팀 간 지원 허용")
        AllowanceCard(s, model, planMonth) { confirm = "revoke:$it" }
    }
    confirm?.let { action ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("변경 확인") }, text = {
            Text(when {
                action == "night" -> "Night 정책을 저장할까요? 다음 자동배치부터 적용돼요. 이미 배치한 초안은 다시 자동배치해야 바뀌어요."
                action == "limit" -> "최대 연속근무를 ${s.limitForm.trim()}일로 저장할까요? 이 기준을 넘는 직접 배치는 서버가 거절해요."
                action.startsWith("revoke:") -> "지원 허용을 철회할까요? 이 간호사를 해당 팀에 배치한 초안은 다시 검토해야 해요."
                action == "leave" -> "저장하지 않은 입력을 버리고 나갈까요?"
                else -> "저장하지 않은 입력을 버리고 최신 설정을 조회할까요?"
            })
        }, confirmButton = {
            TextButton(enabled = !s.busy && !s.loading, onClick = {
                confirm = null
                when {
                    action == "night" -> model.saveNight()
                    action == "limit" -> model.saveLimit()
                    action.startsWith("revoke:") -> model.revokeAllowance(action.removePrefix("revoke:"))
                    action == "leave" -> onBack()
                    else -> model.reload()
                }
            }) { Text("확인") }
        }, dismissButton = { TextButton(onClick = { confirm = null }) { Text("취소") } })
    }
}

@Composable
private fun TermsCard(s: RuleState, model: RuleSettingsViewModel, planMonth: String) {
    val night = s.night ?: return
    val eligible = s.nurses.filter { it.eligible }
    var nurseId by rememberSaveable { mutableStateOf("") }
    var start by rememberSaveable { mutableStateOf(planMonth) }
    var end by rememberSaveable { mutableStateOf("") }
    val thisMonth = YearMonth.now().toString()
    NfCard(Modifier.testTag("terms-card")) {
        Text("간호사를 월 단위(1~12개월)로 Night 전담에 지정해요. 종료 월을 비우면 순환 개월 수(${night.dedicatedRotationMonths}개월)만큼 지정돼요. 같은 간호사의 기간은 겹칠 수 없고, 연장은 새 기간으로 지정해요.",
            style = MaterialTheme.typography.bodySmall, color = C.secondary)
        Picker("간호사", eligible.firstOrNull { it.nurseId == nurseId }?.displayName, eligible.map { it.nurseId to it.displayName }, s.editable, "term-nurse") { nurseId = it }
        MonthField("시작 월 (YYYY-MM)", start, s.editable, "term-start") { start = it }
        MonthField("종료 월 (선택, YYYY-MM)", end, s.editable, "term-end") { end = it }
        val endOk = end.isEmpty() || validMonth(end) && validMonth(start) && end >= start
        Text(when {
            !validMonth(start) -> "시작 월을 YYYY-MM으로 입력해 주세요."
            !endOk -> "종료 월은 시작 월과 같거나 뒤여야 해요."
            end.isEmpty() -> "비우면 ${model.defaultEnd(start)}까지 지정돼요(이 기간으로 저장해요)."
            else -> "$start~$end 기간으로 지정해요."
        }, style = MaterialTheme.typography.bodySmall, color = if (validMonth(start) && endOk) C.secondary else C.danger)
        NfPrimaryButton("전담 지정", {
            model.createTerm(nurseId, start, end.ifEmpty { null }) { ok -> if (ok) { nurseId = ""; end = "" } }
        }, Modifier.fillMaxWidth().testTag("term-create"), enabled = s.editable && nurseId.isNotEmpty() && validMonth(start) && endOk)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(s.includeCancelled, { model.setIncludeCancelled(it) }, enabled = !s.busy && !s.loading, modifier = Modifier.testTag("terms-cancelled"))
            Text("시작 전 취소한 기록도 보기")
        }
        val rows = s.terms.groupBy { it.nurseId }.toList().sortedBy { s.nurseName(it.first) }
        if (rows.isEmpty()) Text("지정된 전담 기간이 없어요.", color = C.secondary)
        rows.forEach { (id, terms) ->
            NfDivider()
            Text(s.nurseName(id), style = MaterialTheme.typography.titleSmall, color = C.text)
            terms.sortedBy { it.startMonth }.forEach { TermRow(it, thisMonth, s.editable, model) }
        }
    }
}

@Composable
private fun TermRow(term: NightTerm, thisMonth: String, editable: Boolean, model: RuleSettingsViewModel) {
    var editing by rememberSaveable(term.termId) { mutableStateOf(false) }
    var last by rememberSaveable(term.termId, term.endMonth) { mutableStateOf(term.endMonth) }
    var cancelAsk by rememberSaveable(term.termId) { mutableStateOf(false) }
    val open = term.status != "CANCELLED" && term.endMonth >= thisMonth
    val notStarted = term.startMonth > thisMonth
    val label = "${term.startMonth}~${term.endMonth}"
    Column(Modifier.fillMaxWidth().testTag("term-${term.termId}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (term.status == "CANCELLED") "${term.startMonth} 시작 예정이었음" else label, Modifier.weight(1f))
            NfBadge(termStatusLabels[term.status] ?: term.status, when (term.status) { "ACTIVE" -> Tone.Brand; "SHORTENED" -> Tone.Warning; else -> Tone.Muted })
        }
        if (term.plannedEndMonth != term.endMonth && term.status != "CANCELLED") Text("처음 계획 ${term.plannedEndMonth}까지", style = MaterialTheme.typography.bodySmall, color = C.secondary)
        if (open && !editing) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { last = term.endMonth; editing = true }, enabled = editable) { Text("조기 종료") }
            if (notStarted) TextButton(onClick = { cancelAsk = true }, enabled = editable) { Text("시작 전 취소") }
        }
        if (editing) {
            MonthField("마지막 전담 월 (YYYY-MM)", last, editable, "term-last-${term.termId}") { last = it }
            val valid = validMonth(last) && last >= term.startMonth && last < term.endMonth
            Text("${term.startMonth}~${moveMonth(term.endMonth, -1)} 사이로 앞당길 수 있어요.", style = MaterialTheme.typography.bodySmall, color = if (valid || last == term.endMonth) C.secondary else C.danger)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NfSecondaryButton("종료 월 저장", { model.endTerm(term, last) { if (it) editing = false } }, enabled = editable && valid)
                TextButton(onClick = { editing = false }) { Text("닫기") }
            }
        }
    }
    if (cancelAsk) AlertDialog(onDismissRequest = { cancelAsk = false }, title = { Text("전담 취소") },
        text = { Text("$label Night 전담을 시작 전에 취소할까요? 기록은 '시작 전 취소'로 남아요.") },
        confirmButton = { TextButton(onClick = { cancelAsk = false; model.endTerm(term, moveMonth(term.startMonth, -1)) }) { Text("확인") } },
        dismissButton = { TextButton(onClick = { cancelAsk = false }) { Text("취소") } })
}

@Composable
private fun AllowanceCard(s: RuleState, model: RuleSettingsViewModel, planMonth: String, onRevoke: (String) -> Unit) {
    val ym = YearMonth.parse(planMonth)
    var nurseId by rememberSaveable { mutableStateOf("") }
    var teamId by rememberSaveable { mutableStateOf("") }
    var start by rememberSaveable { mutableStateOf(ym.atDay(1).toString()) }
    var end by rememberSaveable { mutableStateOf(ym.atEndOfMonth().toString()) }
    val active = s.staff.filter { it.active }
    val home = active.firstOrNull { it.nurseId == nurseId }?.team?.teamId
    val teams = s.teams.filter { it.teamId != home }
    NfCard(Modifier.testTag("allowance-card")) {
        Text("팀 배치 병동에서 간호사가 기간 동안 다른 팀 근무에 들어갈 수 있게 허용해요. 허용이 없으면 서버가 다른 팀 칸 배치를 거절해요.",
            style = MaterialTheme.typography.bodySmall, color = C.secondary)
        if (s.teams.isEmpty()) Text("팀이 없는 병동이라 지원 허용이 필요 없어요.", color = C.secondary)
        else {
            Picker("지원 간호사", active.firstOrNull { it.nurseId == nurseId }?.let { n -> n.displayName + (n.team?.let { " · ${it.name}" } ?: "") },
                active.map { it.nurseId to (it.displayName + (it.team?.let { t -> " · ${t.name}" } ?: "")) }, s.editable, "allow-nurse") { nurseId = it; if (teamId == active.firstOrNull { n -> n.nurseId == it }?.team?.teamId) teamId = "" }
            Picker("지원할 팀", teams.firstOrNull { it.teamId == teamId }?.name, teams.map { it.teamId to it.name }, s.editable, "allow-team") { teamId = it }
            MonthField("지원 시작일 (YYYY-MM-DD)", start, s.editable, "allow-start") { start = it }
            MonthField("지원 종료일 (YYYY-MM-DD)", end, s.editable, "allow-end") { end = it }
            val datesOk = validDate(start) && validDate(end) && end >= start
            if (!datesOk) Text("날짜를 YYYY-MM-DD로, 종료일은 시작일과 같거나 뒤로 입력해 주세요.", style = MaterialTheme.typography.bodySmall, color = C.danger)
            NfPrimaryButton("지원 허용", { model.createAllowance(nurseId, teamId, start, end) { if (it) { nurseId = ""; teamId = "" } } },
                Modifier.fillMaxWidth().testTag("allow-create"), enabled = s.editable && nurseId.isNotEmpty() && teamId.isNotEmpty() && datesOk)
        }
        Text("활성 지원 기록 · ${s.allowances.size}건", style = MaterialTheme.typography.titleSmall, color = C.text)
        s.allowances.sortedBy { it.startDate }.forEach { a ->
            Row(Modifier.fillMaxWidth().testTag("allow-${a.allowanceId}"), verticalAlignment = Alignment.CenterVertically) {
                Text("${s.nurseName(a.nurseId)} → ${s.teamName(a.teamId)} · ${a.startDate}~${a.endDate}", Modifier.weight(1f))
                TextButton(onClick = { onRevoke(a.allowanceId) }, enabled = s.editable) { Text("철회") }
            }
        }
    }
}

@Composable
private fun NumberField(label: String, value: String, enabled: Boolean, tag: String, error: Boolean, hint: String, change: (String) -> Unit) {
    OutlinedTextField(value, change, label = { Text(label) }, enabled = enabled, singleLine = true, isError = error,
        supportingText = { Text(hint) }, modifier = Modifier.fillMaxWidth().testTag(tag),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}

@Composable
private fun MonthField(label: String, value: String, enabled: Boolean, tag: String, change: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= 10) change(it.trim()) }, label = { Text(label) }, enabled = enabled, singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(tag))
}

@Composable
private fun Picker(label: String, selected: String?, options: List<Pair<String, String>>, enabled: Boolean, tag: String, pick: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        NfSecondaryButton("$label: ${selected ?: "선택"}", { expanded = true }, Modifier.fillMaxWidth().testTag(tag), enabled = enabled && options.isNotEmpty())
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { expanded = false; pick(id) }) }
        }
    }
}
