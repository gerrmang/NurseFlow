package com.nurseflow.app.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.ui.*
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.nurseflow.app.ui.theme.NurseFlowColors as C

private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
private val WEEKDAYS = listOf("월", "화", "수", "목", "금", "토", "일")
private val TIME = DateTimeFormatter.ofPattern("HH:mm")

internal fun koreanDay(date: LocalDate) = "${date.monthValue}월 ${date.dayOfMonth}일(${WEEKDAYS[date.dayOfWeek.value - 1]})"
internal fun koreanMonth(month: YearMonth) = "${month.monthValue}월"

/** Where the ward home sends the person; each target is a tab or page of the ward shell. */
interface WardHomeActions {
    fun openRoster(draft: Boolean)
    fun openRequests(month: YearMonth?)
    fun openMembers()
    fun openInvitations()
}

/**
 * Ward home (Figma J4/J5, web WardHomePage). UseCase: on opening the app a nurse sees their next shift and this
 * week, and can go to their roster or send preferred days off; an admin sees what each month needs next (draft,
 * publish, collect preferred days off) and pending to-dos, and goes straight to that task.
 */
@Composable
fun WardHomeScreen(wardName: String, hospitalName: String?, isAdmin: Boolean, model: WardHomeViewModel, actions: WardHomeActions) {
    val state by model.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(C.canvas).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        when (val s = state) {
            WardHomeState.Loading -> NfLoading()
            is WardHomeState.Ready -> {
                val caption = listOfNotNull(hospitalName?.takeIf { it.isNotBlank() }, wardName).joinToString(" · ")
                if (s.admin != null) AdminHomeContent(caption, s.admin, model.today, actions)
                if (s.nurse != null) NurseHomeContent(caption, s.nurse, model.today, showHero = s.admin == null, actions)
                NfSecondaryButton("새로고침", model::reload, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun AdminHomeContent(caption: String, home: AdminHome, today: LocalDate, actions: WardHomeActions) {
    val next = YearMonth.from(today).plusMonths(1)
    val nextStatus = (home.months.getOrNull(1) as? Part.Ok)?.value
    val title = when (nextStatus?.stage) {
        MonthStage.NOT_STARTED -> "${koreanMonth(next)} 근무표를 만들 차례예요"
        MonthStage.DRAFT -> "${koreanMonth(next)} 근무표를 작성하고 있어요"
        MonthStage.PUBLISHED -> "${koreanMonth(next)} 근무표까지 공개했어요"
        MonthStage.REVISING -> "${koreanMonth(next)} 근무표를 고치고 있어요"
        null -> "병동 근무를 한눈에 살펴보세요"
    }
    NfHero(caption = "$caption · 관리자", title = title) {
        HeroButton("${koreanMonth(next)} 근무표 만들기", { actions.openRoster(draft = true) }, primary = true, modifier = Modifier.weight(1f))
        HeroButton("희망 오프 취합", { actions.openRequests(next) }, primary = false, modifier = Modifier.weight(1f))
    }
    NfSectionTitle("월별 근무표")
    home.months.forEachIndexed { index, part ->
        val month = YearMonth.from(today).plusMonths(index.toLong())
        MonthCard(month, part) { actions.openRoster(draft = (part as? Part.Ok)?.value?.stage != MonthStage.PUBLISHED) }
    }
    NfSectionTitle("할 일")
    NfCard(padding = 8.dp) {
        TodoRow("대기 중인 초대", home.pendingInvitations, actions::openInvitations)
        NfDivider()
        TodoRow("팀이 없는 간호사", home.unassignedTeam, actions::openMembers)
        NfDivider()
        TodoRow("경력 확인이 필요한 간호사", home.careerToConfirm, actions::openMembers)
        home.staffCount?.let {
            NfDivider()
            NfListRow("구성원", actions::openMembers, detail = "간호사 ${it}명", icon = NfIcons.members)
        }
    }
    home.today?.let { part ->
        NfSectionTitle("오늘 근무 · ${koreanDay(today)}")
        NfCard {
            when (part) {
                is Part.Failed -> Text(if (part.code == "PUBLISHED_ROSTER_NOT_FOUND") "이번 달 근무표가 아직 공개되지 않았어요." else part.message, color = C.secondary)
                is Part.Ok -> if (part.value.isEmpty()) Text("오늘 배정된 근무가 없어요.", color = C.secondary) else
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        part.value.forEach { (code, count) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ShiftChip(code)
                                Text("${count}명", style = MaterialTheme.typography.titleSmall, color = C.text)
                            }
                        }
                    }
            }
        }
    }
}

@Composable
private fun MonthCard(month: YearMonth, part: Part<MonthStatus>, onOpen: () -> Unit) {
    NfCard(onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${month.year}년 ${koreanMonth(month)}", style = MaterialTheme.typography.titleMedium, color = C.text, modifier = Modifier.weight(1f))
            when (part) {
                is Part.Failed -> NfBadge("확인 불가", Tone.Muted)
                is Part.Ok -> when (part.value.stage) {
                    MonthStage.NOT_STARTED -> NfBadge("작성 전", Tone.Muted)
                    MonthStage.DRAFT -> NfBadge("초안 작성 중", Tone.Warning)
                    MonthStage.PUBLISHED -> NfBadge("공개됨", Tone.Success)
                    MonthStage.REVISING -> NfBadge("수정 중", Tone.Info)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        val detail = when (part) {
            is Part.Failed -> part.message
            is Part.Ok -> with(part.value) {
                when (stage) {
                    MonthStage.DRAFT, MonthStage.REVISING -> if (unfilled == 0 && violations == 0) "빈 칸과 규칙 위반이 없어요. 공개할 수 있어요."
                        else "빈 칸 ${unfilled}개 · 규칙 위반 ${violations}건"
                    MonthStage.PUBLISHED -> "간호사들이 앱에서 근무를 확인할 수 있어요."
                    MonthStage.NOT_STARTED -> listOfNotNull(
                        offDeadline?.let { "희망 오프 마감 ${koreanDay(it.atZone(SEOUL).toLocalDate())}" },
                        offSubmitters?.let { "신청 ${it}명" },
                    ).ifEmpty { listOf("아직 초안이 없어요.") }.joinToString(" · ")
                }
            }
        }
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = C.secondary)
    }
}

@Composable
private fun TodoRow(label: String, part: Part<Int>, onClick: () -> Unit) = when (part) {
    is Part.Ok -> NfListRow(label, onClick, count = part.value)
    is Part.Failed -> NfListRow(label, onClick, detail = "확인 불가")
}

@Composable
private fun NurseHomeContent(caption: String, part: Part<NurseHome>, today: LocalDate, showHero: Boolean, actions: WardHomeActions) {
    val home = (part as? Part.Ok)?.value
    val next = home?.next
    if (showHero) NfHero(caption = caption, title = when {
        next == null -> "남은 근무가 없어요"
        next.date == today -> "오늘 ${next.code} 근무예요"
        else -> "다음 근무는 ${koreanDay(next.date)} ${next.code}예요"
    }) {
        HeroButton("내 근무표 보기", { actions.openRoster(draft = false) }, primary = true, modifier = Modifier.weight(1f))
        HeroButton("희망 오프 신청", { actions.openRequests(null) }, primary = false, modifier = Modifier.weight(1f))
    }
    if (part is Part.Failed) {
        NfCard { Text(part.message, color = C.secondary) }
        return
    }
    if (!showHero) NfSectionTitle("내 근무")
    NfCard(onClick = { actions.openRoster(draft = false) }) {
        val inProgress = next != null && next.startsAt <= Instant.now()
        Text(if (inProgress) "지금 근무" else "다음 근무", style = MaterialTheme.typography.labelMedium, color = C.muted)
        Spacer(Modifier.height(8.dp))
        if (next == null) Text(if (home?.published == false) "이번 달 근무표가 아직 공개되지 않았어요." else "이번 달 남은 근무가 없어요.",
            style = MaterialTheme.typography.titleMedium, color = C.text)
        else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShiftChip(next.code, size = 40.dp)
            Column {
                Text(koreanDay(next.date), style = MaterialTheme.typography.titleMedium, color = C.text)
                Text("${TIME.format(next.startsAt.atZone(SEOUL))} – ${TIME.format(next.endsAt.atZone(SEOUL))}", style = MaterialTheme.typography.bodyMedium, color = C.secondary)
            }
        }
    }
    home?.let { WeekStrip(it.week, today) }
}

@Composable
private fun WeekStrip(week: List<Pair<LocalDate, String?>>, today: LocalDate) {
    NfSectionTitle("이번 주")
    NfCard(padding = 12.dp) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            week.forEach { (date, code) ->
                val isToday = date == today
                val dayColor = when (date.dayOfWeek.value) { 7 -> C.danger; 6 -> C.info; else -> C.muted }
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .then(if (isToday) Modifier.background(C.brandSoft).border(1.dp, C.brand, RoundedCornerShape(10.dp)) else Modifier)
                        .padding(vertical = 8.dp)
                        .semantics { contentDescription = "${koreanDay(date)} ${code ?: "근무 없음"}${if (isToday) ", 오늘" else ""}" },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(WEEKDAYS[date.dayOfWeek.value - 1], style = MaterialTheme.typography.labelSmall, color = dayColor)
                    Text("${date.dayOfMonth}", style = MaterialTheme.typography.titleSmall, color = C.text, fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium)
                    if (code != null) ShiftChip(code, size = 26.dp) else Text("–", color = C.muted, modifier = Modifier.height(26.dp))
                }
            }
        }
    }
}
