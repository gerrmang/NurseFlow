package com.nurseflow.app.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nurseflow.app.core.ui.*
import com.nurseflow.app.ui.theme.NurseFlowColors as C

/**
 * 더보기 (web: settings under "더보기" on mobile). UseCase: switch ward, open the admin-only setup pages
 * (invitations, work settings, rules and Night, holidays and target hours), and log out.
 */
@Composable
fun WardMoreScreen(
    displayName: String?,
    wardName: String,
    isAdmin: Boolean,
    onSwitchWard: () -> Unit,
    onInvitations: () -> Unit,
    onScheduleSettings: () -> Unit,
    onHolidaySettings: () -> Unit,
    onRuleSettings: () -> Unit,
    onPasteInvitation: () -> Unit,
    onLogout: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(C.canvas).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        NfCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NfAvatar(displayName?.take(1) ?: "나", size = 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(displayName?.let { "${it}님" } ?: "내 계정", style = MaterialTheme.typography.titleMedium, color = C.text)
                    Text(wardName, style = MaterialTheme.typography.bodyMedium, color = C.secondary)
                }
                NfBadge(if (isAdmin) "관리자" else "간호사", if (isAdmin) Tone.Brand else Tone.Muted)
            }
        }
        NfCard(padding = 8.dp) {
            NfListRow("병동 바꾸기", onSwitchWard, icon = NfIcons.swap)
            NfDivider()
            NfListRow("초대 링크 붙여넣기", onPasteInvitation, icon = NfIcons.invite)
        }
        if (isAdmin) {
            NfSectionTitle("병동 설정")
            NfCard(padding = 8.dp) {
                NfListRow("초대 관리", onInvitations, icon = NfIcons.invite)
                NfDivider()
                NfListRow("근무 설정", onScheduleSettings, detail = "근무 유형·필요 인원·승인 부재", icon = NfIcons.settings)
                NfDivider()
                NfListRow("근무 규칙·Night", onRuleSettings, detail = "연속근무·Night 전담·팀 간 지원", icon = NfIcons.settings)
                NfDivider()
                NfListRow("휴일·목표시간", onHolidaySettings, icon = NfIcons.clock)
            }
        }
        NfCard(padding = 8.dp) {
            NfListRow("로그아웃", onLogout, icon = NfIcons.logout)
        }
    }
}
