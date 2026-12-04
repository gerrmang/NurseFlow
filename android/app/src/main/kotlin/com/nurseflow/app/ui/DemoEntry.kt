package com.nurseflow.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nurseflow.app.AppContainer
import com.nurseflow.app.core.session.SessionState
import com.nurseflow.app.ui.theme.NurseFlowColors

/**
 * Chooses between the real app and the in-app demo (who: someone shown NurseFlow on an emulator or phone without a
 * server or Kakao keys; why: try every screen as the ward admin or a nurse). The demo has its own container whose
 * requests never leave the device; logging out of it returns to the real login screen.
 */
@Composable
fun NurseFlowEntry(real: AppContainer, demo: () -> AppContainer) {
    var inDemo by rememberSaveable { mutableStateOf(false) }
    if (!inDemo) {
        NurseFlowRoot(real, onDemo = { admin -> demo().loginDemo(admin); inDemo = true })
        return
    }
    val container = remember { demo() }
    val state by container.session.state.collectAsStateWithLifecycle()
    var seenSignedIn by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        if (state is SessionState.SignedIn) seenSignedIn = true
        // Logged out of the demo (or the process restarted, which ends a demo session): back to the real app.
        if (state == SessionState.SignedOut && seenSignedIn) inDemo = false
        if (state == SessionState.SignedOut && !seenSignedIn && !container.loginPending) inDemo = false
    }
    if (state is SessionState.SignedIn) NurseFlowRoot(container)
    else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

/** Always visible in the demo, so a demo is never mistaken for the ward's real roster. */
@Composable
fun DemoBanner() {
    Row(
        Modifier.fillMaxWidth().background(NurseFlowColors.warningSoft).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("시연 모드 · 가상 병동이며 저장되지 않아요", style = MaterialTheme.typography.labelMedium, color = NurseFlowColors.warning, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun DemoLoginButtons(onDemo: (admin: Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("시연 계정으로 둘러보기", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text("서버나 카카오 로그인 없이 가상 병동(간호사 24명)으로 모든 화면을 둘러봐요. 바꾼 내용은 앱을 끄면 처음으로 돌아가요.",
            style = MaterialTheme.typography.bodySmall, color = NurseFlowColors.secondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onDemo(true) }, modifier = Modifier.weight(1f)) { Text("병동 관리자") }
            OutlinedButton(onClick = { onDemo(false) }, modifier = Modifier.weight(1f)) { Text("간호사 A2") }
        }
    }
}
