package com.nurseflow.app.feature.auth
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import com.nurseflow.app.R
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.core.ui.KakaoButton
import com.nurseflow.app.core.ui.NfError

/**
 * [invitationWaiting]: a link was received before login. Ward and role are not shown here:
 * preview requires login, so nothing is guessed. Cancelling login keeps the invitation.
 */
@Composable
fun LoginScreen(
    viewModel: LoginViewModel,
    invitationWaiting: Boolean = false,
    onCancelInvitation: () -> Unit = {},
    createIntentArmed: Boolean = false,
    onCreateWard: () -> Unit = {},
    onCancelCreateIntent: () -> Unit = {},
    onPasteInvitation: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp).padding(bottom = 40.dp)) {
        Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Image(painterResource(R.drawable.nurseflow_logo), contentDescription = "NurseFlow · 너스플로우 병동 근무표", modifier = Modifier.size(172.dp, 42.dp))
            Spacer(Modifier.height(16.dp))
            Text("병동 근무표를 한곳에서 확인해요")
        }
        if (invitationWaiting) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("병동 초대를 받았어요. 초대 내용을 확인하려면 먼저 로그인해 주세요.")
                    TextButton(onClick = onCancelInvitation) { Text("초대 취소") }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        if (createIntentArmed) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("로그인 후 병동 만들기로 이동해요.")
                    TextButton(onClick = onCancelCreateIntent) { Text("취소") }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        NfError(state.error)
        // The plain login button means "just sign in": it drops a pending create intent.
        KakaoButton(onClick = { onCancelCreateIntent(); viewModel.login(context) }, loading = state.loading)
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onPasteInvitation, enabled = !state.loading, modifier = Modifier.fillMaxWidth()) { Text("초대 링크가 있나요? 링크 붙여넣기") }
        if (createIntentArmed) OutlinedButton(onClick = { onCreateWard(); viewModel.login(context) }, enabled = !state.loading) { Text("로그인하고 병동 만들기") }
    }
}
