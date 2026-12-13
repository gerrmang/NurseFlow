package com.nurseflow.app.feature.ward

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.network.MembershipDto
import com.nurseflow.app.core.ui.*
import com.nurseflow.app.ui.theme.NurseFlowColors as C

/**
 * Ward chooser (web WardsPage). UseCase: a person in several wards picks one; a person in none creates a ward
 * (and becomes its admin) or joins one with an invitation link. Ward tasks live inside the ward's tabs.
 */
@Composable
fun WardListScreen(
    viewModel: WardsViewModel,
    onSelect: (MembershipDto) -> Unit,
    onPasteInvitation: () -> Unit,
    onCreateWard: () -> Unit,
    onLogout: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(C.canvas)) {
        NfPageHeader("내 병동", onBack = null, trailing = { TextButton(onClick = onLogout) { Text("로그아웃", color = C.secondary) } })
        NfDivider()
        when (val current = state) {
            WardsUiState.Loading -> NfLoading()
            is WardsUiState.Failed -> Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(current.message, color = C.text)
                NfPrimaryButton("다시 시도", viewModel::reload)
            }
            is WardsUiState.Loaded -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (current.displayName.isNotBlank()) item {
                    Text("${current.displayName}님, 안녕하세요.", style = MaterialTheme.typography.titleMedium, color = C.text)
                }
                if (current.wards.isEmpty()) item {
                    NfCard {
                        Text("아직 소속된 병동이 없어요", style = MaterialTheme.typography.titleMedium, color = C.text)
                        Spacer(Modifier.height(6.dp))
                        Text("병원과 병동을 골라 새 병동을 만들면 내가 관리자가 돼요. 간호사라면 관리자에게 받은 초대 링크를 열어 주세요.",
                            style = MaterialTheme.typography.bodyMedium, color = C.secondary)
                        Spacer(Modifier.height(14.dp))
                        NfPrimaryButton("병동 만들기", onCreateWard, Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        NfSecondaryButton("초대 링크 붙여넣기", onPasteInvitation, Modifier.fillMaxWidth())
                    }
                }
                items(current.wards, key = { it.wardId }) { ward ->
                    NfCard(onClick = { onSelect(ward) }) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            NfAvatar(ward.wardName.take(1), size = 40.dp)
                            Column(Modifier.weight(1f)) {
                                Text(ward.wardName, style = MaterialTheme.typography.titleMedium, color = C.text)
                                ward.hospitalName?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = C.secondary) }
                            }
                            NfBadge(if (ward.isAdmin) "관리자" else if ("WARD_MEMBER" in ward.roles) "간호사" else "구성원", if (ward.isAdmin) Tone.Brand else Tone.Muted)
                            NfIcon(NfIcons.chevron, C.muted, size = 20.dp)
                        }
                    }
                }
                if (current.wards.isNotEmpty()) item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NfSecondaryButton("병동 만들기", onCreateWard, Modifier.weight(1f))
                        NfSecondaryButton("초대 링크 붙여넣기", onPasteInvitation, Modifier.weight(1f))
                    }
                }
                item { TextButton(onClick = viewModel::reload) { Text("새로고침", color = C.brand) } }
            }
        }
    }
}
