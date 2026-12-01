package com.nurseflow.app.feature.invite.admin

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.nurseflow.app.feature.invite.formatInstant
import com.nurseflow.app.feature.invite.roleLabel
import com.nurseflow.app.feature.invite.InvitationStatus

private sealed interface Confirm {
    data class Reissue(val row: InvitationRow) : Confirm
    data class Revoke(val row: InvitationRow) : Confirm
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InvitationAdminScreen(
    wardName: String,
    viewModel: InvitationAdminViewModel,
    onBack: () -> Unit,
    onForbidden: () -> Unit,
    initialNurseId: String? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var issuing by remember { mutableStateOf(initialNurseId != null) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    LaunchedEffect(state.forbidden) {
        if (state.forbidden) { viewModel.acknowledgeForbidden(); onForbidden() }
    }

    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text("‹ 병동 목록") }
        Text("$wardName 초대 관리", style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { issuing = true }, enabled = state.canIssue && !state.busy && !state.loading) { Text("새 초대 발급") }
            TextButton(onClick = viewModel::reload, enabled = !state.loading) { Text("새로고침") }
        }
        Text("초대 링크는 1회용이며 발급 후 24시간 동안 유효해요. 링크는 발급 직후에만 볼 수 있어요.")
        if (!state.canIssue) Text("이 빌드는 초대 링크 주소가 설정되지 않아 발급·재발급할 수 없어요. 기존 초대 조회·철회는 가능해요.")
        state.notice?.let { notice ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(notice, Modifier.weight(1f))
                    TextButton(onClick = viewModel::dismissNotice) { Text("확인") }
                }
            }
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        when {
            state.loading && state.rows.isEmpty() -> CircularProgressIndicator()
            state.loadError != null -> {
                NfError(state.loadError?.message)
                Button(onClick = viewModel::reload) { Text("다시 시도") }
            }
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                if (state.unlinked.isNotEmpty()) {
                    item { Text("미가입 간호사", style = MaterialTheme.typography.titleMedium) }
                    items(state.unlinked, key = { "nurse-${it.nurseId}" }) { nurse ->
                        Text("${nurse.displayName} · ${nurse.latest?.label ?: "초대 없음"}")
                    }
                }
                item { Text("초대 목록", style = MaterialTheme.typography.titleMedium) }
                if (state.rows.isEmpty()) item { Text("발급한 초대가 없어요.") }
                listOf(true, false).forEach { pending ->
                val rows = state.rows.filter { (it.status == InvitationStatus.PENDING) == pending }
                item { Text(if (pending) "대기 중 ${rows.size}" else "지난 초대", style = MaterialTheme.typography.bodySmall) }
                items(rows, key = { it.invitation.invitationId }) { row ->
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${row.status.label} · ${roleLabel(row.invitation.role)} ${row.shortId}", style = MaterialTheme.typography.titleSmall)
                            Text(row.target)
                            Text("발급 ${formatInstant(row.invitation.createdAt)} · 만료 ${formatInstant(row.invitation.expiresAt)}")
                            if (row.status.manageable) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { confirm = Confirm.Reissue(row) }, enabled = state.canIssue && !state.busy) { Text("재발급") }
                                OutlinedButton(onClick = { confirm = Confirm.Revoke(row) }, enabled = !state.busy) { Text("철회") }
                            }
                        }
                    }
                }
                }
            }
        }
    }

    if (issuing && !state.loading) IssueDialog(state, initialNurseId, onDismiss = { issuing = false }) { role, nurseId ->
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
        ModalBottomSheet(onDismissRequest = {}, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().heightIn(max = 650.dp).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("초대 링크가 준비됐어요", style = MaterialTheme.typography.titleLarge)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.nurseflow.app.R.drawable.invite_link), null, Modifier.size(20.dp))
                            Text("초대 링크 · ••••", style = MaterialTheme.typography.titleSmall)
                        }
                        Text("만료 · ${formatInstant(link.expiresAt)}")
                        Text("1회용 · 만든 직후에만 공유할 수 있어요.")
                    }
                }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("받는 사람 화면 미리보기", style = MaterialTheme.typography.titleMedium)
                        Text("$wardName 에서 초대했어요.")
                        Text("로그인 후 병동과 역할을 확인하고 가입해 주세요.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text("한 사람에게만 보내 주세요. 잘못 보냈다면 초대 목록에서 철회해 주세요.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = { shareLink(context, link.url) }, modifier = Modifier.fillMaxWidth()) { Text("공유") }
                OutlinedButton(onClick = { copyLink(context, link.url) }, modifier = Modifier.fillMaxWidth()) { Text("복사") }
                TextButton(onClick = viewModel::dismissLink, modifier = Modifier.fillMaxWidth()) { Text("닫기") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IssueDialog(state: InvitationAdminState, initialNurseId: String?, onDismiss: () -> Unit, onIssue: (String, String?) -> Unit) {
    var role by remember { mutableStateOf(InvitationRoles.MEMBER) }
    var nurseId by remember { mutableStateOf(initialNurseId) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().heightIn(max = 650.dp).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("새 초대 발급", style = MaterialTheme.typography.titleLarge)
                Text("누구를 초대하나요?", style = MaterialTheme.typography.titleMedium)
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
                Text("관리자는 근무표를 만들고 확정할 수 있어요. 역할을 확인해 주세요.", style = MaterialTheme.typography.bodySmall)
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.nurseflow.app.R.drawable.invite_clock), null, Modifier.size(18.dp))
                    Text("링크는 만든 뒤 24시간 동안, 한 사람만 쓸 수 있어요.", style = MaterialTheme.typography.bodySmall)
                }
                val invalidTarget = role == InvitationRoles.MEMBER && nurseId != null && state.invitableNurses.none { it.nurseId == nurseId }
                if (invalidTarget) Text("이 기록은 현재 초대할 수 없어요. 연결할 기록을 다시 선택해 주세요.", color = MaterialTheme.colorScheme.error)
                Button(onClick = { onIssue(role, if (role == InvitationRoles.MEMBER) nurseId else null) }, enabled = state.canIssue && !state.busy && !state.loading && !invalidTarget, modifier = Modifier.fillMaxWidth()) { Text("발급") }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("취소") }
            }
    }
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
