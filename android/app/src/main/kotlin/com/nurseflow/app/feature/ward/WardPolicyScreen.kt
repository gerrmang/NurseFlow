package com.nurseflow.app.feature.ward

import com.nurseflow.app.core.network.textField
import com.nurseflow.app.core.network.intField
import com.nurseflow.app.core.network.boolField
import com.nurseflow.app.core.network.objectList

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.ui.NfError
import com.nurseflow.app.core.ui.YearMonthField
import com.nurseflow.app.ui.theme.NurseFlowColors as C
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

@Composable
fun WardPolicyScreen(model: WardPolicyViewModel, onBack: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    var confirmation by remember { mutableStateOf<PolicyMutation?>(null) }
    DisposableEffect(model) { model.activate(); onDispose { model.deactivate() } }
    BackHandler(onBack = { if (!state.busy) onBack() })
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            TextButton(onClick = onBack, enabled = !state.busy) { Text("‹ 병동 설정") }
            Text(policyTitles[model.kind].orEmpty(), style = MaterialTheme.typography.titleLarge)
            OutlinedButton(onClick = model::reload, enabled = !state.busy && !state.loading && confirmation == null) { Text("최신 설정 조회") }
        }
        if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        state.error?.let { item { NfError(it) } }
        state.notice?.let { item { Text(it, color = C.secondary) } }
        if (model.canRecover) item { Button(onClick = model::recover, enabled = !state.busy) { Text("같은 요청으로 결과 확인") } }
        if (state.value != null && !state.denied) item {
            key(state.version) {
                val enabled = state.editable && confirmation == null
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (model.kind) {
                    "rules", "night" -> NumberPolicy(model, state, enabled) { confirmation = it }
                    "career" -> CareerPolicy(model, state, enabled) { confirmation = it }
                    "eligibility" -> EligibilityPolicy(state, enabled) { confirmation = it }
                    "support" -> SupportPolicy(state, enabled) { confirmation = it }
                }
                if (model.kind == "night") NightTerms(state, enabled) { confirmation = it }
                }
            }
        }
    }
    confirmation?.let { action -> AlertDialog(onDismissRequest = { confirmation = null }, title = { Text(action.title) }, text = {
        Text(when {
            model.kind == "night" -> "정책·기간 기록을 바꿔요. 실제 배치와 공개본은 그대로예요. 허용 근무 형태는 별도로 정해 주세요."
            model.kind == "support" -> "팀 규칙만 허용하거나 해제해요. 다른 필수 규칙과 공개본은 그대로예요. 해제하면 영향 초안을 재검증해요."
            else -> "비공개 초안의 판정에 영향을 줄 수 있어요. 공개본은 재확정 전까지 유지돼요."
        })
    }, confirmButton = { TextButton(onClick = { confirmation = null; model.save(action) }) { Text("확인하고 저장") } }, dismissButton = { TextButton(onClick = { confirmation = null }) { Text("취소") } }) }
}

private data class NumberField(val key: String, val label: String, val min: Int, val max: Int, val unit: String)
private val ruleFields = listOf(NumberField("maxConsecutiveWorkDays", "최대 연속 근무일", 1, 31, "일"))
private val nightFields = listOf(NumberField("dedicatedHeadcount", "전담 인원", 0, 50, "명"), NumberField("dedicatedRotationMonths", "순환 주기", 1, 12, "개월"), NumberField("dedicatedMinNights", "전담 월 최소 Night", 0, 31, "회"), NumberField("sofNightThreshold", "SOF 기준 · 월 Night", 1, 31, "회 이상"), NumberField("sofDays", "SOF 부여 일수", 0, 31, "일"))

@Composable
private fun NumberPolicy(model: WardPolicyViewModel, state: WardPolicyState, enabled: Boolean, ask: (PolicyMutation) -> Unit) {
    val fields = if (model.kind == "rules") ruleFields else nightFields
    val values = remember { mutableStateMapOf(*fields.map { it.key to state.value!!.intField(it.key).toString() }.toTypedArray()) }
    PolicyCard(if (model.kind == "rules") "바꿀 수 있는 규칙" else "Night 전담 · SOF") {
        fields.forEach { field -> StepNumber(field.label, values[field.key].orEmpty(), field.min, field.max, field.unit, enabled) { values[field.key] = it } }
        Text(if (model.kind == "rules") "OF·SOF만 연속근무를 끊어요. VY·반차는 끊지 않아요." else "SOF는 같은 달 안에 지정하고 이월하지 않아요. 0일이면 필요 진단을 꺼요. 환산시간은 휴일·목표시간에서 정해요.", style = MaterialTheme.typography.bodySmall)
        Button(onClick = { ask(PolicyMutation("정책 변경", if (model.kind == "rules") "consecutive-work-policy" else "night-policy", buildJsonObject { fields.forEach { put(it.key, values[it.key]!!.toInt()) } }, etag = state.etag)) }, enabled = enabled && fields.all { values[it.key]?.toIntOrNull() in it.min..it.max }) { Text("저장") }
    }
    if (model.kind == "rules") {
        PolicyCard("항상 적용 · 서버가 모든 배치에 검사") { listOf("같은 시간 중복 배치 금지", "N · E 다음 날 D 금지", "승인 부재와 겹침 금지", "근무 형태 제한", "팀 지정 D/E/N 양수 수요에 선임 1명").forEach { Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.nurseflow.app.R.drawable.policy_lock), contentDescription = null, modifier = Modifier.size(20.dp)); Text(it) }; HorizontalDivider(color = C.border) } }
        PolicyCard("준비 중") { Text("연속 Night 상한 · N → E 최소 휴식 · 주간 근무시간 상한", color = C.secondary); Text("병원에서 정책을 확정하면 적용해요.", style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun StepNumber(label: String, value: String, min: Int, max: Int, unit: String, enabled: Boolean, change: (String) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { change(((value.toIntOrNull() ?: min) - 1).coerceAtLeast(min).toString()) }, enabled = enabled && (value.toIntOrNull() ?: min) > min) { Text("−") }
            OutlinedTextField(value, change, enabled = enabled, singleLine = true, modifier = Modifier.weight(1f), suffix = { Text(unit) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            TextButton(onClick = { change(((value.toIntOrNull() ?: min) + 1).coerceAtMost(max).toString()) }, enabled = enabled && (value.toIntOrNull() ?: max) < max) { Text("+") }
        }
    }
}

@Composable
private fun CareerPolicy(model: WardPolicyViewModel, state: WardPolicyState, enabled: Boolean, ask: (PolicyMutation) -> Unit) {
    val current = state.value!!
    val thresholds = remember { mutableStateListOf(*(current["stageThresholdMonths"] as JsonArray).map { it.jsonPrimitive.content }.toTypedArray()) }
    var ranks by remember { mutableStateOf((current["ranks"] as JsonArray).joinToString("\n") { it.jsonPrimitive.content }) }
    val rankList = ranks.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val used = state.staff.flatMap { listOfNotNull(it.profile.rank, it.profile.confirmedRank) }.toSet()
    val nums = thresholds.map { it.toIntOrNull() }
    val valid = nums.size == 4 && nums.all { it in 1..600 } && nums.zipWithNext().all { (a, b) -> a!! < b!! } && rankList.size in 1..20 && rankList.distinct().size == rankList.size && rankList.all { it.length <= 30 } && used.all { it in rankList }
    PolicyCard("편성 단계 기준") {
        Text("실제 경력 개월을 5단계로 나누는 기준이에요. 선임 자격과 팀 안 수동 순서는 별도로 관리해요.", style = MaterialTheme.typography.bodySmall)
        thresholds.forEachIndexed { i, value -> StepNumber("${i + 1} → ${i + 2}단계 경계", value, 1, 600, "개월", enabled) { thresholds[i] = it } }
        OutlinedTextField(ranks, { ranks = it }, label = { Text("직급 · 한 줄에 하나") }, modifier = Modifier.fillMaxWidth(), enabled = enabled)
        Text("사용 중인 직급은 유지해 주세요. 현재 사용 중: ${used.joinToString().ifBlank { "없음" }}", style = MaterialTheme.typography.bodySmall)
        Button(onClick = { ask(PolicyMutation("경력 기준 저장", "career-policy", buildJsonObject { put("stageThresholdMonths", JsonArray(nums.map { JsonPrimitive(it!!) })); put("ranks", JsonArray(rankList.map(::JsonPrimitive))) })) }, enabled = enabled && valid) { Text("저장") }
    }
}

private val eligibilityReasons = mapOf("ELIGIBLE" to "편성 대상", "STAFF_INACTIVE" to "간호사 기록 비활성", "DEMO_MODE_DISABLED" to "계정 미연결 · 시연 모드 꺼짐", "MEMBERSHIP_INACTIVE_OR_MISSING" to "소속 비활성 또는 없음", "ADMIN_EXCLUDED" to "관리자 제외")
@Composable
private fun EligibilityPolicy(state: WardPolicyState, enabled: Boolean, ask: (PolicyMutation) -> Unit) {
    val current = state.value!!
    var demo by remember { mutableStateOf(current.boolField("demoMode") == true) }
    PolicyCard("시연 모드") {
        Row(verticalAlignment = Alignment.CenterVertically) { Switch(demo, { demo = it }, enabled = enabled); Text("계정 없는 가상 기록도 포함") }
        Text("시연 모드를 켜면 실제 근무표로 사용하지 마세요. 공개본은 재확정 전까지 그대로예요.", style = MaterialTheme.typography.bodySmall)
        Button(onClick = { ask(PolicyMutation("시연 모드 변경", "roster-eligibility", buildJsonObject { put("demoMode", demo) }, etag = state.etag)) }, enabled = enabled && demo != current.boolField("demoMode")) { Text("저장") }
    }
    val items = current.objectList("items")
    listOf(true, false).forEach { included -> PolicyCard("${if (included) "편성 대상" else "편성 제외"} ${items.count { it.boolField("eligible") == included }}명") {
        items.filter { it.boolField("eligible") == included }.forEach { Text(it.textField("displayName"), style = MaterialTheme.typography.titleSmall); Text(eligibilityReasons[it.textField("reason")] ?: "대상 확인 필요", style = MaterialTheme.typography.bodySmall); HorizontalDivider(color = C.border) }
    } }
}

@Composable
private fun PolicyPicker(label: String, value: String, options: List<Pair<String, String>>, enabled: Boolean, change: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box { OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth(), enabled = enabled) { Text("$label: ${options.firstOrNull { it.first == value }?.second ?: "선택해 주세요"}") }; DropdownMenu(open, { open = false }) { options.forEach { (id, text) -> DropdownMenuItem(text = { Text(text) }, onClick = { change(id); open = false }) } } }
}

@Composable
private fun SupportPolicy(state: WardPolicyState, enabled: Boolean, ask: (PolicyMutation) -> Unit) {
    var revoked by remember { mutableStateOf(false) }
    var nurse by remember { mutableStateOf("") }; var team by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("") }; var end by remember { mutableStateOf("") }
    val shifts = remember { mutableStateListOf<String>() }
    PolicyCard("팀 간 지원 허용") {
        Text("팀 규칙만 허용해요. 다른 필수 규칙은 그대로예요.", style = MaterialTheme.typography.bodySmall)
        Row { FilterChip(!revoked, { revoked = false }, label = { Text("적용 중") }); FilterChip(revoked, { revoked = true }, label = { Text("해제됨") }) }
        state.records.filter { (it.textField("status") == "REVOKED") == revoked }.forEach { record ->
            Text("${state.staff.firstOrNull { it.nurseId == record.textField("nurseId") }?.displayName ?: "이전 간호사"} → ${state.teams.firstOrNull { it.teamId == record.textField("teamId") }?.name ?: "이전 팀"}", style = MaterialTheme.typography.titleSmall)
            Text("${record.textField("startDate")} ~ ${record.textField("endDate")}")
            if (!revoked) OutlinedButton(onClick = { ask(PolicyMutation("지원 허용 해제", "support-allowances/${Uri.encode(record.textField("allowanceId"))}/revoke", buildJsonObject {}, "POST")) }, enabled = enabled) { Text("허용 해제") }
            HorizontalDivider(color = C.border)
        }
    }
    val ownTeam = state.staff.firstOrNull { it.nurseId == nurse }?.team?.teamId
    val validDates = runCatching { val from = LocalDate.parse(start); val to = LocalDate.parse(end); !to.isBefore(from) && to.toEpochDay() - from.toEpochDay() < 366 }.getOrDefault(false)
    PolicyCard("지원 허용 추가") {
        PolicyPicker("간호사", nurse, state.staff.filter { it.active }.map { it.nurseId to it.displayName }, enabled) { nurse = it; team = "" }
        PolicyPicker("배치 팀", team, state.teams.filter { it.teamId != ownTeam }.map { it.teamId to it.name }, enabled) { team = it }
        OutlinedTextField(start, { start = it }, label = { Text("시작일 (YYYY-MM-DD)") }, enabled = enabled, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(end, { end = it }, label = { Text("종료일 (YYYY-MM-DD) · 최대 366일") }, enabled = enabled, modifier = Modifier.fillMaxWidth())
        Text("근무를 고르지 않으면 모든 근무에 적용해요.", style = MaterialTheme.typography.bodySmall)
        state.shifts.forEach { shift -> Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(shift.shiftTypeId in shifts, { if (it) shifts.add(shift.shiftTypeId) else shifts.remove(shift.shiftTypeId) }, enabled = enabled); Text(shift.code) } }
        Button(onClick = { ask(PolicyMutation("지원 허용 추가", "support-allowances", buildJsonObject { put("nurseId", nurse); put("teamId", team); put("startDate", start); put("endDate", end); put("shiftTypeIds", JsonArray(shifts.map(::JsonPrimitive))) }, "POST", key = UUID.randomUUID().toString())) }, enabled = enabled && nurse.isNotBlank() && team.isNotBlank() && validDates && shifts.size <= 20) { Text("지원 허용 추가") }
    }
}

@Composable
private fun NightTerms(state: WardPolicyState, enabled: Boolean, ask: (PolicyMutation) -> Unit) {
    var nurse by remember { mutableStateOf("") }; var start by remember { mutableStateOf("") }; var end by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<JsonObject?>(null) }; var last by remember { mutableStateOf("") }
    PolicyCard("Night 전담 순환") {
        Text("기간 기록은 실제 근무 형태를 자동으로 바꾸지 않아요. 간호사 상세에서 근무 형태를 함께 확인해 주세요.", style = MaterialTheme.typography.bodySmall)
        state.records.forEach { record ->
            OutlinedButton(onClick = { selected = record; last = record.textField("endMonth") }, enabled = enabled && record.textField("status") != "CANCELLED", modifier = Modifier.fillMaxWidth()) { Text("${state.staff.firstOrNull { it.nurseId == record.textField("nurseId") }?.displayName ?: "이전 간호사"} · ${record.textField("startMonth")} ~ ${record.textField("endMonth")}${if (record.textField("status") == "CANCELLED") " · 취소됨" else ""}") }
        }
        selected?.let { record ->
            YearMonthField("마지막 전담 월 (YYYY-MM)", last, enabled) { last = it }
            Text("시작 월의 전월을 입력하면 취소해요. 남은 기간 담당자는 새로 지정해 주세요.", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { ask(PolicyMutation("전담 기간 종료", "night-dedicated-terms/${Uri.encode(record.textField("termId"))}/end", buildJsonObject { put("lastMonth", last) }, "POST")) }, enabled = enabled && runCatching { YearMonth.parse(last).year in 1..9999 }.getOrDefault(false)) { Text("기간 종료 · 취소") }
        }
        PolicyPicker("전담 간호사", nurse, state.staff.filter { it.active }.map { it.nurseId to it.displayName }, enabled) { nurse = it }
        YearMonthField("시작 월 (YYYY-MM)", start, enabled) { start = it }
        YearMonthField("종료 월 · 비우면 순환 주기 사용", end, enabled, optional = true) { end = it }
        val valid = runCatching { val a = YearMonth.parse(start); val b = if (end.isBlank()) a else YearMonth.parse(end); a.year in 1..9999 && b >= a && java.time.temporal.ChronoUnit.MONTHS.between(a, b) < 12 }.getOrDefault(false)
        Button(onClick = { ask(PolicyMutation("전담 기간 추가", "night-dedicated-terms", buildJsonObject { put("nurseId", nurse); put("startMonth", start); if (end.isNotBlank()) put("endMonth", end) }, "POST")) }, enabled = enabled && nurse.isNotBlank() && valid) { Text("전담 기간 추가") }
    }
}

@Composable
private fun PolicyCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 6.dp), colors = CardDefaults.cardColors(containerColor = C.surface)) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { Text(title, style = MaterialTheme.typography.titleMedium); content() } }
}
