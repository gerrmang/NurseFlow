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
import com.nurseflow.app.core.ui.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import com.nurseflow.app.ui.theme.NurseFlowColors as C

private val WEEKDAYS = listOf("일", "월", "화", "수", "목", "금", "토")
private val CELL = 36.dp
private val HEAD = 40.dp
private val NAME = 76.dp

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

    NfCard(padding = 14.dp) {
        NfCardHeader("간호사×날짜 표", "칸을 누르고 근무·OFF·미배정을 골라요. 서버가 필수 규칙을 확인해 저장해요.",
            trailing = { if (blank > 0) NfBadge("빈 칸 $blank", Tone.Warning) else NfBadge("모두 채움", Tone.Success) })
        if (teamIds.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NfChoiceChip("팀 전체", team == "all", { team = "all" })
            teamIds.forEach { t -> NfChoiceChip(s.teams[t] ?: "팀", team == t, { team = t }) }
        }
        NfLegend((codes + listOf("OF", "VY")).distinct().map { code -> shiftColors(code).let { (bg, _) -> Triple(code, bg, bg) } } +
            listOf(Triple("주말 열", C.subtle, C.subtle)))
    }

    // The picker for the chosen cell sits above the grid so it stays in view while the grid scrolls sideways.
    selected?.split('|')?.takeIf { it.size == 2 }?.let { (nurseId, date) ->
        val nurse = s.nurses.firstOrNull { it.nurseId == nurseId }
        val now = RosterGridModel.cell(roster.slots, rests, leave, nurseId, date)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.brandSoft).border(1.dp, C.brand, RoundedCornerShape(14.dp)).padding(12.dp).testTag("grid-picker"),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NfAvatar(nurse?.displayName ?: "간", 32.dp)
                Column(Modifier.weight(1f)) {
                    Text("${nurse?.displayName ?: "간호사"} · ${date.substring(5, 7).trimStart('0')}월 ${date.takeLast(2).trimStart('0')}일(${WEEKDAYS[RosterGridModel.weekday(date)]})",
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = C.text)
                    Text("지금 ${now ?: "미배정"}", style = MaterialTheme.typography.bodySmall, color = C.secondary)
                }
                if (now != null) ShiftChip(now)
                TextButton({ selected = null }) { Text("닫기", color = C.brand) }
            }
            if (now == "VY" || now == "반차") Text("승인 휴가가 있는 날이에요. 근무를 넣으면 서버가 겹치는지 확인해요.", style = MaterialTheme.typography.bodySmall, color = C.secondary)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                codes.forEach { code -> PickButton(code, code, !s.locked && now != code) { model.setCell(nurseId, date, code) } }
                PickButton("OFF", "OF", !s.locked && now != "OF") { model.setOff(nurseId, date) }
                PickButton("미배정", null, !s.locked && now != null && now != "VY" && now != "반차") { model.setCell(nurseId, date, null) }
            }
        }
    }

    // Date and shortage rows stay on top and names stay on the left while the body scrolls both ways.
    val scroll = rememberScrollState()
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(C.surface).border(1.dp, C.border, shape)) {
        Row {
            Column(Modifier.width(NAME)) {
                GridLabel("날짜", header = true, height = HEAD)
                GridLabel("부족", header = true)
            }
            Column(Modifier.horizontalScroll(scroll)) {
                Row { dates.forEach { d ->
                    val wd = RosterGridModel.weekday(d)
                    Column(Modifier.width(CELL).height(HEAD).background(if (wd == 0 || wd == 6) C.subtle else C.surface),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text(d.takeLast(2).trimStart('0'), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = when (wd) { 0 -> C.danger; 6 -> C.info; else -> C.text })
                        Text(WEEKDAYS[wd], fontSize = 10.sp, lineHeight = 12.sp, color = when (wd) { 0 -> C.danger; 6 -> C.info; else -> C.muted })
                    }
                } }
                Row { dates.forEach { d ->
                    val short = codes.sumOf { c -> RosterGridModel.coverage(roster.slots, d, c).let { (placed, required) -> required - placed } }
                    Box(Modifier.size(CELL).background(C.subtle).semantics { contentDescription = "$d 부족 ${short}명" }, contentAlignment = Alignment.Center) {
                        if (short > 0) Box(Modifier.defaultMinSize(22.dp, 20.dp).clip(RoundedCornerShape(6.dp)).background(C.dangerSoft).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                            Text("$short", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = C.danger)
                        } else Text("✓", fontSize = 11.sp, color = C.success)
                    }
                } }
            }
        }
        HorizontalDivider(color = C.borderStrong)
        Row(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
            Column(Modifier.width(NAME)) { rows.forEachIndexed { i, n -> GridLabel(n.displayName, stripe = i % 2 == 1) } }
            Column(Modifier.horizontalScroll(scroll)) {
                rows.forEachIndexed { i, n -> Row { dates.forEach { d ->
                    val key = "${n.nurseId}|$d"
                    val code = RosterGridModel.cell(roster.slots, rests, leave, n.nurseId, d)
                    val wd = RosterGridModel.weekday(d)
                    val on = selected == key
                    Box(Modifier.size(CELL)
                        .background(when { on -> C.brandSoft; wd == 0 || wd == 6 -> C.subtle; i % 2 == 1 -> Color(0xFFFAFAFA); else -> C.surface })
                        .then(if (on) Modifier.border(2.dp, C.brand) else Modifier)
                        .semantics { this.selected = on; contentDescription = "${n.displayName} $d ${code ?: "미배정"}" }
                        .clickable(enabled = !s.locked, role = Role.Button) { selected = if (on) null else key },
                        contentAlignment = Alignment.Center) {
                        if (code != null) ShiftChip(code, size = 26.dp)
                        else Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(C.borderStrong))
                    }
                } } }
            }
        }
    }
}

@Composable
private fun PickButton(text: String, code: String?, enabled: Boolean, onClick: () -> Unit) {
    val (bg, fg) = if (code != null) shiftColors(code) else C.surface to C.secondary
    Box(
        Modifier.heightIn(min = 40.dp).defaultMinSize(minWidth = 48.dp).clip(RoundedCornerShape(10.dp))
            .background(if (enabled) bg else C.subtle).border(1.dp, if (enabled) fg.copy(alpha = 0.35f) else C.border, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (enabled) fg else C.muted) }
}

@Composable
private fun GridLabel(text: String, header: Boolean = false, stripe: Boolean = false, height: androidx.compose.ui.unit.Dp = CELL) {
    Box(Modifier.height(height).fillMaxWidth().background(if (header) C.subtle else if (stripe) Color(0xFFFAFAFA) else C.surface).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
        Text(text, fontSize = if (header) 11.sp else 12.sp, color = if (header) C.secondary else C.text, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, fontWeight = if (header) FontWeight.Normal else FontWeight.Medium)
    }
}
