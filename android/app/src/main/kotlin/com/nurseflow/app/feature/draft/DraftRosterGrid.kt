package com.nurseflow.app.feature.draft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nurseflow.app.core.ui.ShiftChip
import com.nurseflow.app.ui.theme.NurseFlowColors as C

private val WEEKDAYS = listOf("일", "월", "화", "수", "목", "금", "토")
private val CELL = 34.dp
private val NAME = 84.dp

/**
 * The month as a nurse × date grid, the same editing surface as the web: pick a cell, then a shift, OFF or unassigned.
 * The top line counts placed / required per date (red where short). Edits go through [DraftReviewViewModel], which
 * sends them to the server; nothing here decides whether a change is allowed.
 */
@Composable
fun DraftRosterGrid(s: DraftReviewState, model: DraftReviewViewModel) {
    val roster = s.roster ?: return
    val rests = s.restDays
    val absences = s.absences
    val nurseTeams = s.nurseTeams
    if (rests == null || absences == null || nurseTeams == null) {
        Text("오프·휴가·소속 팀 정보를 불러오지 못해 표를 열 수 없어요. 새로고침해 주세요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        return
    }
    val dates = remember(roster.month) { RosterGridModel.dates(roster.month) }
    val codes = remember(roster.slots) { RosterGridModel.codes(roster.slots) }
    val leave = remember(absences, roster.timeZone) { RosterGridModel.leave(absences, roster.timeZone) }
    val teamIds = remember(nurseTeams, s.teams) { nurseTeams.values.filterNotNull().distinct().sortedBy { s.teams[it] ?: "" } }
    var team by rememberSaveable(roster.rosterId) { mutableStateOf("all") }
    var selected by rememberSaveable(roster.rosterId) { mutableStateOf<String?>(null) }
    val rows = s.nurses.filter { n -> (n.eligible || roster.slots.any { it.assignment?.nurseId == n.nurseId }) &&
        (team == "all" || nurseTeams[n.nurseId] == team) }
    val blank = rows.sumOf { n -> dates.count { d -> RosterGridModel.cell(roster.slots, rests, leave, n.nurseId, d) == null } }

    Text("간호사×날짜 표", style = MaterialTheme.typography.titleSmall, color = C.text)
    Text("칸을 누르고 아래에서 근무·OFF·미배정을 골라요. 서버가 필수 규칙을 확인해 저장해요.", style = MaterialTheme.typography.bodySmall, color = C.secondary)
    if (teamIds.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(team == "all", { team = "all" }, label = { Text("팀 전체") })
        teamIds.forEach { t -> FilterChip(team == t, { team = t }, label = { Text(s.teams[t] ?: "팀") }) }
    }
    if (blank > 0) Text("근무도 오프도 없는 칸 ${blank}개", style = MaterialTheme.typography.labelMedium, color = C.secondary)

    // The picker for the chosen cell sits above the grid so it stays in view while the grid scrolls sideways.
    selected?.split('|')?.takeIf { it.size == 2 }?.let { (nurseId, date) ->
        val nurse = s.nurses.firstOrNull { it.nurseId == nurseId }
        val now = RosterGridModel.cell(roster.slots, rests, leave, nurseId, date)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.subtle).padding(12.dp).testTag("grid-picker"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${nurse?.displayName ?: "간호사"} · ${date.substring(5, 7).trimStart('0')}월 ${date.takeLast(2).trimStart('0')}일(${WEEKDAYS[RosterGridModel.weekday(date)]}) · 지금 ${now ?: "미배정"}",
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = C.text)
            if (now == "VY" || now == "반차") Text("승인 휴가가 있는 날이에요. 근무를 넣으면 서버가 겹치는지 확인해요.", style = MaterialTheme.typography.bodySmall, color = C.secondary)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                codes.forEach { code ->
                    OutlinedButton({ model.setCell(nurseId, date, code) }, enabled = !s.locked && now != code, contentPadding = PaddingValues(horizontal = 10.dp)) { Text(code) }
                }
                OutlinedButton({ model.setOff(nurseId, date) }, enabled = !s.locked && now != "OF", contentPadding = PaddingValues(horizontal = 10.dp)) { Text("OFF") }
                OutlinedButton({ model.setCell(nurseId, date, null) }, enabled = !s.locked && now != null && now != "VY" && now != "반차", contentPadding = PaddingValues(horizontal = 10.dp)) { Text("미배정") }
                TextButton({ selected = null }) { Text("닫기") }
            }
        }
    }

    val scroll = rememberScrollState()
    Row(Modifier.fillMaxWidth().border(1.dp, C.border, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp))) {
        Column(Modifier.width(NAME)) {
            GridLabel("날짜", header = true)
            GridLabel("부족", header = true)
            rows.forEach { GridLabel(it.displayName) }
        }
        Column(Modifier.horizontalScroll(scroll)) {
            Row { dates.forEach { d -> Box(Modifier.size(CELL), contentAlignment = Alignment.Center) {
                Text("${d.takeLast(2).trimStart('0')}\n${WEEKDAYS[RosterGridModel.weekday(d)]}", fontSize = 10.sp, lineHeight = 11.sp,
                    color = when (RosterGridModel.weekday(d)) { 0 -> C.danger; 6 -> C.brand; else -> C.secondary }, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            } } }
            Row { dates.forEach { d ->
                val short = codes.sumOf { c -> RosterGridModel.coverage(roster.slots, d, c).let { (placed, required) -> required - placed } }
                Box(Modifier.size(CELL).semantics { contentDescription = "$d 부족 ${short}명" }, contentAlignment = Alignment.Center) {
                    if (short > 0) Text("$short", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = C.danger)
                }
            } }
            rows.forEach { n -> Row { dates.forEach { d ->
                val key = "${n.nurseId}|$d"
                val code = RosterGridModel.cell(roster.slots, rests, leave, n.nurseId, d)
                Box(Modifier.size(CELL).background(if (selected == key) C.brandSoft else C.surface)
                    .semantics { this.selected = selected == key; contentDescription = "${n.displayName} $d ${code ?: "미배정"}" }
                    .clickable(enabled = !s.locked, role = Role.Button) { selected = if (selected == key) null else key },
                    contentAlignment = Alignment.Center) {
                    if (code != null) ShiftChip(code, size = 24.dp)
                    else Text("–", color = C.muted, fontSize = 12.sp)
                }
            } } }
        }
    }
}

@Composable
private fun GridLabel(text: String, header: Boolean = false) {
    Box(Modifier.height(CELL).fillMaxWidth().background(if (header) C.subtle else C.surface).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
        Text(text, fontSize = if (header) 11.sp else 12.sp, color = if (header) C.secondary else C.text, maxLines = 1, fontWeight = if (header) FontWeight.Normal else FontWeight.Medium)
    }
}
