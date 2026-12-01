package com.nurseflow.app.feature.roster

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.ui.ShiftChip
import com.nurseflow.app.core.ui.NfError
import com.nurseflow.app.ui.theme.NurseFlowColors as C
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

private fun monthLabel(month: YearMonth) = "${month.year}년 ${month.monthValue}월"
private val weekdays = listOf("월", "화", "수", "목", "금", "토", "일")
private fun dateLabel(date: LocalDate) = "${date.monthValue}월 ${date.dayOfMonth}일 (${weekdays[date.dayOfWeek.value - 1]})"

@Composable
fun PublishedRosterScreen(wardName: String, entry: Int, viewModel: PublishedRosterViewModel, onBack: () -> Unit) {
    LaunchedEffect(entry) { viewModel.enter(entry) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val today = LocalDate.now(ZoneId.of("Asia/Seoul"))
    var selectedDay by rememberSaveable(state.month.toString()) { mutableStateOf(if (YearMonth.from(today) == state.month) today.dayOfMonth else 1) }
    val selected = state.month.atDay(selectedDay.coerceAtMost(state.month.lengthOfMonth()))
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            TextButton(onClick = onBack, contentPadding = PaddingValues(0.dp)) { Text("$wardName ▾", style = MaterialTheme.typography.bodySmall, color = C.secondary) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { viewModel.changeMonth(-1) }, enabled = state.month > YearMonth.of(1, 1)) { Text("‹") }
                Text(monthLabel(state.month), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { viewModel.changeMonth(1) }, enabled = state.month < YearMonth.of(9999, 12)) { Text("›") }
                OutlinedButton(onClick = { viewModel.selectMonth(YearMonth.from(today)); selectedDay = today.dayOfMonth }) { Text("오늘") }
            }
            if (viewModel.canViewWard) Row(Modifier.fillMaxWidth().background(C.subtle, RoundedCornerShape(24.dp)), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(RosterMode.MINE to "내 근무", RosterMode.WARD to "병동 전체").forEach { (mode, label) ->
                    TextButton(onClick = { viewModel.selectMode(mode) }, modifier = Modifier.weight(1f).padding(4.dp).background(if (state.mode == mode) C.surface else C.subtle, RoundedCornerShape(20.dp))) { Text(label, color = if (state.mode == mode) C.text else C.secondary) }
                }
            }
        }
        when (val content = state.content) {
            RosterContent.Loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            RosterContent.NotPublished -> item { RosterCard { Text("아직 확정된 근무표가 없습니다", style = MaterialTheme.typography.titleMedium); Text(monthLabel(state.month)) } }
            RosterContent.NurseIdentityRequired -> item { RosterCard { Text("본인 근무표에 연결된 간호사 정보가 없습니다."); if (viewModel.canViewWard) Button(onClick = { viewModel.selectMode(RosterMode.WARD) }) { Text("병동 전체 보기") } } }
            RosterContent.Forbidden -> item { NfError("이 병동의 근무표를 볼 권한이 없어요.") }
            is RosterContent.Retryable -> item { NfError(content.message); Button(onClick = viewModel::retry) { Text("다시 시도") } }
            is RosterContent.Failed -> item { NfError(content.message) }
            else -> {
                item { RosterCard {
                    Row(Modifier.fillMaxWidth()) { listOf("일", "월", "화", "수", "목", "금", "토").forEachIndexed { i, label -> Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Text(label, color = if (i == 0) C.danger else if (i == 6) C.info else C.secondary, style = MaterialTheme.typography.bodySmall) } } }
                    val offset = state.month.atDay(1).dayOfWeek.value % 7
                    for (week in 0 until (offset + state.month.lengthOfMonth() + 6) / 7) Row(Modifier.fillMaxWidth()) {
                        for (weekday in 0..6) {
                            val number = week * 7 + weekday - offset + 1
                            val inMonth = number in 1..state.month.lengthOfMonth()
                            val date = state.month.atDay(1).plusDays((number - 1).toLong())
                            val codes = when (content) {
                                is RosterContent.Mine -> content.days.filter { it.date == date }.map { it.shiftCode }
                                is RosterContent.Ward -> content.days.firstOrNull { it.date == date }?.groups?.mapNotNull { it.shiftCode }?.distinct().orEmpty()
                                else -> emptyList()
                            }
                            val cell = Modifier.weight(1f).heightIn(min = 60.dp).then(if (inMonth && date == selected) Modifier.border(2.dp, C.brand, RoundedCornerShape(10.dp)).background(C.brandSoft, RoundedCornerShape(10.dp)) else Modifier)
                            TextButton(onClick = { selectedDay = number }, enabled = inMonth, modifier = cell, contentPadding = PaddingValues(vertical = 4.dp, horizontal = 0.dp)) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("${date.dayOfMonth}", color = if (!inMonth) C.muted else if (date == today) C.brandDeep else C.text, style = MaterialTheme.typography.bodySmall)
                                    if (inMonth) codes.forEach { ShiftChip(it) }
                                }
                            }
                        }
                    }
                } }
                item { RosterCard {
                    Text(dateLabel(selected), style = MaterialTheme.typography.titleMedium)
                    when (content) {
                        is RosterContent.Mine -> {
                            val shifts = content.days.filter { it.date == selected }
                            if (shifts.isEmpty()) Text("표시할 근무가 없어요.")
                            shifts.forEach { day -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { ShiftChip(day.shiftCode); Text(day.timeLabel) } }
                        }
                        is RosterContent.Ward -> {
                            val day = content.days.firstOrNull { it.date == selected }
                            if (day == null) Text("표시할 근무가 없어요.")
                            day?.groups?.forEach { g ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { g.shiftCode?.let { ShiftChip(it) }; Text(g.timeLabel, Modifier.weight(1f)); Text("${g.names.size}명") }
                                g.names.forEach { Text(it) }
                                if (g.unfilled > 0) Text("미충원 ${g.unfilled}칸", color = C.warning)
                                HorizontalDivider(color = C.border)
                            }
                        }
                        else -> Unit
                    }
                } }
                item { Text("근무가 표시되지 않은 날짜는 휴가·오프 여부를 뜻하지 않습니다.", style = MaterialTheme.typography.bodySmall, color = C.secondary) }
            }
        }
    }
}

@Composable
private fun RosterCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, C.border), colors = CardDefaults.cardColors(containerColor = C.surface)) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }
}
