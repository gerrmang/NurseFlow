package com.nurseflow.app.feature.schedule

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nurseflow.app.core.network.*
import java.time.YearMonth

data class DemandPreset(val teamId: String?, val shiftTypeId: String, val weekday: Int, val restday: Int)
fun buildDemandTemplate(month: YearMonth, calendar: HolidayCalendar, presets: List<DemandPreset>): List<ScheduleRequirement> {
    require(calendar.month == month.toString() && presets.all { it.weekday in 0..100 && it.restday in 0..100 }) { "월·기본 인원을 확인해 주세요." }
    val overrides = calendar.days.associate { it.date to it.kind }
    val publicDays = calendar.publicHolidays.map { it.date }.toSet()
    val rows = (1..month.lengthOfMonth()).flatMap { number ->
        val day = month.atDay(number); val date = day.toString(); val kind = overrides[date]
        val rest = if (kind != null) kind != "WARD_WORKDAY" else date in publicDays || day.dayOfWeek.value in listOf(6, 7)
        presets.map { ScheduleRequirement(date, it.shiftTypeId, if (rest) it.restday else it.weekday, emptyList(), it.teamId) }
    }
    require(rows.size <= 1000 && rows.sumOf { it.requiredCount } <= 10000) { "수요 항목 1,000개·총 필요 인원 10,000명 이하여야 해요." }
    return rows
}

@Composable
fun DemandTemplateEditor(data: ScheduleData, state: ScheduleState, model: ScheduleSettingsViewModel, onApply: (List<ScheduleRequirement>) -> Unit) {
    val values = remember { mutableStateMapOf<String, String>() }
    val teams = data.teams.map { it.teamId to it.name }.ifEmpty { listOf("" to "팀 미지정") }
    val shifts = data.shifts.value.items.filter { it.active && it.kind != "OTHER" }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.version, state.editable) { if (state.editable && state.demandCalendar == null && state.demandCalendarError == null) model.loadDemandCalendar() }
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("기본값 · 한 번에 채우기", style = MaterialTheme.typography.titleMedium)
        Text("이번 달 새 입력을 작성해요. 저장된 휴일 달력의 병동 지정이 공휴일·주말보다 우선해요.", style = MaterialTheme.typography.bodySmall)
        teams.forEach { (team, name) ->
            Text(name, style = MaterialTheme.typography.titleSmall)
            shifts.forEach { shift ->
                Text("${shift.code}${if (team.isNotBlank()) " · 양수 수요는 선임 1 포함" else ""}", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(false to "평일", true to "주말·공휴일").forEach { (rest, title) ->
                    val key = "$team:${shift.shiftTypeId}:$rest"
                    OutlinedTextField(values[key] ?: "0", { values[key] = it }, label = { Text(title) }, singleLine = true, enabled = state.editable, modifier = Modifier.weight(1f))
                } }
            }
        }
        Text("적용하면 작업 중인 새 목록·필요 자격을 다시 작성해요. 아직 서버에 저장하지 않아요. 날짜별 예외와 자격을 확인한 뒤 전체 교체를 저장해 주세요.", style = MaterialTheme.typography.bodySmall)
        (error ?: state.demandCalendarError)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.demandCalendar == null) TextButton(onClick = model::loadDemandCalendar, enabled = state.editable) { Text("휴일 달력 다시 조회") }
        Button(enabled = state.editable && state.demandCalendar != null && shifts.isNotEmpty(), onClick = {
            try {
                val presets = teams.flatMap { (team, _) -> shifts.map { shift -> DemandPreset(team.ifEmpty { null }, shift.shiftTypeId, (values["$team:${shift.shiftTypeId}:false"] ?: "0").toInt(), (values["$team:${shift.shiftTypeId}:true"] ?: "0").toInt()) } }
                val rows = buildDemandTemplate(YearMonth.parse(state.month), state.demandCalendar!!, presets)
                require(rows.any { it.requiredCount > 0 }) { "필요한 인원을 입력해 주세요." }
                onApply(rows); error = null
            } catch (ex: IllegalArgumentException) { error = ex.message ?: "기본값을 확인해 주세요." }
        }) { Text("새 목록을 기본값으로 채우기") }
    } }
}
