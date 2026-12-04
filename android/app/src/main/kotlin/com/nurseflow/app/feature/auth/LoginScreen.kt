package com.nurseflow.app.feature.auth
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.ui.KakaoButton
import com.nurseflow.app.core.ui.NfCard
import com.nurseflow.app.core.ui.NfError
import com.nurseflow.app.core.ui.NfSecondaryButton
import com.nurseflow.app.ui.theme.NurseFlowColors as C

/**
 * [invitationWaiting]: a link was received before login. Ward and role are not shown here:
 * preview requires login, so nothing is guessed. Cancelling login keeps the invitation.
 * [demo]: the demo-account entry, shown under the login card when offered.
 */
@Composable
fun LoginScreen(
    viewModel: LoginViewModel,
    invitationWaiting: Boolean = false,
    onCancelInvitation: () -> Unit = {},
    createIntentArmed: Boolean = false,
    onCreateWard: () -> Unit = {},
    onCancelCreateIntent: () -> Unit = {},
    demo: (@Composable () -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().background(C.canvas).verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().background(C.heroBrush).padding(horizontal = 24.dp, vertical = 40.dp)) {
            Text("NurseFlow", style = MaterialTheme.typography.displaySmall, color = Color.White)
            Spacer(Modifier.height(8.dp))
            Text("근무표 작성부터 공개, 희망 오프까지 병동 근무를 한곳에서", style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.85f))
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (invitationWaiting) NfCard {
                Text("병동 초대를 받았어요. 초대 내용을 확인하려면 먼저 로그인해 주세요.", style = MaterialTheme.typography.bodyLarge, color = C.text)
                TextButton(onClick = onCancelInvitation) { Text("초대 취소", color = C.secondary) }
            }
            if (createIntentArmed) NfCard {
                Text("로그인 후 병동 만들기로 이동해요.", style = MaterialTheme.typography.bodyLarge, color = C.text)
                TextButton(onClick = onCancelCreateIntent) { Text("취소", color = C.secondary) }
            }
            NfCard {
                Text("로그인", style = MaterialTheme.typography.titleMedium, color = C.text)
                Spacer(Modifier.height(4.dp))
                Text("카카오로 로그인하고 내 병동을 확인하세요.", style = MaterialTheme.typography.bodyMedium, color = C.secondary)
                Spacer(Modifier.height(16.dp))
                NfError(state.error)
                // The plain login button means "just sign in": it drops a pending create intent.
                KakaoButton(onClick = { onCancelCreateIntent(); viewModel.login(context) }, loading = state.loading)
                Spacer(Modifier.height(8.dp))
                NfSecondaryButton("로그인하고 병동 만들기", { onCreateWard(); viewModel.login(context) }, Modifier.fillMaxWidth(), enabled = !state.loading)
            }
            demo?.let { NfCard { it() } }
        }
    }
}
