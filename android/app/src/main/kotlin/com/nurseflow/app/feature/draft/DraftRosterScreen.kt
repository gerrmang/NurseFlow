package com.nurseflow.app.feature.draft

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.network.*
import com.nurseflow.app.core.ui.ShiftChip
import kotlinx.serialization.json.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DraftRosterScreen(wardName: String, model: DraftRosterViewModel, onBack: () -> Unit, onNavigate: (String) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val activity = generateSequence(LocalContext.current) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()
    DisposableEffect(model) { model.activate(); onDispose { if (activity?.isChangingConfigurations != true) model.deactivate() } }
    var day by rememberSaveable(state.month.toString()) { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf("days") }
    var focusedNurse by rememberSaveable(state.month.toString()) { mutableStateOf<String?>(null) }
    var unfilled by rememberSaveable { mutableStateOf(false) }
    var asking by remember { mutableStateOf<String?>(null) }
    var preserve by rememberSaveable { mutableStateOf(true) }
    BackHandler { if (state.selectedSlot != null) model.selectSlot(null) else if (day != null) day = null else onBack() }
    val roster = state.roster
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onBack) { Text("‹ 홈") }
            TextButton(onClick = model::reload, enabled = !state.busy && !state.loading) { Text("새로고침") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            item {
                Text(wardName, style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = state.editable && state.month.year > 1, onClick = { day = null; model.month(state.month.minusMonths(1)) }) { Text("‹") }
                    Text("${state.month.year}년 ${state.month.monthValue}월${roster?.intField("revision")?.let { " 초안 r$it" }.orEmpty()}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(enabled = state.editable && state.month.year < 9999, onClick = { day = null; model.month(state.month.plusMonths(1)) }) { Text("›") }
                }
                TextButton(onClick = { onNavigate("published") }, enabled = !state.busy) { Text("공개 근무표 보기") }
            }
            if (state.loading || state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            state.notice?.let { item { Text(it, color = if (state.denied || state.conflict || state.uncertain) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) } }
            if (state.denied) item { Text("병동 목록에서 관리자 역할을 확인해 주세요.") }
            state.pending?.let { request -> item {
                DraftCard("처리 결과 확인 필요") { Text("${if (request.kind == "confirm") "확정" else if (request.kind == "generate") "자동배치 시작" else "초안 생성"} 요청이 처리됐을 수 있어요. 편집과 월 이동을 잠가 두었어요."); Button(onClick = model::recover, enabled = !state.busy) { Text("같은 요청으로 결과 확인") } }
            } }
            if ((state.uncertain || state.conflict) && state.pending == null) item { OutlinedButton(onClick = model::acknowledge, enabled = !state.loading && !state.busy && (roster != null || !state.denied)) { Text("최신 결과를 확인했어요") } }
            state.published?.let { published -> item { DraftCard("공개 완료") { Text("${published.textField("month")} · 공개 revision ${published.intField("revision")}"); Button(onClick = { onNavigate("published") }) { Text("공개 근무표 보기") } } } }
            if (!state.loading && !state.denied && roster == null) item {
                DraftCard("근무표 준비") {
                    Text("아직 편집할 초안이 없어요. 필수 설정을 확인한 뒤 시작해 주세요.")
                    state.readiness?.objectList("items")?.forEach { item -> Text("${readinessLabels[item.textField("status")] ?: item.textField("status")} · ${item.textField("message")}") }
                    OutlinedButton(onClick = { onNavigate("setup") }) { Text("설정 확인") }
                    Button(onClick = model::createDraft, enabled = state.editable) { Text("초안 만들기") }
                }
            }
            if (roster != null) {
                val staffing = roster["staffing"] as? JsonObject
                item {
                    Text("초안 · 간호사에게 아직 보이지 않아요.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = unfilled, onClick = { unfilled = !unfilled; tab = "days" }, label = { Text("미충원 ${staffing?.intField("unfilled") ?: "—"}") })
                        AssistChip(onClick = { tab = "diagnostics" }, label = { Text("선임 ${staffing?.intField("seniorUnfilled") ?: "—"}") })
                        AssistChip(onClick = { tab = "hours" }, label = { Text("시간") })
                        AssistChip(onClick = { tab = "diagnostics" }, label = { Text("SOF · 참고") })
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState())) { listOf("days" to "날짜별", "grid" to "전체 격자", "diagnostics" to "진단", "hours" to "시간").forEach { (id, title) -> TextButton(onClick = { tab = id }) { Text(title) } } }
                    state.job?.let { job -> Text("자동배치 ${jobLabels[job.textField("status")] ?: job.textField("status")}${job.intField("progressPercent")?.let { " · $it%" }.orEmpty()}") }
                    if (state.running) OutlinedButton(onClick = { asking = "cancel" }, enabled = !state.busy) { Text("자동배치 취소") }
                    else { Row { Checkbox(checked = preserve, onCheckedChange = { preserve = it }, enabled = state.editable); Text("고정한 배치 유지", Modifier.padding(top = 12.dp)) }; Button(onClick = { asking = "generate" }, enabled = state.editable && state.slots.isNotEmpty()) { Text("자동배치 시작") } }
                    if (roster.boolField("needsRevalidation") == true) Text("설정이 바뀌어 재검증이 필요한 초안이에요.")
                }
                when (tab) {
                    "days" -> {
                        val groups = state.slots.groupBy { it.textField("date") }.toSortedMap().filterValues { rows -> !unfilled || rows.any { it.textField("status") == "UNFILLED" } }
                        if (groups.isEmpty()) item { Text(if (unfilled) "미충원 칸이 없어요." else "근무 칸이 없어요. 근무 설정에서 필요 인원을 입력해 주세요."); OutlinedButton(onClick = { onNavigate("settings") }) { Text("필요 인원 설정") } }
                        items(groups.entries.toList(), key = { it.key }) { (date, slots) ->
                            Card(onClick = { day = if (day == date) null else date }, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = if (slots.any { it.textField("status") == "UNFILLED" }) androidx.compose.foundation.BorderStroke(1.5.dp, com.nurseflow.app.ui.theme.NurseFlowColors.warning) else null) {
                                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text(java.time.LocalDate.parse(date).format(java.time.format.DateTimeFormatter.ofPattern("M월 d일 (E)", java.util.Locale.KOREAN)), style = MaterialTheme.typography.titleSmall)
                                        if (slots.any { it.textField("status") == "UNFILLED" }) Text("미충원 ${slots.count { it.textField("status") == "UNFILLED" }}칸", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.widthIn(max = 170.dp).horizontalScroll(rememberScrollState())) { slots.groupBy { it.textField("shiftCode") }.forEach { (code, rows) -> ShiftChip(code); Text("${rows.count { it.textField("status") == "FILLED" }}/${rows.size}", style = MaterialTheme.typography.labelSmall) } }
                                    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.nurseflow.app.R.drawable.draft_chevron), contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                            }
                            if (day == date) slots.forEach { slot ->
                                OutlinedButton(onClick = { model.selectSlot(slot.textField("slotId")) }, enabled = state.editable, modifier = Modifier.fillMaxWidth()) {
                                    val assignment = slot["assignment"] as? JsonObject
                                    val team = state.teams.firstOrNull { it.textField("teamId") == slot.textField("teamId") }?.textField("name").orEmpty()
                                    ShiftChip(slot.textField("shiftCode")); Text(" $team · ${assignment?.textField("displayName") ?: "미충원"}${if (slot.boolField("seniorRequired") == true) " · 선임 필수" else ""}")
                                }
                            }
                        }
                    }
                    "grid" -> item { DraftReadOnlyGrid(state) }
                    "hours" -> item { DraftHours(state, focusedNurse) { focusedNurse = null } }
                    else -> item { DraftDiagnoses(state, model, onNavigate, focusNurse = { focusedNurse = it; tab = "hours" }, openDate = { day = it; tab = "days" }) }
                }
                item { Button(onClick = { asking = "confirm" }, enabled = state.editable && state.check != null, modifier = Modifier.fillMaxWidth()) { Text("확정 전 확인") }; if ("confirmation-check" in state.failures) Text("확정 점검을 불러오지 못해 공개할 수 없어요. 새로고침해 주세요.", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    val selected = state.slots.firstOrNull { it.textField("slotId") == state.selectedSlot }
    if (selected != null) ModalBottomSheet(onDismissRequest = { model.selectSlot(null) }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        CandidateSheet(state, selected, model, onNavigate)
    }
    when (asking) {
        "generate" -> AlertDialog(onDismissRequest = { asking = null }, title = { Text("자동배치 시작") }, text = { Text(if (preserve) "고정한 배치를 제외한 기존 배정을 지우고 다시 배치해요. 결과는 비공개 초안으로 저장돼요." else "고정 여부와 관계없이 기존 배정을 모두 지우고 다시 배치해요.") }, confirmButton = { TextButton(enabled = state.editable, onClick = { asking = null; model.start(preserve) }) { Text("시작") } }, dismissButton = { TextButton(onClick = { asking = null }) { Text("취소") } })
        "cancel" -> AlertDialog(onDismissRequest = { asking = null }, title = { Text("자동배치 취소") }, text = { Text("취소하면 기존 배정은 유지돼요. 작업이 이미 끝났다면 결과를 조회해요.") }, confirmButton = { TextButton(enabled = state.running && !state.busy, onClick = { asking = null; model.cancelGeneration() }) { Text("자동배치 취소") } }, dismissButton = { TextButton(onClick = { asking = null }) { Text("닫기") } })
        "confirm" -> ConfirmDraftDialog(state, model) { asking = null }
    }
}

@Composable
private fun CandidateSheet(state: MobileDraftState, slot: JsonObject, model: DraftRosterViewModel, navigate: (String) -> Unit) {
    var query by rememberSaveable(slot.textField("slotId")) { mutableStateOf("") }
    var blocked by rememberSaveable(slot.textField("slotId")) { mutableStateOf(false) }
    val current = slot["assignment"] as? JsonObject
    val candidates = state.candidates.orEmpty().filter { it.nurse.textField("displayName").contains(query.trim()) && it.nurse.textField("nurseId") != current?.textField("nurseId") }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 640.dp).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Row { Text("${slot.textField("date")} · ${slot.textField("shiftCode")}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f)); TextButton(onClick = { model.selectSlot(null) }) { Text("닫기") } }; Text(if (slot.boolField("seniorRequired") == true) "선임 필수 칸" else "일반 칸"); current?.let { Text("현재 배치 ${it.textField("displayName")}${if (it.boolField("locked") == true) " · 고정" else ""}"); OutlinedButton(onClick = model::toggleLock, enabled = state.editable) { Text(if (it.boolField("locked") == true) "고정 해제" else "고정") }; OutlinedButton(onClick = model::unassign, enabled = state.editable) { Text("비우기") } }; OutlinedTextField(query, { query = it }, label = { Text("간호사 이름 검색") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
        if (state.candidatesLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("서버에서 가능·불가 사유를 확인하고 있어요.") }
        items(candidates.filter { it.validation.boolField("allowed") == true }, key = { it.nurse.textField("nurseId") }) { candidate ->
            Row(Modifier.fillMaxWidth()) { Column(Modifier.weight(1f)) { Text(candidate.nurse.textField("displayName")); candidate.validation.objectList("softWarnings").forEach { Text(it.textField("message"), style = MaterialTheme.typography.bodySmall) } }; TextButton(onClick = { model.assign(candidate.nurse.textField("nurseId")) }, enabled = state.editable) { Text("배치") } }
        }
        item { TextButton(onClick = { blocked = !blocked }) { Text("배치 불가 ${candidates.count { it.validation.boolField("allowed") == false }}명 ${if (blocked) "숨기기" else "사유 보기"}") } }
        item { Text("휴식일로 바꾸려면 비우기로 근무 배정부터 해제해요. OF·SOF 지정은 별도 저장해요.", style = MaterialTheme.typography.bodySmall); OutlinedButton(enabled = state.editable, onClick = { model.selectSlot(null); navigate("rest/${state.month}/${current?.textField("nurseId").orEmpty()}") }) { Text("OF · SOF 설정 열기") } }
        if (blocked) items(candidates.filter { it.validation.boolField("allowed") == false }, key = { it.nurse.textField("nurseId") }) { candidate -> Column { Text(candidate.nurse.textField("displayName")); candidate.validation.objectList("hardViolations").forEach { Text(it.textField("message"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } } }
    }
}

@Composable
private fun ConfirmDraftDialog(state: MobileDraftState, model: DraftRosterViewModel, close: () -> Unit) {
    val check = state.check
    AlertDialog(onDismissRequest = close, title = { Text("확정 전 확인") }, text = {
        Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("확정하면 간호사 달력에 바로 공개돼요. 서버가 규칙과 확인 항목을 다시 계산해요.")
            if (check == null) Text("확인 항목을 불러오지 못했어요. 최신 초안을 다시 조회해 주세요.")
            else if (check.objectList("blockingViolations").isNotEmpty()) {
                Text("필수 규칙 위반이 있어 확인해도 확정할 수 없어요.", color = MaterialTheme.colorScheme.error)
                check.objectList("blockingViolations").forEach { Text("${it.textField("affectedDate")} ${it.textField("message")}") }
            } else {
                for ((group, label) in listOf("generalUnfilled" to "일반 미충원", "seniorUnfilled" to "선임 미충원")) {
                    val rows = (check[group] as JsonObject).objectList("items")
                    Text("$label ${rows.size}칸", style = MaterialTheme.typography.titleSmall)
                    rows.forEach { row -> Row { Checkbox(checked = row.textField("slotId") in state.ackSlots, enabled = state.editable, onCheckedChange = { model.toggleSlot(row.textField("slotId")) }); Text("${row.textField("date")} ${row.textField("shiftCode")} · ${row.textField("message")}", Modifier.padding(top = 12.dp)) } }
                }
                val hours = (check["hourShortfalls"] as JsonObject).objectList("items")
                Text("목표시간 미달 ${hours.size}명", style = MaterialTheme.typography.titleSmall)
                hours.forEach { row -> Row { Checkbox(checked = hourKey(row) in state.ackHours, enabled = state.editable, onCheckedChange = { model.toggleHour(hourKey(row)) }); Text("${row.textField("displayName")} · ${minutes(row.intField("shortfallMinutes"))} 부족", Modifier.padding(top = 12.dp)) } }
            }
        }
    }, confirmButton = { TextButton(enabled = model.confirmReady, onClick = { close(); model.confirm() }) { Text("확정하고 공개") } }, dismissButton = { TextButton(onClick = close) { Text("취소") } })
}

@Composable
private fun DraftReadOnlyGrid(state: MobileDraftState) {
    val byNurseDate = state.slots.filter { it["assignment"] is JsonObject }.groupBy { (it["assignment"] as JsonObject).textField("nurseId") to it.textField("date") }
    Column(Modifier.horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row { Text("간호사", Modifier.width(100.dp)); (1..state.month.lengthOfMonth()).forEach { Text(it.toString(), Modifier.width(36.dp)) } }
        state.staff.forEach { nurse -> Row { Text(nurse.textField("displayName"), Modifier.width(100.dp)); (1..state.month.lengthOfMonth()).forEach { day -> Box(Modifier.width(36.dp).heightIn(min = 28.dp)) { byNurseDate[nurse.textField("nurseId") to state.month.atDay(day).toString()]?.forEach { ShiftChip(it.textField("shiftCode")) } } } } }
    }
}

@Composable
private fun DraftHours(state: MobileDraftState, focusedNurse: String?, clearFocus: () -> Unit) {
    DraftCard("개인별 시간 · 관리자 전용") {
        if (focusedNurse != null) TextButton(onClick = clearFocus) { Text("전체 간호사 보기") }
        if (state.hours == null) Text("시간 진단을 불러오지 못했어요. 새로고침해 주세요.")
        else state.hours.objectList("items").filter { focusedNurse == null || it.textField("nurseId") == focusedNurse }.sortedByDescending { it.intField("shortfallMinutes") ?: 0 }.forEach { row -> Text(row.textField("displayName"), style = MaterialTheme.typography.titleSmall); Text("실제 ${minutes(row.intField("actualMinutes"))} · 환산 ${minutes(row.intField("creditMinutes"))}\n목표 ${minutes(row.intField("targetMinutes"))} · 잔여 ${minutes(row.intField("remainingMinutes"))}\n부족 ${minutes(row.intField("shortfallMinutes"))} · 초과 ${minutes(row.intField("overtimeMinutes"))}"); HorizontalDivider() }
    }
}

@Composable
private fun DraftDiagnoses(state: MobileDraftState, model: DraftRosterViewModel, navigate: (String) -> Unit, focusNurse: (String) -> Unit, openDate: (String) -> Unit) {
    DraftCard("초안 진단") {
        state.precheck?.objectList("items")?.filter { it.textField("status") != "COMPLETE" }?.forEach { Text(it.textField("message")) }
        OutlinedButton(onClick = { navigate("setup") }) { Text("설정 확인") }
        (state.roster?.get("diagnostics") as? JsonArray)?.filterIsInstance<JsonObject>()?.forEach { row -> Text("${row.textField("affectedDate")} ${row.textField("message")}"); if (state.slots.any { it.textField("date") == row.textField("affectedDate") }) TextButton(onClick = { openDate(row.textField("affectedDate")) }) { Text("해당 날짜 보기") } }
        listOf("generalUnfilled" to "일반 미충원", "seniorUnfilled" to "선임 미충원").forEach { (key, label) ->
            (state.check?.get(key) as? JsonObject)?.objectList("items")?.forEach { row ->
                Text("$label · ${row.textField("date")} ${row.textField("shiftCode")} · ${row.textField("message")}")
                TextButton(enabled = state.editable && state.slots.any { it.textField("slotId") == row.textField("slotId") }, onClick = { model.selectSlot(row.textField("slotId")) }) { Text("${row.textField("date")} ${row.textField("shiftCode")} 현재 칸 보기") }
            }
        }
        (state.check?.get("hourShortfalls") as? JsonObject)?.objectList("items")?.forEach { row -> Text("${row.textField("displayName")} · 목표시간 ${minutes(row.intField("shortfallMinutes"))} 부족"); TextButton(onClick = { focusNurse(row.textField("nurseId")) }) { Text("${row.textField("displayName")} 시간 진단 보기") } }
        val unfilled = (state.job?.get("unfilledSlots") as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
        if (unfilled.isNotEmpty()) {
            Text("자동배치 결과 시점의 미충원 원인", style = MaterialTheme.typography.titleSmall)
            unfilled.forEach { row ->
                Text("${row.textField("date")} ${row.textField("shiftCode")} · ${row.textField("message")}")
                (row["blockers"] as? JsonArray)?.filterIsInstance<JsonObject>()?.forEach { Text("${it.textField("code")} · ${it.intField("nurseCount")}명", style = MaterialTheme.typography.bodySmall) }
                TextButton(enabled = state.editable && state.slots.any { it.textField("slotId") == row.textField("slotId") }, onClick = { model.selectSlot(row.textField("slotId")) }) { Text("현재 칸 보기") }
            }
        }
        state.night?.objectList("items")?.forEach { row -> Text("${row.textField("displayName")} · Night ${row.intField("nightCount")}회 · SOF ${row.intField("sofDays")}/${row.intField("sofRequiredDays")}일"); if (row.textField("sofStatus") == "MISSING") TextButton(enabled = state.editable, onClick = { navigate("rest/${state.month}/${row.textField("nurseId")}") }) { Text("SOF 지정할 날짜 선택") } }
        if (state.failures.isNotEmpty()) Text("일부 진단을 확인하지 못했어요. 새로고침해 주세요.")
        OutlinedButton(onClick = { navigate("rest/${state.month}") }) { Text("OF · SOF 날짜 설정") }
    }
}

@Composable
private fun DraftCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(title, style = MaterialTheme.typography.titleMedium); content() } }
}
private fun minutes(value: Int?): String = value?.let { val absolute = kotlin.math.abs(it); "${if (it < 0) "−" else ""}${absolute / 60}시간${if (absolute % 60 != 0) " ${absolute % 60}분" else ""}" } ?: "—"
private val readinessLabels = mapOf("COMPLETE" to "설정됨", "DEFAULT" to "기본값", "WARNING" to "확인 필요", "MISSING" to "미설정")
