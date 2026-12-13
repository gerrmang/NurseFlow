package com.nurseflow.app.feature.staff

import com.nurseflow.app.core.ui.*
import com.nurseflow.app.ui.theme.NurseFlowColors as NfC
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.network.*
import com.nurseflow.app.feature.invite.formatInstant
import kotlin.math.abs

@Composable
fun StaffAdminScreen(wardName: String, model: StaffAdminViewModel, onBack: () -> Unit, onForbidden: () -> Unit, onScheduleSettings: (() -> Unit)? = null) {
    val state by model.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var editTeamId by rememberSaveable { mutableStateOf<String?>(null) }
    val editTeam = state.data?.teams?.firstOrNull { it.teamId == editTeamId }
    var teamDialog by rememberSaveable { mutableStateOf(false) }
    var staffDialog by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val activity = generateSequence(LocalContext.current) { (it as? android.content.ContextWrapper)?.baseContext }
        .filterIsInstance<android.app.Activity>().firstOrNull()
    DisposableEffect(model) {
        model.activate()
        onDispose { if (activity?.isChangingConfigurations != true) model.deactivate() }
    }
    LaunchedEffect(state.forbidden) { if (state.forbidden) onForbidden() }
    // Snapshot replacement invalidates pending confirmations; never submit an old member/team form.
    var editorVersion by rememberSaveable { mutableStateOf(state.version) }
    LaunchedEffect(state.version) {
        if (state.version != editorVersion) { confirm = null; teamDialog = false; staffDialog = false; editorVersion = state.version }
    }
    val data = state.data
    val selected = data?.staff?.firstOrNull { it.nurseId == selectedId }
    val back = { if (selectedId != null) { selectedId = null; model.history(null) } else onBack() }
    BackHandler { back() }
    NfPage(if (selected != null) selected.displayName else "구성원", onBack = if (selected != null) back else null, caption = wardName, scroll = false, spacing = 12.dp,
        trailing = { TextButton(onClick = model::reload, enabled = !state.busy && !state.loading) { Text("새로고침", color = NfC.brand) } }) {
        if (state.loading || state.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = NfC.brand, trackColor = NfC.brandSoft)
        state.notice?.let { NfNote(it, Modifier.testTag("staff-notice"), Tone.Warning) }
        if (state.uncertain) NfCard(padding = 14.dp) {
            Text("이미 처리됐을 수 있어요. 최신 목록을 확인한 뒤 작업을 재개해 주세요.", style = MaterialTheme.typography.bodyMedium)
            NfSecondaryButton("목록 확인 완료", model::acknowledge, Modifier.fillMaxWidth(), enabled = !state.stale && !state.loading && !state.busy)
        }
        if (data == null) {
            if (!state.forbidden) RosterTargetsNote(state, null)
            if (!state.loading && !state.forbidden) NfNote("관리 목록을 불러오지 못했어요. 새로고침해 주세요.", tone = Tone.Danger)
        } else if (selected != null) {
            key(selected.nurseId, state.version) {
                StaffDetail(selected, data, state, model, onEdit = { staffDialog = true },
                    onConfirm = { text, action -> confirm = text to action })
            }
        } else {
            NfSegmented(listOf("팀·간호사", "계정·권한"), tab, { tab = it })
            if (tab == 0) {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                    // Ward-level actions sit together at the top; team-level actions live on each team card.
                    item(key = "summary") {
                        NfCard(padding = 16.dp) {
                            Column {
                                Text("팀 ${data.teams.size}개 · 간호사 기록 ${data.staff.size}명", style = MaterialTheme.typography.titleMedium, color = NfC.text)
                                Text("팀 안에서 위쪽일수록 선임이에요.", style = MaterialTheme.typography.bodySmall, color = NfC.secondary)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                NfPrimaryButton("간호사 등록", { selectedId = null; staffDialog = true }, Modifier.weight(1f), enabled = state.editable)
                                NfSecondaryButton("팀 추가", { editTeamId = null; teamDialog = true }, Modifier.weight(1f), enabled = state.editable)
                            }
                        }
                    }
                    item(key = "targets") { RosterTargetsNote(state, data) }
                    items(data.teams.sortedBy { it.sortOrder }, key = { it.teamId }) { team ->
                        TeamCard(team, data.staff.filter { it.team?.teamId == team.teamId }, state.editable, state.version,
                            onEdit = { editTeamId = team.teamId; teamDialog = true },
                            onDelete = { confirm = "${team.name} 팀을 삭제할까요? 활성 간호사가 있으면 먼저 팀을 옮겨야 해요." to { model.deleteTeam(team) } },
                            onOpen = { selectedId = it; model.history(it) }, onSave = { model.saveOrder(team.teamId, it) })
                    }
                    val unassigned = data.staff.filter { it.team == null }
                    if (unassigned.isNotEmpty()) item(key = "unassigned") {
                        NfCard(padding = 16.dp) {
                            NfSectionTitle("팀 미지정", trailing = { NfBadge("${unassigned.size}명", Tone.Warning) })
                            Text("간호사를 눌러 팀을 배치해 주세요.", style = MaterialTheme.typography.bodySmall, color = NfC.secondary)
                            unassigned.forEach { nurse -> NurseRow(nurse) { selectedId = nurse.nurseId; model.history(nurse.nurseId) } }
                        }
                    }
                    if (data.staff.isEmpty()) item(key = "empty") { NfNote("등록된 간호사 기록이 없어요. ‘간호사 등록’으로 추가해 주세요.", tone = Tone.Muted) }
                    if (onScheduleSettings != null) item(key = "schedule") {
                        NfCard(padding = 8.dp) {
                            NfListRow("근무 설정 열기", { if (!state.busy) onScheduleSettings() }, detail = "팀별 필요 인원·근무 규칙", icon = NfIcons.settings)
                        }
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                    item(key = "members-note") {
                        NfNote("앱 접근과 관리자 역할을 관리해요. 접근을 다시 켜도 간호사 기록은 자동으로 활성화되지 않아요.", tone = Tone.Muted)
                    }
                    items(data.members, key = { it.userId }) { member ->
                        val admin = "WARD_ADMIN" in member.roles
                        NfCard(padding = 16.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                NfAvatar(member.displayName, 40.dp)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(member.displayName, style = MaterialTheme.typography.titleSmall, color = NfC.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        NfBadge(if (admin) "관리자" else "간호사", if (admin) Tone.Brand else Tone.Muted)
                                        NfBadge(if (member.active) "접근 활성" else "접근 비활성", if (member.active) Tone.Success else Tone.Muted)
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                NfSmallButton(if (admin) "관리자 해제" else "관리자 지정", Modifier.weight(1f), enabled = state.editable) {
                                    confirm = "${member.displayName}님의 관리자 역할을 ${if (admin) "해제" else "지정"}할까요? 본인 권한이 사라지면 관리 화면이 닫혀요." to { model.membership(member.userId, AdminMembershipInput(admin = !admin)) }
                                }
                                NfSmallButton(if (member.active) "접근 비활성화" else "접근 재활성화", Modifier.weight(1f), enabled = state.editable, danger = member.active) {
                                    confirm = (if (member.active) "접근을 비활성화할까요? 연결된 간호사 기록도 비활성화되고 팀 순서에서 빠져요." else "접근을 재활성화할까요? 간호사 기록은 별도로 활성화해야 해요.") to { model.membership(member.userId, AdminMembershipInput(active = !member.active)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (teamDialog) TeamEditor(editTeam, state.editable, onDismiss = { teamDialog = false }) { name, order ->
        model.saveTeam(editTeam?.teamId, name, order); teamDialog = false
    }
    if (staffDialog) StaffEditor(selected, state.editable, onDismiss = { staffDialog = false }) { name, qualifications, active ->
        if (selected != null && selected.active && !active) {
            confirm = "간호사 기록을 비활성화할까요? 편성 대상과 팀 순서에서 빠져요. 구성원 접근은 유지돼요." to { model.saveStaff(selected, name, qualifications, active) }
        } else model.saveStaff(selected, name, qualifications, active)
        staffDialog = false
    }
    confirm?.let { pending ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("변경 확인") }, text = { Text(pending.first) },
            confirmButton = { TextButton(enabled = state.editable, onClick = { confirm = null; pending.second() }) { Text("변경") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("취소") } })
    }
}

/** Who the auto-assignment places; kept as one short note above the teams (test tag kept for checks). */
@Composable private fun RosterTargetsNote(state: StaffAdminState, data: StaffAdminData?) {
    val text = when {
        state.stale || data == null -> "자동배치 대상을 확인하고 있어요. 최신 목록을 불러와 주세요."
        data.eligibility == null -> "자동배치 대상 확인 불가 · 새로고침해 다시 확인해 주세요."
        // The server no longer has a demo mode: every active registered record is placed, account or not.
        else -> "직접 등록한 활성 간호사는 초대 수락 여부와 관계없이 자동배치돼요. 배치에서 빼려면 간호사 기록을 비활성화해 주세요."
    }
    NfNote(text, Modifier.testTag("staff-roster-targets"), if (data?.eligibility == null || state.stale) Tone.Warning else Tone.Info)
}

/** Compact outlined action inside a card row; [danger] tints the label for removing access. */
@Composable private fun NfSmallButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    OutlinedButton(onClick, modifier.heightIn(min = 40.dp), enabled = enabled, shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, NfC.borderStrong), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = NfC.surface, contentColor = if (danger) NfC.danger else NfC.text)) {
        Text(text, style = MaterialTheme.typography.titleSmall, maxLines = 1)
    }
}

private fun careerLabel(nurse: AdminStaff): String? = nurse.profile.confirmedRank ?: nurse.profile.rank

/** Badges after a nurse's name: career rank, then the record/account state. */
@Composable private fun NurseBadges(nurse: AdminStaff) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        NfBadge(careerLabel(nurse) ?: "경력 미입력", if (careerLabel(nurse) != null) Tone.Brand else Tone.Muted)
        when {
            !nurse.active -> NfBadge("비활성", Tone.Muted)
            nurse.linkedAccount -> NfBadge("계정 연결", Tone.Success)
            else -> NfBadge("계정 미연결", Tone.Muted)
        }
    }
}

/** Tappable nurse row: avatar, name and badges, chevron to the detail. */
@Composable private fun NurseRow(nurse: AdminStaff, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NfAvatar(nurse.displayName, 36.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(nurse.displayName, style = MaterialTheme.typography.bodyLarge, color = if (nurse.active) NfC.text else NfC.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            NurseBadges(nurse)
        }
        NfIcon(NfIcons.chevron, NfC.muted, 18.dp)
    }
}

@Composable
private fun TeamCard(team: AdminTeam, staff: List<AdminStaff>, enabled: Boolean, version: Int, onEdit: () -> Unit,
                     onDelete: () -> Unit, onOpen: (String) -> Unit, onSave: (List<String>) -> Unit) {
    // Preserve the server's fallback career order until an administrator saves a manual order.
    val original = staff.filter { it.active }.map { it.nurseId }
    var order by rememberSaveable(team.teamId, version) { mutableStateOf(original) }
    val latestOrder by rememberUpdatedState(order)
    val latestEnabled by rememberUpdatedState(enabled)
    var menu by remember { mutableStateOf(false) }
    fun move(id: String, delta: Int) {
        if (!latestEnabled) return
        val from = latestOrder.indexOf(id); val to = from + delta
        if (from < 0 || to !in latestOrder.indices) return
        order = latestOrder.toMutableList().apply { add(to, removeAt(from)) }
    }
    NfCard(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(team.name, style = MaterialTheme.typography.titleMedium, color = NfC.text, modifier = Modifier.semantics { heading() })
                    NfBadge("${original.size}명", Tone.Muted)
                }
                Text("표시 순서 ${team.sortOrder}", style = MaterialTheme.typography.bodySmall, color = NfC.secondary)
            }
            // Team edits are rare and destructive, so they live in the card's menu, not beside the list.
            Box {
                NfIconButton(NfIcons.moreVert, "${team.name} 팀 메뉴", { menu = true }, enabled = enabled)
                DropdownMenu(menu, { menu = false }, containerColor = NfC.surface) {
                    DropdownMenuItem(text = { Text("팀 수정") }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("팀 삭제", color = NfC.danger) }, onClick = { menu = false; onDelete() })
                }
            }
        }
        NfDivider()
        if (order.isEmpty()) Text("배치된 활성 간호사가 없어요.", style = MaterialTheme.typography.bodySmall, color = NfC.muted)
        else Text("길게 눌러 끌거나 화살표로 경력순을 바꿔요.", style = MaterialTheme.typography.bodySmall, color = NfC.muted)
        Column {
            order.forEachIndexed { index, id ->
                val nurse = staff.firstOrNull { it.nurseId == id } ?: return@forEachIndexed
                key(id) {
                    var height by remember { mutableStateOf(1) }
                    Row(Modifier.fillMaxWidth().testTag("order-$id").onSizeChanged { height = it.height.coerceAtLeast(1) }
                        .pointerInput(id) {
                            var distance = 0f
                            detectDragGesturesAfterLongPress(onDragStart = { distance = 0f }, onDragEnd = { distance = 0f }, onDragCancel = { distance = 0f }) { change, amount ->
                                if (latestEnabled) {
                                    change.consume(); distance += amount.y
                                    if (abs(distance) >= height) { move(id, if (distance > 0) 1 else -1); distance = 0f }
                                }
                            }
                        }, verticalAlignment = Alignment.CenterVertically) {
                        Text("${index + 1}", Modifier.width(22.dp).testTag("rank-$id"), style = MaterialTheme.typography.titleSmall, color = NfC.brand)
                        Row(Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { onOpen(id) }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            NfAvatar(nurse.displayName, 34.dp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(nurse.displayName, style = MaterialTheme.typography.bodyLarge, color = NfC.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                NurseBadges(nurse)
                            }
                        }
                        NfIconButton(NfIcons.up, "${nurse.displayName} 위로", { move(id, -1) }, enabled = enabled && index > 0)
                        NfIconButton(NfIcons.down, "${nurse.displayName} 아래로", { move(id, 1) }, enabled = enabled && index < order.lastIndex)
                    }
                }
            }
        }
        if (order != original) {
            NfNote("미저장 순서예요. 새로고침하거나 화면을 나가면 초기화될 수 있어요.", tone = Tone.Warning)
            NfPrimaryButton("${team.name} 경력순 저장", { onSave(order) }, Modifier.fillMaxWidth(), enabled = enabled)
        }
        val inactive = staff.filter { !it.active }
        if (inactive.isNotEmpty()) {
            NfDivider()
            Text("비활성 ${inactive.size}명 · 순서에서 제외", style = MaterialTheme.typography.labelMedium, color = NfC.secondary)
            inactive.forEach { nurse -> NurseRow(nurse) { onOpen(nurse.nurseId) } }
        }
    }
}

@Composable
private fun DetailSection(title: String, trailing: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    NfCard(padding = 16.dp) {
        NfSectionTitle(title, trailing = trailing)
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.StaffDetail(nurse: AdminStaff, data: StaffAdminData, state: StaffAdminState, model: StaffAdminViewModel,
                                   onEdit: () -> Unit, onConfirm: (String, () -> Unit) -> Unit) {
    var month by rememberSaveable { mutableStateOf(nurse.profile.careerStartedOn ?: "") }
    var rank by rememberSaveable { mutableStateOf(nurse.profile.rank ?: "") }
    var senior by rememberSaveable { mutableStateOf(nurse.seniorEligible) }
    var stage by rememberSaveable { mutableStateOf(nurse.stageOverride) }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
        item(key = "header") {
            NfCard(padding = 18.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    NfAvatar(nurse.displayName, 52.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(nurse.displayName, style = MaterialTheme.typography.headlineMedium, color = NfC.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            NfBadge(if (nurse.active) "활성" else "비활성", if (nurse.active) Tone.Success else Tone.Muted)
                            NfBadge(if (nurse.linkedAccount) "계정 연결" else "계정 미연결", if (nurse.linkedAccount) Tone.Info else Tone.Warning)
                            NfBadge(nurse.team?.name ?: "팀 미지정", if (nurse.team != null) Tone.Brand else Tone.Warning)
                        }
                    }
                }
            }
        }
        item(key = "basic") {
            DetailSection("기본 정보", trailing = { TextButton(onClick = onEdit, enabled = state.editable) { Text("기록 수정", color = NfC.brand) } }) {
                NfLabelValue("자격", nurse.qualifications.joinToString().ifEmpty { "없음" })
                NfLabelValue("병원 입사 연월", nurse.profile.hospitalJoinedOn ?: "미입력")
                NfLabelValue("기록 상태", if (nurse.active) "활성 · 편성 대상" else "비활성 · 편성 제외")
            }
        }
        item(key = "team") {
            DetailSection("팀 배치") {
                Text("선택하면 바로 반영돼요.", style = MaterialTheme.typography.bodySmall, color = NfC.secondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NfChoiceChip("미지정", nurse.team == null, { if (nurse.team != null) model.assignTeam(nurse.nurseId, null) }, enabled = state.editable)
                    data.teams.forEach { team ->
                        NfChoiceChip(team.name, nurse.team?.teamId == team.teamId,
                            { if (nurse.team?.teamId != team.teamId) model.assignTeam(nurse.nurseId, team.teamId) }, enabled = state.editable)
                    }
                }
            }
        }
        item(key = "career") {
            DetailSection("실제 경력 정보", trailing = {
                val (label, tone) = when (nurse.profile.status) { "CONFIRMED" -> "확인됨" to Tone.Success; "PENDING" -> "확인 대기" to Tone.Warning; else -> "미입력" to Tone.Muted }
                NfBadge(label, tone)
            }) {
                NfLabelValue("확인 경력", listOfNotNull(nurse.profile.confirmedCareerStartedOn, nurse.profile.confirmedRank).joinToString(" · ").ifEmpty { "없음" })
                NfLabelValue("계산 단계", nurse.profile.scoringStage?.toString() ?: "없음")
                NfDivider()
                OutlinedTextField(month, { month = it }, Modifier.fillMaxWidth(), label = { Text("실제 경력 시작 연월 YYYY-MM") }, enabled = state.editable, singleLine = true)
                Text("직급", style = MaterialTheme.typography.labelMedium, color = NfC.secondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    data.policy.ranks.forEach { value -> NfChoiceChip(value, rank == value, { rank = value }, enabled = state.editable) }
                }
                Text("입사 연월·팀 경력순과 별도로 저장돼요. 저장하지 않은 입력은 화면을 나가면 사라질 수 있어요.", style = MaterialTheme.typography.bodySmall, color = NfC.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NfPrimaryButton("실제 경력 저장", { model.saveProfile(nurse.nurseId, month, rank) }, Modifier.weight(1f),
                        enabled = state.editable && Regex("^(?!0000)\\d{4}-(0[1-9]|1[0-2])$").matches(month) && rank in data.policy.ranks)
                    NfSecondaryButton("저장된 경력 확인", { onConfirm("현재 저장된 실제 경력 정보를 확인할까요? 입력 중인 미저장 값은 반영되지 않아요.") { model.confirmProfile(nurse.nurseId) } },
                        Modifier.weight(1f), enabled = state.editable && nurse.profile.careerStartedOn != null && nurse.profile.rank != null)
                }
            }
        }
        item(key = "stage") {
            DetailSection("선임 자격·편성 단계") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("선임 자격", style = MaterialTheme.typography.bodyLarge, color = NfC.text)
                        Text("근무마다 선임 충원에 포함돼요.", style = MaterialTheme.typography.bodySmall, color = NfC.secondary)
                    }
                    Switch(senior, { senior = it }, enabled = state.editable,
                        colors = SwitchDefaults.colors(checkedTrackColor = NfC.brand, checkedThumbColor = androidx.compose.ui.graphics.Color.White))
                }
                NfLabelValue("현재 편성 단계", nurse.rosterStage?.toString() ?: "없음")
                Text("단계 조정", style = MaterialTheme.typography.labelMedium, color = NfC.secondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NfChoiceChip("자동", stage == null, { stage = null }, enabled = state.editable)
                    (1..3).forEach { n -> NfChoiceChip("$n", stage == n, { stage = n }, enabled = state.editable) }
                }
                NfPrimaryButton("선임·단계 저장", { model.saveSettings(nurse.nurseId, senior, stage) }, Modifier.fillMaxWidth(), enabled = state.editable)
            }
        }
        item(key = "history") {
            DetailSection("조정 이력", trailing = {
                TextButton(onClick = { model.history(nurse.nurseId) }, enabled = !state.busy && !state.stale && !state.loading) { Text("이력 새로고침", color = NfC.brand) }
            }) {
                if (state.historyLoading) NfLoading()
                state.historyError?.let { NfNote(it, tone = Tone.Danger) }
                if (state.historyNurseId == nurse.nurseId && !state.historyLoading && state.history.isEmpty() && state.historyError == null)
                    Text("조정 이력이 없어요.", style = MaterialTheme.typography.bodyMedium, color = NfC.muted)
                if (state.historyNurseId == nurse.nurseId) state.history.forEachIndexed { index, change ->
                    if (index > 0) NfDivider()
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(adjustmentName(change.kind), style = MaterialTheme.typography.titleSmall, color = NfC.text)
                        Text("${adjustmentValue(change.before)} → ${adjustmentValue(change.after)}", style = MaterialTheme.typography.bodyMedium, color = NfC.text)
                        Text("${change.actorName ?: "관리자"} · ${formatInstant(change.at).takeIf { it != "-" } ?: change.at}", style = MaterialTheme.typography.bodySmall, color = NfC.muted)
                    }
                }
            }
        }
    }
}

private fun adjustmentValue(raw: String?) = when (raw) { null -> "없음"; "true" -> "예"; "false" -> "아니오"; else -> raw }

private fun adjustmentName(kind: String) = when (kind) {
    "TEAM_ORDER" -> "팀 내 경력순"; "SENIOR_ELIGIBLE" -> "선임 자격"; "STAGE_OVERRIDE" -> "편성 단계"
    "TEAM_ASSIGNED" -> "팀 배치"; "PROFILE_SET_BY_ADMIN" -> "실제 경력 입력"; "PROFILE_CONFIRMED" -> "경력 확인"; else -> "정보 변경"
}

@Composable private fun TeamEditor(team: AdminTeam?, enabled: Boolean, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var name by rememberSaveable(team?.teamId) { mutableStateOf(team?.name ?: "") }
    var order by rememberSaveable(team?.teamId) { mutableStateOf(team?.sortOrder?.toString() ?: "1") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (team == null) "팀 추가" else "팀 수정") }, text = {
        Column { OutlinedTextField(name, { name = it }, label = { Text("팀 이름 (1~50자)") }); OutlinedTextField(order, { order = it }, label = { Text("표시 순서 (1~1000)") }) }
    }, confirmButton = { TextButton(onClick = { onSave(name, order) }, enabled = enabled && name.trim().length in 1..50 && (order.toIntOrNull() ?: 0) in 1..1000) { Text("저장") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } })
}

@Composable private fun StaffEditor(nurse: AdminStaff?, enabled: Boolean, onDismiss: () -> Unit, onSave: (String, String, Boolean) -> Unit) {
    var name by rememberSaveable(nurse?.nurseId) { mutableStateOf(nurse?.displayName ?: "") }
    var qualifications by rememberSaveable(nurse?.nurseId) { mutableStateOf(nurse?.qualifications?.joinToString(", ") ?: "") }
    var active by rememberSaveable(nurse?.nurseId) { mutableStateOf(nurse?.active ?: true) }
    val qs = staffQualifications(nurse, qualifications)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (nurse == null) "간호사 기록 등록" else "간호사 기록 수정") }, text = {
        Column {
            OutlinedTextField(name, { name = it }, label = { Text("이름 (1~100자)") })
            OutlinedTextField(qualifications, { qualifications = it }, label = { Text("자격 (쉼표로 구분)") })
            Row { Checkbox(active, { active = it }); Text("간호사 기록 활성") }
            Text("계정 연결은 초대 수락으로 진행해요. 기록 활성과 구성원 접근은 별도예요.")
        }
    }, confirmButton = { TextButton(onClick = { onSave(name, qualifications, active) }, enabled = enabled && name.trim().length in 1..100 && qs.size <= 50 && qs.all { it.length <= 64 }) { Text("저장") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } })
}
