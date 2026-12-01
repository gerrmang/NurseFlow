package com.nurseflow.app.feature.ward

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.network.*
import com.nurseflow.app.core.ui.*
import com.nurseflow.app.ui.theme.NurseFlowColors as C
import java.time.*
import java.time.format.DateTimeFormatter

@Composable
fun WardOverviewScreen(
    ward: MembershipDto, displayName: String, page: String, model: WardOverviewViewModel,
    navigate: (String) -> Unit, switchWard: () -> Unit, logout: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(page) { model.reload() }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(ward.hospitalName.orEmpty(), style = MaterialTheme.typography.bodySmall, color = C.secondary)
                    TextButton(onClick = switchWard, contentPadding = PaddingValues(0.dp)) {
                        Text("${ward.wardName} ▾", style = MaterialTheme.typography.titleLarge, color = C.text)
                    }
                }
                Text(if (ward.isAdmin) "관리자" else "간호사", style = MaterialTheme.typography.labelMedium, color = C.brandDeep)
            }
        }
        if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        state.error?.let { item { NfError(it) } }
        state.notice?.let { item { Text(it, color = C.secondary) } }
        when (page) {
            "home" -> {
                if (ward.isAdmin) {
                    for (month in listOf(model.month, model.month.plusMonths(1))) {
                        item {
                            val draft = state.rosters.firstOrNull { it.month == month.toString() && it.status == "DRAFT" }
                            val published = state.rosters.firstOrNull { it.month == month.toString() && it.status == "PUBLISHED" }
                            OverviewCard("${month.monthValue}월 근무표") {
                                if (!state.loading && state.error == null) {
                                    Text(when {
                                        draft != null -> "초안 · 미충원 ${draft.staffing.unfilled}칸 · 필수 위반 ${draft.staffing.hardRuleViolations}건"
                                        published != null -> "공개됨 · v${published.revision}"
                                        else -> "시작 전"
                                    })
                                }
                                MenuRow(if (draft != null) "초안 이어서 검토" else "이 달 근무표 편성", onClick = { navigate("draft/$month") })
                                if (published != null) MenuRow("공개 근무표 보기", onClick = { navigate("published") })
                            }
                        }
                    }
                    item {
                        OverviewCard("근무표 만들 준비") {
                            state.readiness?.let { ReadinessSummary(it) }
                            MenuRow("병동 설정", onClick = { navigate("setup") })
                            MenuRow("구성원 · 초대", onClick = { navigate("staff") })
                        }
                    }
                } else {
                    state.personal?.let { personal ->
                        item { NextShiftCard(personal) }
                        item { WeekCard(personal) }
                        item {
                            OverviewCard("${model.month.monthValue}월 합계") {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    personal.assignments.groupBy { it.shiftType }.forEach { (code, shifts) ->
                                        Column { ShiftChip(code); Text("${shifts.size}") }
                                    }
                                }
                                MenuRow("월간 근무표", onClick = { navigate("roster") })
                            }
                        }
                    }
                    if (!state.loading && state.error == null && state.personal == null) {
                        item { OverviewCard("아직 공개된 근무표가 없어요") { MenuRow("월간 근무표 보기", onClick = { navigate("roster") }) } }
                    }
                }
            }
            "setup" -> {
                state.readiness?.let { readiness ->
                    item { OverviewCard("근무표 만들 준비") { ReadinessSummary(readiness) } }
                    readiness.items.forEach { setting ->
                        item {
                            OverviewCard(when (setting.status) {
                                "COMPLETE" -> "완료"; "DEFAULT" -> "기본값 사용"; "WARNING" -> "확인 필요"; else -> "미설정"
                            }) {
                                val route = when (setting.key) {
                                    "STAFF", "TEAM_SENIORS" -> "staff"
                                    "HOLIDAY_CALENDAR", "TARGET_HOURS" -> "holiday"
                                    "OFF_REQUEST_POLICY", "PENDING_OFF_REQUESTS" -> "requests"
                                    "SHIFT_TYPES", "REQUIREMENTS" -> "settings"
                                    "WORK_RULES" -> "policy/rules"
                                    "NIGHT_POLICY", "NIGHT_DEDICATED" -> "policy/night"
                                    else -> null
                                }
                                if (route != null) MenuRow(setting.message, onClick = { navigate(route) })
                                else Text(setting.message)
                            }
                        }
                    }
                }
                item {
                    OverviewCard("인력 기준") {
                        MenuRow("경력 기준 · 직급", onClick = { navigate("policy/career") })
                        MenuRow("팀 간 지원 허용", onClick = { navigate("policy/support") })
                        MenuRow("편성 대상 · 시연 모드", onClick = { navigate("policy/eligibility") })
                    }
                }
            }
            "profile" -> {
                state.profile?.let { profile ->
                    item { OverviewCard("내 정보") { Text(profile.displayName); Text("카카오 계정 · 연결됨"); Text("팀 · ${profile.team?.name ?: "미지정"}") } }
                    item { ProfileEditor(profile, state, model::saveProfile) }
                }
            }
            else -> {
                item { OverviewCard(displayName) { Text("${ward.hospitalName.orEmpty()} · ${ward.wardName} · ${if (ward.isAdmin) "관리자" else "간호사"}", color = C.secondary) } }
                item {
                    OverviewCard(if (ward.isAdmin) "병동 관리" else "내 정보") {
                        if (ward.isAdmin) {
                            MenuRow("병동 설정", onClick = { navigate("setup") })
                            MenuRow("승인 부재 (연차 · 반차)", onClick = { navigate("settings") })
                            MenuRow("초대 관리", onClick = { navigate("invites") })
                        } else MenuRow("내 정보", onClick = { navigate("profile") })
                        MenuRow("병동 전환", ward.wardName, switchWard)
                    }
                }
                item { OverviewCard("") { TextButton(onClick = logout) { Text("로그아웃") } } }
            }
        }
        item { OutlinedButton(onClick = model::reload, enabled = !state.loading && !state.saving) { Text("최신 정보 조회") } }
    }
}

@Composable
private fun ReadinessSummary(readiness: SetupReadinessDto) {
    Text("${readiness.totalCount}개 중 ${readiness.completedCount}개 완료")
    LinearProgressIndicator(progress = { if (readiness.totalCount > 0) readiness.completedCount.toFloat() / readiness.totalCount else 0f }, modifier = Modifier.fillMaxWidth())
    Text(if (readiness.ready) "필수 설정이 준비됐어요." else "빠진 필수 설정을 확인해 주세요.")
}

@Composable
private fun NextShiftCard(personal: PublishedPersonalCalendarDto) {
    val next = personal.assignments.filter { Instant.parse(it.endsAt).isAfter(Instant.now()) }.minByOrNull { it.startsAt }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = C.brandStrong, contentColor = androidx.compose.ui.graphics.Color.White)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("다음 근무")
            if (next == null) Text("이번 달에 남은 배정이 없어요.")
            else {
                val day = LocalDate.parse(next.date)
                Text("${day.monthValue}월 ${day.dayOfMonth}일 · ${next.shiftType}", style = MaterialTheme.typography.headlineSmall)
                val fmt = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of(personal.timeZone))
                Text("${fmt.format(Instant.parse(next.startsAt))}–${fmt.format(Instant.parse(next.endsAt))}")
            }
        }
    }
}

@Composable
private fun WeekCard(personal: PublishedPersonalCalendarDto) {
    val today = LocalDate.now(ZoneId.of("Asia/Seoul"))
    val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
    OverviewCard("이번 주") {
        Row(Modifier.fillMaxWidth()) {
            for (i in 0..6) {
                val day = monday.plusDays(i.toLong())
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(listOf("월", "화", "수", "목", "금", "토", "일")[i], style = MaterialTheme.typography.bodySmall)
                    Text("${day.dayOfMonth}")
                    personal.assignments.filter { it.date == day.toString() }.forEach { ShiftChip(it.shiftType) }
                }
            }
        }
    }
}

@Composable
private fun ProfileEditor(profile: MyProfileDto, state: WardOverviewState, save: (String) -> Unit) {
    var month by rememberSaveable(profile.profile.hospitalJoinedOn) { mutableStateOf(profile.profile.hospitalJoinedOn.orEmpty()) }
    OverviewCard("경력 정보") {
        Text("병원 입사 연월을 입력해 주세요. 실제 경력은 관리자가 확인해요.")
        OutlinedTextField(month, { month = it }, label = { Text("병원 입사 연월 (YYYY-MM)") }, enabled = !state.saving && !state.uncertain, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = { save(month) }, enabled = !state.saving && !state.uncertain && month != profile.profile.hospitalJoinedOn && Regex("\\d{4}-(0[1-9]|1[0-2])").matches(month)) {
            Text(if (state.saving) "저장 중…" else "저장")
        }
    }
}

@Composable
private fun OverviewCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = C.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
