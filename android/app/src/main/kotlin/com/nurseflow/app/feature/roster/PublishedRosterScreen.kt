package com.nurseflow.app.feature.roster

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import com.nurseflow.app.core.ui.*
import com.nurseflow.app.ui.theme.NurseFlowColors as C
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.time.ZoneId
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth


internal fun monthLabel(month: YearMonth) = "${month.year}년 ${month.monthValue}월"
private val weekdays = listOf("월", "화", "수", "목", "금", "토", "일")
internal fun dateLabel(date: LocalDate) = "${date.monthValue}월 ${date.dayOfMonth}일 (${weekdays[date.dayOfWeek.value - 1]})"

/**
 * A nurse's published roster: their own shifts first, the whole ward when they may see it.
 * Every state that stops the nurse names what they can do next.
 */
@Composable
fun PublishedRosterScreen(
    wardName: String,
    entry: Int,
    viewModel: PublishedRosterViewModel,
    /** Opens preferred days off for the month on screen. */
    onOffRequests: ((YearMonth) -> Unit)? = null,
    /** Admin only: opens the month's draft review on this date to fill its empty slots. */
    onFillDay: ((LocalDate) -> Unit)? = null,
    clock: () -> Instant = Instant::now,
    zone: ZoneId = ZoneId.systemDefault(),
    onBack: () -> Unit,
) {
    LaunchedEffect(entry) { viewModel.enter(entry) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val activity = generateSequence(LocalContext.current) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()
    DisposableEffect(viewModel) { onDispose { if (activity?.isChangingConfigurations != true) viewModel.leave() } }
    val revisionState = viewModel.revisions?.state?.collectAsStateWithLifecycle()?.value
    val changedDates = revisionState?.content?.rows?.map { it.date }?.toSet().orEmpty()
    var showingRevisions by rememberSaveable(state.month.toString(), state.mode) { mutableStateOf(false) }
    if (showingRevisions && revisionState != null && (state.content is RosterContent.Mine || state.content is RosterContent.Ward)) {
        RevisionScreen(state.month, revisionState, { showingRevisions = false }, viewModel::retry)
        return
    }
    // "지금 근무 중" and "다음 근무" follow the clock: re-read at each shift start or end (at least every minute)
    // while the screen is shown, and again whenever the nurse comes back to it.
    var now by remember { mutableStateOf(clock()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mineDays = (state.content as? RosterContent.Mine)?.days.orEmpty()
    LaunchedEffect(lifecycle, mineDays) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                now = clock()
                delay(nextRefreshDelay(mineDays, now).toMillis())
            }
        }
    }
    val today = now.atZone(zone).toLocalDate()
    val m = state.month.monthValue
    Column(Modifier.fillMaxSize().background(C.canvas)) {
        MonthBar(wardName, state.month) { viewModel.changeMonth(it.toLong()) }
        NfDivider()
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (viewModel.canViewWard) Segmented(state.mode == RosterMode.WARD) { ward -> viewModel.selectMode(if (ward) RosterMode.WARD else RosterMode.MINE) }
            if (revisionState != null && (state.content is RosterContent.Mine || state.content is RosterContent.Ward)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (changedDates.isNotEmpty()) NfBadge("직전 공개본에서 변경된 날짜 " + changedDates.size + "일", Tone.Info)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { showingRevisions = true }) { Text("버전 기록 · 변경 비교", color = C.brand) }
                }
            }
            MyOffCard(state.myOff, state.month, viewModel::retryOff)
            when (val content = state.content) {
                RosterContent.Loading -> NfLoading("근무표를 불러오고 있어요…")
                RosterContent.NotPublished -> Notice("${m}월 근무표가 아직 공개되지 않았어요", "관리자가 공개하면 여기에 바로 보여요.") {
                    if (onOffRequests != null && !state.month.isBefore(YearMonth.from(today))) NfPrimaryButton("희망 오프 내기", { viewModel.leavingForOffRequests(); onOffRequests(state.month) })
                    NfSecondaryButton("${state.month.minusMonths(1).monthValue}월 근무표 보기", { viewModel.changeMonth(-1) })
                }
                RosterContent.NurseIdentityRequired -> Notice("내 근무를 찾지 못했어요", "계정이 이 병동의 간호사 정보와 연결되지 않았어요. 병동 관리자에게 연결을 요청해 주세요.") {
                    if (viewModel.canViewWard) NfPrimaryButton("병동 전체 보기", { viewModel.selectMode(RosterMode.WARD) })
                }
                RosterContent.Forbidden -> Notice("이 병동의 근무표를 볼 수 없어요", "병동 소속이나 권한이 바뀌었을 수 있어요. 내 병동 목록에서 다시 확인해 주세요.") {
                    NfPrimaryButton("내 병동 목록으로", onBack)
                }
                is RosterContent.Retryable -> Notice("근무표를 불러오지 못했어요", content.message) {
                    NfPrimaryButton("다시 불러오기", viewModel::retry)
                }
                is RosterContent.Failed -> Notice("근무표를 불러오지 못했어요", content.message) {
                    NfPrimaryButton("다시 불러오기", viewModel::retry)
                }
                is RosterContent.Mine -> MineContent(content.days, content.rests, content.leaves, state.month, today, now, viewModel, changedDates)
                is RosterContent.Ward -> WardContent(content.days, content.rests, content.leaves, state.month, today, changedDates, onFillDay)
            }
            Text(if (state.mode == RosterMode.WARD) "미충원은 사람이 배정되지 않은 근무 칸이에요. 오프(OF)는 근무 칸이 아니라 필요 인원에 들어가지 않아요."
                else "OF·SOF는 관리자가 정한 오프, VY·반차는 승인된 휴가예요. –는 근무도 오프도 아직 정해지지 않은 미배정 날이에요.", style = MaterialTheme.typography.bodySmall, color = C.muted)
        }
    }
}

/** Month header of the roster tab (web roster-month): ward caption, arrows and the month. */
@Composable
private fun MonthBar(wardName: String, month: YearMonth, onMove: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().background(C.surface).padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onMove(-1) }, modifier = Modifier.semantics { contentDescription = "이전 달" }) { NfIcon(NfIcons.back, C.secondary) }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(wardName, style = MaterialTheme.typography.labelMedium, color = C.muted, maxLines = 1)
            Text("${monthLabel(month)} 근무표", style = MaterialTheme.typography.titleLarge, color = C.text, modifier = Modifier.semantics { heading() })
        }
        IconButton(onClick = { onMove(1) }, modifier = Modifier.semantics { contentDescription = "다음 달" }) { NfIcon(NfIcons.chevron, C.secondary) }
    }
}

/** 내 근무 / 병동 전체 (web segmented). */
@Composable
private fun Segmented(ward: Boolean, onSelect: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.subtle).padding(4.dp)) {
        listOf(false to "내 근무", true to "병동 전체").forEach { (value, label) ->
            val selected = ward == value
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(RoundedCornerShape(9.dp)).background(if (selected) C.surface else Color.Transparent)
                    .selectable(selected, role = Role.Tab) { onSelect(value) },
                contentAlignment = Alignment.Center,
            ) { Text(label, style = MaterialTheme.typography.titleSmall, color = if (selected) C.brandDeep else C.secondary) }
        }
    }
}

/** About five rows; more scroll inside the card. */
private val MyOffListMaxHeight = 136.dp

/** The nurse's own preferred days off for the month: a one-line summary that opens into dates and statuses. */
@Composable
private fun MyOffCard(off: MyOffState, month: YearMonth, onRetry: () -> Unit) {
    if (off == MyOffState.Hidden) return
    var open by rememberSaveable { mutableStateOf(false) }
    NfCard(Modifier.semantics { contentDescription = "내 희망 오프" }, padding = 14.dp) {
        when (off) {
            MyOffState.Loading -> Text("${month.monthValue}월 내 희망 오프 불러오는 중…", style = MaterialTheme.typography.bodyMedium, color = C.muted)
            MyOffState.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("희망 오프 상태를 불러오지 못했어요.", style = MaterialTheme.typography.bodyMedium, color = C.danger, modifier = Modifier.weight(1f))
                TextButton(onClick = onRetry) { Text("다시 불러오기", color = C.brand) }
            }
            is MyOffState.Loaded -> {
                val summary = myOffSummary(off.items)
                if (off.items.isEmpty()) Text("${month.monthValue}월에 낸 희망 오프가 없어요.", style = MaterialTheme.typography.bodyMedium, color = C.secondary)
                else {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { open = !open }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("${month.monthValue}월 내 희망 오프 · $summary", style = MaterialTheme.typography.bodyLarge, color = C.text, modifier = Modifier.weight(1f))
                        Text(if (open) "접기" else "보기", style = MaterialTheme.typography.labelMedium, color = C.brand)
                    }
                    if (open) {
                        // A long list scrolls inside the card so the roster below keeps its space.
                        Column(Modifier.fillMaxWidth().heightIn(max = MyOffListMaxHeight).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            off.items.forEach { o -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(dateLabel(o.date), style = MaterialTheme.typography.bodyMedium, color = C.text, modifier = Modifier.weight(1f))
                                NfBadge(myOffLabels[o.status].orEmpty(), when (o.status) { "CONFIRMED" -> Tone.Success; "REJECTED" -> Tone.Danger; else -> Tone.Warning })
                            } }
                        }
                        if (off.items.any { it.status == "SUBMITTED" }) Text("검토 중인 날은 관리자가 확정해야 근무에서 빠져요.", style = MaterialTheme.typography.bodySmall, color = C.muted)
                    }
                }
            }
            MyOffState.Hidden -> Unit
        }
    }
}

@Composable
private fun Notice(title: String, body: String, actions: @Composable () -> Unit) {
    NfCard {
        Text(title, style = MaterialTheme.typography.titleMedium, color = C.text, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = C.secondary)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
    }
}

private val SUNDAY_FIRST = listOf("일", "월", "화", "수", "목", "금", "토")

/**
 * Month grid, Sunday first (web roster-calendar): each day shows its shift chips; tapping a day selects it.
 * [codes] gives the chips of a day; [changed] marks days that differ from the previous publication.
 */
@Composable
private fun MonthGrid(month: YearMonth, today: LocalDate, selected: LocalDate, codes: (LocalDate) -> List<String>, changed: (LocalDate) -> Boolean,
                      short: (LocalDate) -> Boolean = { false }, onSelect: (LocalDate) -> Unit) {
    NfCard(padding = 10.dp) {
        Row(Modifier.fillMaxWidth()) {
            SUNDAY_FIRST.forEachIndexed { i, d ->
                Text(d, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall,
                    color = when (i) { 0 -> C.danger; 6 -> C.info; else -> C.muted })
            }
        }
        Spacer(Modifier.height(6.dp))
        val lead = month.atDay(1).dayOfWeek.value % 7
        val cells = List(lead) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                (0 until 7).forEach { i ->
                    val date = week.getOrNull(i)
                    Box(Modifier.weight(1f).padding(2.dp)) {
                        if (date != null) {
                            val isSelected = date == selected
                            val dayCodes = codes(date)
                            val isShort = short(date)
                            Column(
                                Modifier.fillMaxWidth().heightIn(min = 58.dp).clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) C.brandSoft else Color.Transparent)
                                    .then(if (date == today) Modifier.border(1.dp, C.brand, RoundedCornerShape(10.dp)) else Modifier)
                                    .selectable(isSelected, role = Role.Button) { onSelect(date) }
                                    .semantics { contentDescription = "${dateLabel(date)}${if (date == today) " 오늘" else ""} ${dayCodes.joinToString(" ") { if (it == UNASSIGNED_MARK) "미배정" else it }.ifEmpty { "근무 없음" }}${if (isShort) " 인원 부족" else ""}${if (changed(date)) " 변경됨" else ""}" }
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${date.dayOfMonth}", style = MaterialTheme.typography.labelMedium,
                                        color = if (date == today) C.brand else C.text, fontWeight = if (date == today) FontWeight.Bold else FontWeight.Medium)
                                    if (changed(date)) Box(Modifier.padding(start = 2.dp).size(5.dp).clip(CircleShape).background(C.info))
                                    if (isShort) Box(Modifier.padding(start = 2.dp).size(5.dp).clip(CircleShape).background(C.danger))
                                }
                                dayCodes.take(2).forEach { if (it == UNASSIGNED_MARK) UnassignedChip(22.dp) else ShiftChip(it, size = 22.dp) }
                                if (dayCodes.size > 2) Text("+${dayCodes.size - 2}", style = MaterialTheme.typography.labelSmall, color = C.muted)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun initialSelection(month: YearMonth, today: LocalDate) = if (YearMonth.from(today) == month) today else month.atDay(1)

@Composable
private fun MineContent(days: List<MineDay>, rests: Map<LocalDate, String>, leaves: Map<LocalDate, String>, month: YearMonth, today: LocalDate, now: Instant, viewModel: PublishedRosterViewModel, changedDates: Set<String>) {
    if (days.isEmpty() && rests.isEmpty() && leaves.isEmpty()) {
        Notice("${month.monthValue}월에 배정된 근무가 없어요", "근무표는 공개됐지만 내 근무가 없어요. 다르다면 병동 관리자에게 확인해 주세요.") {
            if (viewModel.canViewWard) NfSecondaryButton("병동 전체 보기", { viewModel.selectMode(RosterMode.WARD) })
        }
        return
    }
    var selected by rememberSaveable(month.toString()) { mutableStateOf(initialSelection(month, today).toString()) }
    val selectedDate = LocalDate.parse(selected)
    // The next shift is what a nurse opens the app for: the one running now, or the next to start.
    nextShift(days, now)?.let { (next, inProgress) ->
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(C.heroBrush).padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (inProgress) "지금 근무 중" else if (next.date == today) "오늘 근무" else "다음 근무", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.85f))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ShiftChip(next.shiftCode, size = 34.dp)
                Column {
                    Text(dateLabel(next.date), style = MaterialTheme.typography.titleMedium, color = Color.White)
                    Text(next.timeLabel, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f))
                }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("${month.monthValue}월 근무", style = MaterialTheme.typography.titleSmall, color = C.text)
        (shiftCounts(days) + rests.values.groupingBy { it }.eachCount().toList() + leaves.values.groupingBy { it }.eachCount().toList()).forEach { (code, n) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "$code ${n}번" }) {
                ShiftChip(code, size = 22.dp); Text("$n", style = MaterialTheme.typography.labelMedium, color = C.secondary)
            }
        }
    }
    MonthGrid(month, today, selectedDate, codes = { d -> mineDayCodes(days, rests, d, leaves) },
        changed = { it.toString() in changedDates }) { selected = it.toString() }
    val onDay = days.filter { it.date == selectedDate }
    val rest = rests[selectedDate]
    val leave = leaves[selectedDate]
    NfCard {
        Text(dateLabel(selectedDate) + if (selectedDate == today) " · 오늘" else "", style = MaterialTheme.typography.titleMedium, color = C.text)
        if (selected in changedDates) { Spacer(Modifier.height(4.dp)); NfBadge("변경 · 직전 공개본과 달라졌어요", Tone.Info) }
        Spacer(Modifier.height(10.dp))
        if (leave != null) Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ShiftChip(leave); Text(if (leave == "반차") "승인된 반차가 있는 날이에요." else "승인된 휴가(VY)예요.", style = MaterialTheme.typography.bodyLarge, color = C.text)
        }
        if (onDay.isEmpty() && leave == null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // OFF only where the roster states it; otherwise the day is unassigned, not a day off.
            if (rest != null) { ShiftChip(rest); Text(if (rest == "SOF") "Night 보상 오프예요." else "오프예요. 쉬는 날이에요.", style = MaterialTheme.typography.bodyLarge, color = C.text) }
            else { UnassignedChip(); Text("미배정이에요. 근무도 오프도 아직 정해지지 않았어요.", style = MaterialTheme.typography.bodyMedium, color = C.secondary) }
        }
        onDay.forEach { day ->
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ShiftChip(day.shiftCode); Text(day.timeLabel, style = MaterialTheme.typography.bodyLarge, color = C.text)
            }
        }
    }
}

@Composable
private fun WardContent(days: List<WardDay>, rests: Map<LocalDate, List<WardRest>>, leaves: Map<LocalDate, List<WardRest>>, month: YearMonth, today: LocalDate, changedDates: Set<String>, onFillDay: ((LocalDate) -> Unit)? = null) {
    if (days.isEmpty()) {
        Notice("이번 달 병동 근무가 없어요", "공개된 근무표에 배치된 근무가 없어요.") {}
        return
    }
    var selected by rememberSaveable(month.toString()) { mutableStateOf(initialSelection(month, today).toString()) }
    val selectedDate = LocalDate.parse(selected)
    val shortDays = days.filter { it.short }.map { it.date }.toSet()
    if (shortDays.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NfBadge("인원이 부족한 날 ${shortDays.size}일", Tone.Danger)
        Text("빨간 점이 있는 날을 눌러 이유를 확인해요.", style = MaterialTheme.typography.bodySmall, color = C.muted)
    }
    MonthGrid(month, today, selectedDate,
        codes = { d -> days.firstOrNull { it.date == d }?.groups?.filter { it.names.isNotEmpty() }?.map { it.code.ifEmpty { "근무" } }?.distinct().orEmpty() },
        changed = { it.toString() in changedDates }, short = { it in shortDays }) { selected = it.toString() }
    val day = days.firstOrNull { it.date == selectedDate }
    NfCard {
        Text(dateLabel(selectedDate) + if (selectedDate == today) " · 오늘" else "", style = MaterialTheme.typography.titleMedium, color = C.text)
        if (selected in changedDates) { Spacer(Modifier.height(4.dp)); NfBadge("변경 · 직전 공개본과 달라졌어요", Tone.Info) }
        Spacer(Modifier.height(10.dp))
        if (day != null && day.short) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.dangerSoft).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("인원이 부족해요", style = MaterialTheme.typography.titleSmall, color = C.danger)
                shortageLines(day).forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = C.text) }
                Text("필요 인원만큼 배치되지 않은 채 공개됐어요.", style = MaterialTheme.typography.bodySmall, color = C.secondary)
                onFillDay?.let { fill -> Spacer(Modifier.height(4.dp)); NfPrimaryButton("이 날 근무 채우기", { fill(selectedDate) }, Modifier.fillMaxWidth()) }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (day == null || day.groups.isEmpty()) Text("이날은 배치된 근무가 없어요.", style = MaterialTheme.typography.bodyMedium, color = C.secondary)
        day?.groups?.forEachIndexed { i, g ->
            if (i > 0) { Spacer(Modifier.height(8.dp)); NfDivider(); Spacer(Modifier.height(8.dp)) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShiftChip(g.code.ifEmpty { "근무" })
                Text(g.timeLabel, style = MaterialTheme.typography.bodyMedium, color = C.secondary, modifier = Modifier.weight(1f))
                if (g.unfilled > 0) NfBadge("미충원 ${g.unfilled}", Tone.Danger)
            }
            Spacer(Modifier.height(6.dp))
            if (g.byTeam.isNotEmpty()) g.byTeam.forEach { (team, names) ->
                Row(Modifier.padding(vertical = 2.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(team, style = MaterialTheme.typography.labelMedium, color = C.secondary, modifier = Modifier.widthIn(min = 56.dp))
                    Text(names.joinToString(", "), style = MaterialTheme.typography.bodyLarge, color = C.text)
                }
            }
            else Text(if (g.names.isEmpty()) "배치 없음" else g.names.joinToString(", "), style = MaterialTheme.typography.bodyLarge, color = C.text)
        }
        // OFF is not a slot: it is listed apart and never counts toward 미충원.
        rests[selectedDate]?.takeIf { it.isNotEmpty() }?.let { off ->
            Spacer(Modifier.height(8.dp)); NfDivider(); Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShiftChip("OF"); Text("오프 ${off.size}명", style = MaterialTheme.typography.bodyMedium, color = C.secondary)
            }
            Spacer(Modifier.height(6.dp))
            Text(off.joinToString(", ") { if (it.kind == "OF") it.name else "${it.name}(${it.kind})" }, style = MaterialTheme.typography.bodyLarge, color = C.text)
        }
        leaves[selectedDate]?.takeIf { it.isNotEmpty() }?.let { away ->
            Spacer(Modifier.height(8.dp)); NfDivider(); Spacer(Modifier.height(8.dp))
            Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShiftChip("VY"); Text("휴가 ${away.size}명", style = MaterialTheme.typography.bodyMedium, color = C.secondary)
            }
            Spacer(Modifier.height(6.dp))
            Text(away.joinToString(", ") { if (it.kind == "VY") it.name else "${it.name}(${it.kind})" }, style = MaterialTheme.typography.bodyLarge, color = C.text)
        }
    }
}

/** A nurse-day with neither a shift nor a stated OFF: a dashed, empty mark so it never reads as OF. */
@Composable
private fun UnassignedChip(size: androidx.compose.ui.unit.Dp = 28.dp) {
    Box(Modifier.defaultMinSize(size, size).border(1.dp, C.borderStrong, RoundedCornerShape(6.dp)).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        Text(UNASSIGNED_MARK, color = C.muted, fontWeight = FontWeight.Bold, fontSize = if (size >= 28.dp) 13.sp else 11.sp, maxLines = 1)
    }
}
