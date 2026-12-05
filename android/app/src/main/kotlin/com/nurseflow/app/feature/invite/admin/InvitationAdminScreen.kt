package com.nurseflow.app.feature.invite.admin

import com.nurseflow.app.core.ui.*
import com.nurseflow.app.ui.theme.NurseFlowColors as NfC
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.network.InvitationRoles
import com.nurseflow.app.core.ui.NfError
import com.nurseflow.app.feature.invite.InvitationStatus
import com.nurseflow.app.feature.invite.formatInstant
import com.nurseflow.app.feature.invite.roleLabel

private sealed interface Confirm {
    data class Reissue(val row: InvitationRow) : Confirm
    data class Revoke(val row: InvitationRow) : Confirm
}

@Composable
fun InvitationAdminScreen(
    wardName: String,
    viewModel: InvitationAdminViewModel,
    onBack: () -> Unit,
    onForbidden: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var issuing by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    LaunchedEffect(state.forbidden) {
        if (state.forbidden) { viewModel.acknowledgeForbidden(); onForbidden() }
    }

    NfPage("초대 관리", onBack, caption = wardName, scroll = false,
        trailing = { TextButton(onClick = viewModel::reload, enabled = !state.loading) { Text("새로고침", color = NfC.brand) } }) {
        NfCard(padding = 16.dp) {
            NfPrimaryButton("새 초대 발급", { issuing = true }, Modifier.fillMaxWidth(), enabled = state.canIssue && !state.busy && !state.loading)
            Text("1회용 링크 · 발급 후 24시간 유효 · 링크는 발급 직후에만 볼 수 있어요.", style = MaterialTheme.typography.bodySmall, color = NfC.secondary)
            if (!state.canIssue) NfNote("이 빌드는 초대 링크 주소가 설정되지 않아 발급·재발급할 수 없어요. 기존 초대 조회·철회는 가능해요.", tone = Tone.Warning)
        }
        state.notice?.let { notice ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(NfC.infoSoft).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(notice, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = NfC.info)
                TextButton(onClick = viewModel::dismissNotice) { Text("확인", color = NfC.info) }
            }
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = NfC.brand, trackColor = NfC.brandSoft)
        when {
            state.loading && state.rows.isEmpty() -> NfLoading()
            state.loadError != null -> {
                NfError(state.loadError?.message)
                NfSecondaryButton("다시 시도", viewModel::reload, Modifier.fillMaxWidth())
            }
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                if (state.unlinked.isNotEmpty()) item(key = "unlinked") { UnlinkedSection(state.unlinked) }
                item(key = "rows-title") {
                    NfSectionTitle("초대 목록", Modifier.padding(top = 6.dp), trailing = { NfBadge("${state.rows.size}건", Tone.Muted) })
                }
                if (state.rows.isEmpty()) item(key = "rows-empty") { NfNote("발급한 초대가 없어요.", tone = Tone.Muted) }
                items(state.rows, key = { it.invitation.invitationId }) { row ->
                    InvitationCard(row, canIssue = state.canIssue, busy = state.busy,
                        onReissue = { confirm = Confirm.Reissue(row) }, onRevoke = { confirm = Confirm.Revoke(row) })
                }
            }
        }
    }

    if (issuing) IssueDialog(state, onDismiss = { issuing = false }) { role, nurseId ->
        issuing = false
        viewModel.create(role, nurseId)
    }
    confirm?.let { action ->
        val (title, body) = when (action) {
            is Confirm.Reissue -> "초대를 재발급할까요?" to "기존 링크는 철회되고 같은 역할·대상으로 새 24시간 링크가 발급돼요."
            is Confirm.Revoke -> "초대를 철회할까요?" to "철회한 링크로는 가입할 수 없어요."
        }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    when (action) {
                        is Confirm.Reissue -> viewModel.reissue(action.row.invitation.invitationId)
                        is Confirm.Revoke -> viewModel.revoke(action.row.invitation.invitationId)
                    }
                }) { Text(if (action is Confirm.Reissue) "재발급" else "철회") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("취소") } },
        )
    }
    state.link?.let { link ->
        val context = LocalContext.current
        AlertDialog(
            onDismissRequest = {}, // closed only by the explicit button so the one-time link is not lost by accident
            title = { Text("초대 링크") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("이 링크는 지금만 표시돼요. 1회용이며 ${formatInstant(link.expiresAt)}까지 유효해요.")
                    Text("한 사람에게만 보내 주세요. 여러 명이 같은 링크로 가입할 수 없어요.")
                    Text(link.url, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { copyLink(context, link.url) }) { Text("복사") }
                        OutlinedButton(onClick = { shareLink(context, link.url) }) { Text("공유") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::dismissLink) { Text("닫기") } },
        )
    }
}

private fun statusTone(status: InvitationStatus) = when (status) {
    InvitationStatus.PENDING -> Tone.Info
    InvitationStatus.REDEEMED -> Tone.Success
    InvitationStatus.EXPIRED -> Tone.Warning
    InvitationStatus.REVOKED, InvitationStatus.UNKNOWN -> Tone.Muted
}

/** Active nurse records with no account yet; folded after a few rows so the invitation list stays in view. */
@Composable
private fun UnlinkedSection(unlinked: List<UnlinkedNurse>) {
    val fold = 3
    var expanded by rememberSaveable { mutableStateOf(false) }
    val shown = if (expanded) unlinked else unlinked.take(fold)
    NfCard(padding = 16.dp) {
        NfSectionTitle("아직 가입하지 않은 간호사", trailing = { NfBadge("${unlinked.size}명", Tone.Warning) })
        Text("등록됐지만 계정이 연결되지 않은 간호사예요. 새 초대를 발급할 때 연결할 수 있어요.", style = MaterialTheme.typography.bodySmall, color = NfC.secondary)
        Column {
            shown.forEachIndexed { index, nurse ->
                if (index > 0) NfDivider()
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    NfAvatar(nurse.displayName, 32.dp)
                    Text(nurse.displayName, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = NfC.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val latest = nurse.latest
                    NfBadge(latest?.label ?: "초대 없음", if (latest == null) Tone.Muted else statusTone(latest))
                }
            }
        }
        if (unlinked.size > fold) {
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
                Text(if (expanded) "접기" else "${unlinked.size - fold}명 더 보기", color = NfC.brand, style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

/** One invitation: who it is for and its state on top, issue/expiry as secondary text, actions only when allowed. */
@Composable
private fun InvitationCard(row: InvitationRow, canIssue: Boolean, busy: Boolean, onReissue: () -> Unit, onRevoke: () -> Unit) {
    val role = roleLabel(row.invitation.role)
    NfCard(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(NfC.brandSoft), contentAlignment = Alignment.Center) {
                NfIcon(NfIcons.invite, NfC.brand, 20.dp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.target, style = MaterialTheme.typography.titleSmall, color = NfC.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("$role 초대 ${row.shortId}", style = MaterialTheme.typography.bodySmall, color = NfC.secondary)
            }
            NfBadge(row.status.label, statusTone(row.status))
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(NfC.subtle).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("발급", style = MaterialTheme.typography.labelSmall, color = NfC.muted)
                Text(formatInstant(row.invitation.createdAt), style = MaterialTheme.typography.bodyMedium, color = NfC.text)
            }
            Column(Modifier.weight(1f)) {
                Text("만료", style = MaterialTheme.typography.labelSmall, color = NfC.muted)
                Text(formatInstant(row.invitation.expiresAt), style = MaterialTheme.typography.bodyMedium, color = NfC.text)
            }
        }
        if (row.status.manageable) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onReissue, Modifier.weight(1f).heightIn(min = 40.dp), enabled = canIssue && !busy, shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, NfC.borderStrong), colors = ButtonDefaults.outlinedButtonColors(contentColor = NfC.text)) { Text("재발급", style = MaterialTheme.typography.titleSmall) }
            OutlinedButton(onRevoke, Modifier.weight(1f).heightIn(min = 40.dp), enabled = !busy, shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, NfC.borderStrong), colors = ButtonDefaults.outlinedButtonColors(contentColor = NfC.danger)) { Text("철회", style = MaterialTheme.typography.titleSmall) }
        }
    }
}

@Composable
private fun IssueDialog(state: InvitationAdminState, onDismiss: () -> Unit, onIssue: (String, String?) -> Unit) {
    var role by remember { mutableStateOf(InvitationRoles.MEMBER) }
    var nurseId by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("새 초대 발급") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("역할")
                listOf(InvitationRoles.MEMBER, InvitationRoles.ADMIN).forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().selectable(role == option, onClick = {
                            role = option
                            if (option == InvitationRoles.ADMIN) nurseId = null // admin invitations never link a nurse record
                        }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(role == option, onClick = null)
                        Text(roleLabel(option))
                    }
                }
                if (role == InvitationRoles.MEMBER) {
                    Text("연결할 간호사 기록 (선택)")
                    Row(Modifier.fillMaxWidth().selectable(nurseId == null, onClick = { nurseId = null }), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(nurseId == null, onClick = null)
                        Text("연결하지 않음 · 가입 시 새 기록 생성")
                    }
                    state.invitableNurses.forEach { nurse ->
                        Row(Modifier.fillMaxWidth().selectable(nurseId == nurse.nurseId, onClick = { nurseId = nurse.nurseId }), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(nurseId == nurse.nurseId, onClick = null)
                            Text(nurse.displayName)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onIssue(role, if (role == InvitationRoles.MEMBER) nurseId else null) }) { Text("발급") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

private fun copyLink(context: Context, url: String) {
    val clip = ClipData.newPlainText("NurseFlow 초대 링크", url)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        // Keeps the token out of clipboard previews and keyboard suggestions.
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

private fun shareLink(context: Context, url: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
    context.startActivity(Intent.createChooser(send, "초대 링크 공유"))
}
