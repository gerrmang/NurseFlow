package com.nurseflow.app.feature.holiday

import com.nurseflow.app.core.ui.*
import com.nurseflow.app.ui.theme.NurseFlowColors as NfC
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.network.HolidayDay
import java.time.DayOfWeek
import java.time.YearMonth

@Composable
fun HolidaySettingsScreen(wardName: String, model: HolidaySettingsViewModel, onBack: () -> Unit, onForbidden: () -> Unit) {
    val s by model.state.collectAsStateWithLifecycle()
    val activity = generateSequence(LocalContext.current) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()
    DisposableEffect(model) { model.activate(); onDispose { if (activity?.isChangingConfigurations != true) model.deactivate() } }
    LaunchedEffect(s.forbidden) { if (s.forbidden) onForbidden() }
    var month by rememberSaveable(s.month) { mutableStateOf(s.month) }
    var date by rememberSaveable(s.month) { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf("WARD_REST_DAY") }
    var name by rememberSaveable { mutableStateOf("") }
    var confirmation by rememberSaveable { mutableStateOf<String?>(null) }
    var refreshDetails by rememberSaveable { mutableStateOf(false) }
    val dirty = s.calendarDirty || s.policyDirty
    val enabled = s.editable && confirmation == null
    fun leave() { if (!s.busy) { if (dirty) confirmation = "leave" else onBack() } }
    BackHandler { leave() }
    NfPage("휴일·목표시간", onBack = { leave() }, caption = wardName,
        trailing = { TextButton(onClick = { if (dirty) confirmation = "reload" else { date = ""; model.reload() } }, enabled = !s.busy && !s.loading) { Text("최신 설정 조회", color = NfC.brand) } }) {
        if (s.loading || s.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = NfC.brand, trackColor = NfC.brandSoft)
        s.notice?.let { NfNote(it) }
        if (s.stale && s.calendar != null) NfNote("최신 설정 조회 전까지 저장할 수 없어요.", tone = Tone.Warning)
        if (s.uncertain) NfSecondaryButton("최신 저장 결과를 확인했어요", model::acknowledge, Modifier.fillMaxWidth(), enabled = !s.stale && !s.busy && !s.loading)
        NfCard {
            NfCardHeader("대상 월", "월 목표는 저장된 정책과 달력으로 서버가 계산해요.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                HolidayField("대상 월 (YYYY-MM)", month, !s.busy && !s.loading && !s.uncertain, Modifier.weight(1f)) { month = it }
                NfSecondaryButton("월 조회", { if (dirty) confirmation = "month" else { date = ""; model.reload(month) } }, enabled = !s.busy && !s.loading && !s.uncertain)
            }
        }
        s.calendar?.let { c ->
            NfCard {
                NfCardHeader("저장된 월 목표", trailing = { if (dirty) NfBadge("미저장 변경 있음", Tone.Warning) })
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(holidayMinutes(c.target.generalTargetMinutes), style = MaterialTheme.typography.headlineMedium, color = NfC.brandDeep)
                    Text("하루 ${holidayMinutes(c.target.dailyStandardMinutes)} 기준", style = MaterialTheme.typography.bodyMedium, color = NfC.secondary, modifier = Modifier.padding(bottom = 3.dp))
                }
                NfMetricRow {
                    NfMetric("목표일", "${c.target.targetDays}", Modifier.weight(1f), tone = Tone.Brand, unit = "일")
                    NfMetric("휴식일", "${c.target.restDays}", Modifier.weight(1f), unit = "일")
                }
                NfLabelValue("주말", "${c.target.weekendDays}일")
                NfLabelValue("평일 공휴일", "${c.target.holidayDays}일")
                NfLabelValue("병동 휴무", "${c.target.wardRestDays}일")
                NfLabelValue("근무일 전환", "${c.target.wardWorkdays}일")
                if (dirty) Text("미저장 변경이 있어요. 위 요약은 저장된 값이에요.", style = MaterialTheme.typography.bodySmall, color = NfC.warning)
            }
            NfCard {
                NfCardHeader("국가 공휴일", trailing = { NfBadge(if (c.holidaySource.configured) "자동 갱신" else "직접 입력", if (c.holidaySource.configured) Tone.Success else Tone.Warning) })
                Text(if (c.holidaySource.configured) "국가 공휴일 자동 갱신 사용" else "자동 공휴일이 꺼져 있어 직접 입력이 필요해요.", style = MaterialTheme.typography.bodyMedium, color = NfC.text)
                NfLabelValue("마지막 갱신", c.holidaySource.fetchedAt?.let { "$it (UTC)" } ?: "아직 가져오지 않음")
                TextButton(onClick = { refreshDetails = !refreshDetails }) { Text("국가 공휴일 갱신 안내") }
                if (refreshDetails) {
                    NfNote("임시공휴일 확인 등에 사용해요. 작년~내년만 가능하며 10분 내 재요청은 저장값을 반환해요.")
                    NfSecondaryButton("공휴일 지금 가져오기", { model.save("refresh") }, Modifier.fillMaxWidth(), enabled = enabled && c.holidaySource.configured)
                }
            }
            NfCard {
                NfCardHeader("휴일 달력", "병동 지정이 국가 공휴일·주말보다 우선해요. 날짜를 눌러 편집해요.")
                val ym = YearMonth.parse(s.month)
                val offset = ym.atDay(1).dayOfWeek.value % 7
                Row(Modifier.fillMaxWidth()) {
                    listOf("일", "월", "화", "수", "목", "금", "토").forEachIndexed { i, d ->
                        Text(d, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                            color = when (i) { 0 -> NfC.danger; 6 -> NfC.info; else -> NfC.muted })
                    }
                }
                val cells = List(offset) { 0 } + (1..ym.lengthOfMonth()).toList()
                cells.chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        (week + List(7 - week.size) { 0 }).forEach { n ->
                            if (n == 0) Spacer(Modifier.weight(1f)) else {
                                val day = ym.atDay(n).toString()
                                val ward = s.days.find { it.date == day }
                                val national = c.publicHolidays.find { it.date == day }
                                val final = ward ?: national
                                val weekend = ym.atDay(n).dayOfWeek in listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
                                val label = final?.let { holidayLabels[it.kind] } ?: if (weekend) "주말" else "평일"
                                val (bg, fg) = dayColors(final?.kind, weekend)
                                val on = date == day
                                val shape = RoundedCornerShape(8.dp)
                                Column(
                                    Modifier.weight(1f).height(48.dp).clip(shape).background(bg)
                                        .border(if (on) 2.dp else 1.dp, if (on) NfC.brand else if (ward != null) fg.copy(alpha = 0.5f) else NfC.border, shape)
                                        .clickable(enabled = enabled, role = Role.Button) { date = day; kind = ward?.kind ?: "WARD_REST_DAY"; name = ward?.name ?: "" }
                                        .semantics {
                                            contentDescription = "$day · $label${ward?.let { " · 병동 지정 ${it.name.orEmpty()}" } ?: ""}${national?.let { " · 국가 공휴일 ${it.name.orEmpty()}" } ?: ""}"
                                            selected = on
                                        },
                                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                                ) {
                                    Text("$n", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = fg)
                                    Text(if (final == null) (if (weekend) "주말" else "") else shortLabel(final.kind), fontSize = 9.sp, lineHeight = 11.sp, color = fg, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                NfLegend(listOf(
                    Triple("평일", NfC.surface, NfC.border), Triple("주말", NfC.subtle, NfC.subtle), Triple("공휴일", NfC.dangerSoft, NfC.dangerSoft),
                    Triple("병동 휴무", NfC.warningSoft, NfC.warningSoft), Triple("근무일 지정", NfC.successSoft, NfC.successSoft),
                ))
                if (date.isNotEmpty()) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(NfC.subtle).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("$date 병동 항목", style = MaterialTheme.typography.titleSmall, color = NfC.text)
                        c.publicHolidays.find { it.date == date }?.let { NfLabelValue("국가 공휴일", it.name ?: holidayLabels[it.kind].orEmpty()) }
                        s.days.find { it.date == date }?.let { NfLabelValue("병동 지정", "${holidayLabels[it.kind]} ${it.name.orEmpty()}".trim()) }
                        Text("날짜 구분", style = MaterialTheme.typography.labelMedium, color = NfC.secondary)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            holidayLabels.forEach { (k, l) -> NfChoiceChip(l, kind == k, { kind = k }, enabled = enabled) }
                        }
                        HolidayField("공개 휴일 이름 (선택)", name, enabled) { if (it.length <= 50) name = it }
                        Text("공휴일 이름 등 공개 정보만 입력해 주세요.", style = MaterialTheme.typography.bodySmall, color = NfC.secondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NfSecondaryButton("달력에 적용", { model.editDay(HolidayDay(date, kind, name.trim().ifEmpty { null })) }, Modifier.weight(1f), enabled = enabled)
                            TextButton(onClick = { model.editDay(HolidayDay(date, kind), remove = true) }, enabled = enabled && s.days.any { it.date == date }) { Text("병동 지정 삭제", color = NfC.danger) }
                        }
                    }
                }
                // Full list exposes holiday names and origins without squeezing text into small day cells.
                val listed = (s.days.map { it.date } + c.publicHolidays.map { it.date }).distinct().sorted()
                if (listed.isNotEmpty()) {
                    NfDivider()
                    Text("이 달 휴일·지정 ${listed.size}건", style = MaterialTheme.typography.titleSmall, color = NfC.text)
                    listed.forEach { d ->
                        val ward = s.days.find { it.date == d }; val national = c.publicHolidays.find { it.date == d }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(d.takeLast(5), style = MaterialTheme.typography.labelMedium, color = NfC.secondary, modifier = Modifier.width(44.dp))
                            Text(ward?.name ?: national?.name ?: holidayLabels[(ward ?: national)?.kind].orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = NfC.text)
                            national?.let { NfBadge(holidayLabels[it.kind] ?: "공휴일", Tone.Danger) }
                            ward?.let { NfBadge("병동 ${holidayLabels[it.kind]}", if (it.kind == "WARD_WORKDAY") Tone.Success else Tone.Warning) }
                        }
                    }
                }
                NfPrimaryButton("달력 저장", { confirmation = "calendar" }, Modifier.fillMaxWidth(), enabled = enabled && s.calendarDirty)
            }
            NfCard {
                NfCardHeader("목표시간 정책", "분 단위로 입력해요. Night 전담의 빈 값은 일반 월 목표 또는 근무 유형 환산시간을 사용해요.")
                s.policy.forEachIndexed { i, v ->
                    if (i == 4) { NfDivider(); Text("Night 전담", style = MaterialTheme.typography.titleSmall, color = NfC.text) }
                    HolidayField("${holidayPolicyLabels[i]} (분)", v, enabled, number = true, suffix = "분",
                        help = v.toIntOrNull()?.let { holidayMinutes(it) } ?: if (i >= 4 && v.isEmpty()) "일반 값 사용" else "유효한 정수를 입력하세요") { model.editPolicy(i, it) }
                }
                if (parseHolidayPolicy(s.policy) == null) NfNote("하루 1~1440분, 환산시간 0~1440분, Night 전담 월 목표 0~44640분으로 입력해 주세요.", tone = Tone.Danger)
                NfPrimaryButton("목표시간 정책 저장", { confirmation = "policy" }, Modifier.fillMaxWidth(), enabled = enabled && s.policyDirty && parseHolidayPolicy(s.policy) != null)
            }
        }
    }
    confirmation?.let { action ->
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text("변경 확인") }, text = { Text(when (action) {
            "calendar" -> "${s.month} 병동 항목 전체를 ${s.days.size}건으로 교체할까요? ${if (s.days.isEmpty()) "모든 병동 지정이 삭제돼요." else ""} 국가 공휴일은 유지돼요."
            "policy" -> "병동 목표시간 정책을 저장할까요? 달력의 미저장 편집은 유지해요."
            "leave" -> "미저장 입력을 버리고 나갈까요?"
            else -> "미저장 달력·목표시간 입력을 버리고 최신 설정을 조회할까요?"
        }) }, confirmButton = { TextButton(enabled = !s.busy && !s.loading, onClick = {
            confirmation = null
            when (action) { "calendar", "policy" -> model.save(action); "leave" -> onBack(); else -> { date = ""; model.reload(if (action == "month") month else s.month) } }
        }) { Text("확인") } }, dismissButton = { TextButton(onClick = { confirmation = null }) { Text("취소") } })
    }
}
@Composable private fun HolidayField(label: String, value: String, enabled: Boolean, modifier: Modifier = Modifier.fillMaxWidth(), number: Boolean = false,
                                     suffix: String? = null, help: String? = null, change: (String) -> Unit) {
    OutlinedTextField(value, change, label = { Text(label) }, enabled = enabled, singleLine = true, modifier = modifier,
        suffix = suffix?.let { { Text(it, color = NfC.secondary) } }, supportingText = help?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text))
}

/** Background and text colour of a day: ward choices first, then national holidays, then weekend or weekday. */
private fun dayColors(kind: String?, weekend: Boolean): Pair<Color, Color> = when (kind) {
    "PUBLIC_HOLIDAY", "SUBSTITUTE_HOLIDAY" -> NfC.dangerSoft to NfC.danger
    "WARD_REST_DAY" -> NfC.warningSoft to NfC.warning
    "WARD_WORKDAY" -> NfC.successSoft to NfC.success
    else -> if (weekend) NfC.subtle to NfC.secondary else NfC.surface to NfC.text
}

private fun shortLabel(kind: String): String = when (kind) {
    "PUBLIC_HOLIDAY" -> "공휴일"; "SUBSTITUTE_HOLIDAY" -> "대체"; "WARD_REST_DAY" -> "병동휴무"; "WARD_WORKDAY" -> "근무일"; else -> ""
}
