package com.nurseflow.app.feature.roster

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.TextStyle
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

// Agreed type scale: 18 title · 15 body · 13 caption.
private val TitleStyle = TextStyle(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
private val SectionStyle = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
private val BodyStyle = TextStyle(fontSize = 15.sp, lineHeight = 22.sp)
private val CaptionStyle = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)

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
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text("‹ 내 병동") }
        Text(wardName, style = CaptionStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { viewModel.changeMonth(-1) }, modifier = Modifier.semantics { contentDescription = "이전 달" }) { Text("‹") }
            Text("${monthLabel(state.month)} 근무표", style = TitleStyle, modifier = Modifier.weight(1f).semantics { heading() })
            OutlinedButton(onClick = { viewModel.changeMonth(1) }, modifier = Modifier.semantics { contentDescription = "다음 달" }) { Text("›") }
        }
        if (viewModel.canViewWard) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(state.mode == RosterMode.MINE, { viewModel.selectMode(RosterMode.MINE) }, { Text("내 근무", style = BodyStyle) })
                FilterChip(state.mode == RosterMode.WARD, { viewModel.selectMode(RosterMode.WARD) }, { Text("병동 전체", style = BodyStyle) })
            }
        }
        if (revisionState != null && (state.content is RosterContent.Mine || state.content is RosterContent.Ward)) {
            OutlinedButton(onClick = { showingRevisions = true }) { Text("버전 기록 · 변경 비교") }
            if (changedDates.isNotEmpty()) Text("직전 공개본에서 변경된 날짜 "+changedDates.size+"일")
        }
        MyOffCard(state.myOff, state.month, viewModel::retryOff)
        when (val content = state.content) {
            RosterContent.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = "근무표 불러오는 중" })
            RosterContent.NotPublished -> Notice("${m}월 근무표가 아직 공개되지 않았어요", "관리자가 공개하면 여기에 바로 보여요.") {
                if (onOffRequests != null && !state.month.isBefore(YearMonth.from(today))) Button(onClick = { viewModel.leavingForOffRequests(); onOffRequests(state.month) }) { Text("희망 오프 내기") }
                OutlinedButton(onClick = { viewModel.changeMonth(-1) }) { Text("${state.month.minusMonths(1).monthValue}월 근무표 보기") }
            }
            RosterContent.NurseIdentityRequired -> Notice("내 근무를 찾지 못했어요", "계정이 이 병동의 간호사 정보와 연결되지 않았어요. 병동 관리자에게 연결을 요청해 주세요.") {
                if (viewModel.canViewWard) Button(onClick = { viewModel.selectMode(RosterMode.WARD) }) { Text("병동 전체 보기") }
            }
            RosterContent.Forbidden -> Notice("이 병동의 근무표를 볼 수 없어요", "병동 소속이나 권한이 바뀌었을 수 있어요. 내 병동 목록에서 다시 확인해 주세요.") {
                Button(onClick = onBack) { Text("내 병동 목록으로") }
            }
            is RosterContent.Retryable -> Notice("근무표를 불러오지 못했어요", content.message) {
                Button(onClick = viewModel::retry) { Text("다시 불러오기") }
            }
            is RosterContent.Failed -> Notice("근무표를 불러오지 못했어요", content.message) {
                Button(onClick = viewModel::retry) { Text("다시 불러오기") }
            }
            is RosterContent.Mine -> MineContent(content.days, state.month, today, now, viewModel, changedDates)
            is RosterContent.Ward -> WardContent(content.days, today, changedDates)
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
    Card(Modifier.fillMaxWidth().semantics { contentDescription = "내 희망 오프" }) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (off) {
            MyOffState.Loading -> Text("${month.monthValue}월 내 희망 오프 불러오는 중…", style = CaptionStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            MyOffState.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("희망 오프 상태를 불러오지 못했어요.", style = BodyStyle, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                TextButton(onClick = onRetry) { Text("다시 불러오기") }
            }
            is MyOffState.Loaded -> {
                val summary = myOffSummary(off.items)
                if (off.items.isEmpty()) Text("${month.monthValue}월에 낸 희망 오프가 없어요.", style = BodyStyle)
                else {
                    TextButton(onClick = { open = !open }, contentPadding = PaddingValues(0.dp)) {
                        Text("${month.monthValue}월 내 희망 오프 · $summary", style = BodyStyle, modifier = Modifier.weight(1f))
                        Text(if (open) "접기" else "보기", style = CaptionStyle)
                    }
                    if (open) {
                        // A long list scrolls inside the card so the roster below keeps its space.
                        Column(Modifier.fillMaxWidth().heightIn(max = MyOffListMaxHeight).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            off.items.forEach { o -> Row(Modifier.fillMaxWidth()) {
                                Text(dateLabel(o.date), style = BodyStyle, modifier = Modifier.weight(1f))
                                Text(myOffLabels[o.status].orEmpty(), style = BodyStyle, fontWeight = FontWeight.SemiBold,
                                    color = if (o.status == "CONFIRMED") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            } }
                        }
                        if (off.items.any { it.status == "SUBMITTED" }) Text("검토 중인 날은 관리자가 확정해야 근무에서 빠져요.", style = CaptionStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            MyOffState.Hidden -> Unit
        }
    } }
}

@Composable
private fun Notice(title: String, body: String, actions: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = SectionStyle, modifier = Modifier.semantics { heading() })
        Text(body, style = BodyStyle)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
    } }
}

@Composable
private fun MineContent(days: List<MineDay>, month: YearMonth, today: LocalDate, now: Instant, viewModel: PublishedRosterViewModel, changedDates: Set<String>) {
    if (days.isEmpty()) {
        Notice("${month.monthValue}월에 배정된 근무가 없어요", "근무표는 공개됐지만 내 근무가 없어요. 다르다면 병동 관리자에게 확인해 주세요.") {
            if (viewModel.canViewWard) OutlinedButton(onClick = { viewModel.selectMode(RosterMode.WARD) }) { Text("병동 전체 보기") }
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // The next shift is what a nurse opens the app for: the one running now, or the next to start.
        nextShift(days, now)?.let { (next, inProgress) ->
            item(key = "next") {
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (inProgress) "지금 근무 중" else if (next.date == today) "오늘 근무" else "다음 근무", style = CaptionStyle, color = MaterialTheme.colorScheme.primary)
                    Text("${dateLabel(next.date)} · ${next.shiftCode} ${next.timeLabel}", style = SectionStyle)
                } }
            }
        }
        item(key = "counts") {
            Text("${month.monthValue}월 근무 " + shiftCounts(days).joinToString(" · ") { (code, n) -> "$code ${n}번" }, style = BodyStyle)
        }
        items(days, key = { "${it.date}-${it.shiftCode}-${it.timeLabel}" }) { day ->
            val isToday = day.date == today
            Card(Modifier.fillMaxWidth().semantics { contentDescription = "${dateLabel(day.date)}${if (isToday) " 오늘" else ""} ${day.shiftCode} ${day.timeLabel}" }) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(dateLabel(day.date), style = BodyStyle, fontWeight = if (isToday) FontWeight.Bold else null, modifier = Modifier.weight(1f))
                    if (day.date.toString() in changedDates) Text("변경 · 직전 공개본과 달라졌어요", style = CaptionStyle)
                    Text(day.shiftCode, style = SectionStyle)
                    Text(day.timeLabel, style = BodyStyle)
                }
            }
        }
        offNote()
    }
}

@Composable
private fun WardContent(days: List<WardDay>, today: LocalDate, changedDates: Set<String>) {
    if (days.isEmpty()) {
        Notice("이번 달 병동 근무가 없어요", "공개된 근무표에 배치된 근무가 없어요.") {}
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(days, key = { it.date.toString() }) { day ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(dateLabel(day.date) + if (day.date == today) " · 오늘" else "", style = SectionStyle)
                    if (day.date.toString() in changedDates) Text("변경 · 직전 공개본과 달라졌어요", style = CaptionStyle)
                    day.groups.forEach { g ->
                        val names = if (g.names.isEmpty()) "배치 없음" else g.names.joinToString(", ")
                        val gap = if (g.unfilled > 0) " · 빈 칸 ${g.unfilled}" else ""
                        Text("${g.code.ifEmpty { "근무" }} ${g.timeLabel} · $names$gap", style = BodyStyle)
                    }
                }
            }
        }
        offNote()
    }
}

private fun LazyListScope.offNote() = item(key = "note") {
    Text("근무가 없는 날이 꼭 오프나 휴가라는 뜻은 아니에요.", style = CaptionStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
