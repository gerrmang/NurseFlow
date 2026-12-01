package com.nurseflow.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nurseflow.app.AppContainer
import com.nurseflow.app.BuildConfig
import com.nurseflow.app.core.session.SessionState
import com.nurseflow.app.feature.auth.LoginScreen
import com.nurseflow.app.feature.auth.LoginViewModel
import com.nurseflow.app.feature.invite.JoinInvitationScreen
import com.nurseflow.app.feature.invite.JoinInvitationViewModel
import com.nurseflow.app.feature.invite.PasteInviteDialog
import com.nurseflow.app.feature.invite.admin.InvitationAdminScreen
import com.nurseflow.app.feature.invite.admin.InvitationAdminViewModel
import com.nurseflow.app.feature.roster.PublishedRosterScreen
import com.nurseflow.app.feature.roster.PublishedRosterViewModel
import com.nurseflow.app.feature.ward.WardListScreen
import com.nurseflow.app.feature.ward.WardsUiState
import com.nurseflow.app.feature.ward.WardsViewModel
import com.nurseflow.app.feature.ward.create.IntentPhase
import com.nurseflow.app.feature.ward.create.WardCreateScreen
import com.nurseflow.app.feature.ward.create.WardCreateViewModel
import com.nurseflow.app.feature.ward.create.resolveCreateIntent
import com.nurseflow.app.feature.staff.StaffAdminScreen
import com.nurseflow.app.feature.staff.StaffAdminViewModel
import com.nurseflow.app.feature.offrequest.OffRequestScreen
import com.nurseflow.app.feature.offrequest.OffRequestViewModel
import com.nurseflow.app.feature.holiday.HolidaySettingsScreen
import com.nurseflow.app.feature.holiday.HolidaySettingsViewModel
import com.nurseflow.app.feature.schedule.ScheduleSettingsScreen
import com.nurseflow.app.feature.schedule.ScheduleSettingsViewModel
import com.nurseflow.app.feature.ward.WardOverviewScreen
import com.nurseflow.app.feature.ward.WardOverviewViewModel
import com.nurseflow.app.core.ui.WardNavigation
import com.nurseflow.app.feature.ward.WardPolicyScreen
import com.nurseflow.app.feature.ward.WardPolicyViewModel
import com.nurseflow.app.feature.draft.DraftRosterScreen
import com.nurseflow.app.feature.draft.DraftRosterViewModel

@Composable
fun NurseFlowRoot(container: AppContainer) {
    val preferences = LocalContext.current.getSharedPreferences("ward_navigation", android.content.Context.MODE_PRIVATE)
    val session by container.session.state.collectAsStateWithLifecycle()
    val pendingInvite by container.invites.current.collectAsStateWithLifecycle()
    val invalidInvite by container.invites.invalidLink.collectAsStateWithLifecycle()
    val sessionModels: SessionViewModelStore = viewModel()
    val owner = sessionModels.ownerFor(session)
    var demo by remember { mutableStateOf(false) }
    // Selection belongs to one signed-in session; a new session identity starts without one.
    val sessionKey = (session as? SessionState.SignedIn)?.let { "${it.userId}:${it.generation}" }
    var selectedWardId by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var adminWardId by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var inviteTargetId by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var staffWardId by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var offWardId by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var scheduleWardId by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var holidayWardId by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var overviewPage by rememberSaveable(sessionKey) { mutableStateOf("home") }
    var policyKind by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var draftMonth by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var settingsMonth by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var settingsNurse by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var settingsFromDraft by rememberSaveable(sessionKey) { mutableStateOf(false) }
    var entryResolved by rememberSaveable(sessionKey) { mutableStateOf(false) }
    var wardEntry by rememberSaveable(sessionKey) { mutableStateOf(0) }
    var pasting by remember(sessionKey) { mutableStateOf(false) }
    var creatingWard by rememberSaveable(sessionKey) { mutableStateOf(false) }
    // "Log in, then create a ward": set only from the login screen and consumed (or dropped) on the
    // first sign-in, so it is deliberately independent of the session key. See resolveCreateIntent.
    var createAfterLogin by rememberSaveable { mutableStateOf(false) }
    val intentPhase = when (session) {
        SessionState.SignedOut, SessionState.Restoring -> IntentPhase.WAITING
        is SessionState.SignedIn -> IntentPhase.SIGNED_IN
        else -> IntentPhase.ENDED
    }
    LaunchedEffect(intentPhase, createAfterLogin) {
        // A failed logout/restore means the login the intent belonged to did not happen.
        if (resolveCreateIntent(createAfterLogin, intentPhase, invitationPending = false).clear && intentPhase != IntentPhase.SIGNED_IN) {
            createAfterLogin = false
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        if (demo) {
            BackHandler { demo = false }
            Text("가상 데이터 시연 · 서버와 공유되지 않음", Modifier.padding(8.dp))
            TextButton(onClick = { demo = false }) { Text("시연 나가기") }
            Box(Modifier.weight(1f)) { NurseFlowApp() }
        } else {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                Box(Modifier.weight(1f)) {
                    when (val current = session) {
                        SessionState.Restoring -> CircularProgressIndicator()
                        SessionState.SignedOut -> LoginScreen(
                            viewModel { LoginViewModel(container.session, container.kakao) },
                            invitationWaiting = pendingInvite != null,
                            onCancelInvitation = { container.invites.clear() },
                            createIntentArmed = createAfterLogin,
                            onCreateWard = { createAfterLogin = true },
                            onCancelCreateIntent = { createAfterLogin = false },
                            onPasteInvitation = { pasting = true },
                        )
                        SessionState.LogoutFailed -> Column(Modifier.padding(24.dp)) {
                            Text("저장된 로그인 정보를 지우지 못했어요. 로그아웃을 다시 시도해 주세요.")
                            Button(onClick = container::logout) { Text("로그아웃 재시도") }
                        }
                        is SessionState.RestoreFailed -> Column(Modifier.padding(24.dp)) {
                            Text(current.message)
                            Button(onClick = { container.restoreSession() }) { Text("세션 복원 재시도") }
                            TextButton(onClick = container::logout) { Text("로그아웃하고 다시 로그인") }
                        }
                        is SessionState.SignedIn -> {
                            val wardsModel = viewModel { WardsViewModel(container.api) }
                            val wards by wardsModel.state.collectAsStateWithLifecycle()
                            val loaded = (wards as? WardsUiState.Loaded)?.wards
                            val ward = loaded?.firstOrNull { it.wardId == selectedWardId }
                            val adminWard = loaded?.firstOrNull { it.wardId == adminWardId && it.isAdmin }
                            val staffWard = loaded?.firstOrNull { it.wardId == staffWardId && it.isAdmin }
                            val offWard = loaded?.firstOrNull { it.wardId == offWardId }
                            val scheduleWard = loaded?.firstOrNull { it.wardId == scheduleWardId && it.isAdmin }
                            val holidayWard = loaded?.firstOrNull { it.wardId == holidayWardId && it.isAdmin }
                            // Created for the whole session so a newer link replaces, not duplicates, the flow.
                            // One fixed-key model; reset() on entry and exit means flows never pile up in the store.
                            val createModel = viewModel(key = "ward-create") {
                                WardCreateViewModel(
                                    container.wardCreationApi,
                                    onSessionInvalid = { container.logout() },
                                    onCreated = wardsModel::onCreated,
                                )
                            }
                            val createState by createModel.state.collectAsStateWithLifecycle()
                            val enterCreate = { createModel.reset(); creatingWard = true }
                            val leaveCreate = { createModel.leave { wardsModel.reload(silent = true) }; creatingWard = false }
                            LaunchedEffect(createAfterLogin, pendingInvite != null) {
                                val resolution = resolveCreateIntent(createAfterLogin, IntentPhase.SIGNED_IN, pendingInvite != null)
                                if (resolution.clear) createAfterLogin = false
                                if (resolution.open) enterCreate()
                            }
                            val join = viewModel(key = "join") {
                                JoinInvitationViewModel(
                                    container.invitationApi, container.api, container.invites,
                                    onSessionInvalid = { container.logout() },
                                )
                            }
                            val activeWard = offWard ?: holidayWard ?: scheduleWard ?: staffWard ?: adminWard ?: ward
                            LaunchedEffect(loaded, pendingInvite, creatingWard, current.userId) {
                                if (!entryResolved && loaded != null && pendingInvite == null && !creatingWard) {
                                    entryResolved = true
                                    if (selectedWardId == null) {
                                        val recent = preferences.getString("ward-${current.userId}", null)
                                        val target = loaded.firstOrNull { it.wardId == recent } ?: loaded.singleOrNull()
                                        if (target != null) { selectedWardId = target.wardId; overviewPage = "home" }
                                    }
                                }
                            }
                            LaunchedEffect(activeWard?.wardId, current.userId) {
                                activeWard?.let { preferences.edit().putString("ward-${current.userId}", it.wardId).apply() }
                            }
                            val navigate: (String) -> Unit = { page ->
                                val target = activeWard
                                if (target != null) {
                                    selectedWardId = target.wardId
                                    adminWardId = null; staffWardId = null; offWardId = null; scheduleWardId = null; holidayWardId = null
                                    overviewPage = page
                                    if (page.startsWith("draft/")) { draftMonth = page.substringAfter("draft/"); overviewPage = "roster" }
                                    if (page.startsWith("rest/")) {
                                        val parts = page.split('/')
                                        settingsMonth = parts.getOrNull(1); settingsNurse = parts.getOrNull(2); settingsFromDraft = true
                                        if (target.isAdmin) scheduleWardId = target.wardId
                                    }
                                    policyKind = if (page.startsWith("policy/")) page.substringAfter("policy/") else null
                                    when (page) {
                                        "requests" -> offWardId = target.wardId
                                        "staff" -> if (target.isAdmin) staffWardId = target.wardId
                                        "settings" -> if (target.isAdmin) { settingsMonth = null; settingsNurse = null; settingsFromDraft = false; scheduleWardId = target.wardId }
                                        "holiday" -> if (target.isAdmin) holidayWardId = target.wardId
                                        "invites" -> if (target.isAdmin) { inviteTargetId = null; adminWardId = target.wardId }
                                        "roster" -> wardEntry += 1
                                    }
                                }
                            }
                            val switchWard = {
                                selectedWardId = null; adminWardId = null; staffWardId = null; offWardId = null; scheduleWardId = null; holidayWardId = null
                                overviewPage = "home"
                                policyKind = null
                                entryResolved = true
                                wardsModel.reload()
                            }
                            Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f)) {
                            when {
                                // An invitation being handled takes precedence over the ward screens.
                                pendingInvite != null -> {
                                    BackHandler { join.close() }
                                    JoinInvitationScreen(join) { wardId ->
                                        wardsModel.reload()
                                        adminWardId = null
                                        selectedWardId = wardId
                                        staffWardId = null
                                        offWardId = null
                                        scheduleWardId = null
                                        holidayWardId = null
                                        wardEntry += 1
                                    }
                                }
                                creatingWard -> {
                                    BackHandler { if (!createState.creating) leaveCreate() }
                                    WardCreateScreen(
                                        createModel,
                                        onClose = { leaveCreate() },
                                        onShowWardList = { leaveCreate() },
                                        onOpenRoster = { leaveCreate(); adminWardId = null; selectedWardId = it.wardId; wardEntry += 1 },
                                        onOpenInvites = { leaveCreate(); adminWardId = it.wardId },
                                        onOpenStaff = { leaveCreate(); staffWardId = it.wardId },
                                    )
                                }
                                policyKind != null && ward != null && ward.isAdmin -> {
                                    val kind = policyKind!!
                                    val policy = viewModel(key = "policy-${ward.wardId}-$kind") {
                                        WardPolicyViewModel(container.wardPolicyApi(), container.api, container.staffAdminApi(), container.scheduleSettingsApi(), ward.wardId, kind,
                                            sessionValid = { val now = container.session.state.value; now is SessionState.SignedIn && now.userId == current.userId && now.generation == current.generation },
                                            onSessionInvalid = { container.logout() })
                                    }
                                    WardPolicyScreen(policy) { policyKind = null; overviewPage = "setup" }
                                }
                                offWard != null -> {
                                    val off = viewModel(key = "off-${offWard.wardId}-${offWard.isAdmin}") {
                                        OffRequestViewModel(container.offRequestApi(), offWard.wardId, offWard.isAdmin,
                                            memberships = { container.api.wards().items },
                                            sessionValid = { val now = container.session.state.value; now is SessionState.SignedIn && now.userId == current.userId && now.generation == current.generation },
                                            onSessionInvalid = { container.logout() })
                                    }
                                    OffRequestScreen(offWard.wardName, off) { offWardId = null; wardsModel.reload(silent = true) }
                                }
                                holidayWard != null -> {
                                    val holidays = viewModel(key = "holiday-${holidayWard.wardId}") {
                                        HolidaySettingsViewModel(container.holidaySettingsApi(), holidayWard.wardId,
                                            memberships = { container.api.wards().items },
                                            sessionValid = { val now = container.session.state.value; now is SessionState.SignedIn && now.userId == current.userId && now.generation == current.generation },
                                            onSessionInvalid = { container.logout() })
                                    }
                                    HolidaySettingsScreen(holidayWard.wardName, holidays,
                                        onBack = { holidayWardId = null; wardsModel.reload(silent = true) },
                                        onForbidden = { holidayWardId = null; selectedWardId = null; wardsModel.reload() })
                                }
                                scheduleWard != null -> {
                                    val settings = viewModel(key = "schedule-${scheduleWard.wardId}") {
                                        ScheduleSettingsViewModel(container.scheduleSettingsApi(), scheduleWard.wardId,
                                            memberships = { container.api.wards().items },
                                            sessionValid = { val now = container.session.state.value; now is SessionState.SignedIn && now.userId == current.userId && now.generation == current.generation },
                                            onSessionInvalid = { container.logout() })
                                    }
                                    ScheduleSettingsScreen(scheduleWard.wardName, settings,
                                        onBack = { scheduleWardId = null; if (settingsFromDraft) overviewPage = "roster"; wardsModel.reload(silent = true) },
                                        onForbidden = { scheduleWardId = null; staffWardId = null; selectedWardId = null; wardsModel.reload() },
                                        initialTab = if (settingsFromDraft) "OF · SOF" else "근무 유형", initialMonth = settingsMonth, initialNurseId = settingsNurse)
                                }
                                staffWard != null -> {
                                    val staff = viewModel(key = "staff-${staffWard.wardId}") {
                                        StaffAdminViewModel(container.staffAdminApi(), staffWard.wardId,
                                            memberships = { container.api.wards().items },
                                            sessionValid = { val now = container.session.state.value; now is SessionState.SignedIn && now.userId == current.userId && now.generation == current.generation },
                                            onSessionInvalid = { container.logout() })
                                    }
                                    StaffAdminScreen(staffWard.wardName, staff,
                                        onBack = { staffWardId = null; wardsModel.reload(silent = true) },
                                        onForbidden = { staffWardId = null; selectedWardId = null; wardsModel.reload() },
                                        onScheduleSettings = { navigate("settings") },
                                        onInvitations = { inviteTargetId = null; staffWardId = null; adminWardId = staffWard.wardId },
                                        onInviteNurse = { inviteTargetId = it; staffWardId = null; adminWardId = staffWard.wardId })
                                }
                                adminWard != null -> {
                                    BackHandler { adminWardId = null }
                                    val admin = viewModel(key = "invites-${adminWard.wardId}") {
                                        InvitationAdminViewModel(
                                            container.invitationApi, adminWard.wardId, BuildConfig.INVITE_LINK_BASE,
                                            onSessionInvalid = { container.logout() },
                                        )
                                    }
                                    InvitationAdminScreen(
                                        adminWard.wardName, admin,
                                        onBack = { adminWardId = null; inviteTargetId = null },
                                        initialNurseId = inviteTargetId,
                                        // The server no longer grants admin access: leave and refresh memberships.
                                        onForbidden = { adminWardId = null; wardsModel.reload() },
                                    )
                                }
                                ward == null -> WardListScreen(
                                    wardsModel,
                                    onSelect = { selectedWardId = it.wardId; overviewPage = "home"; wardEntry += 1 },
                                    onPasteInvitation = { pasting = true },
                                    onCreateWard = enterCreate,
                                    onLogout = container::logout,
                                )
                                else -> {
                                    BackHandler { if (overviewPage in listOf("setup", "profile")) overviewPage = "more" else selectedWardId = null }
                                    if (overviewPage in listOf("home", "more", "setup", "profile")) {
                                        val overview = viewModel(key = "overview-${ward.wardId}-${ward.isAdmin}") {
                                            WardOverviewViewModel(container.wardOverviewApi(), container.api, ward.wardId, ward.isAdmin,
                                                sessionValid = { val now = container.session.state.value; now is SessionState.SignedIn && now.userId == current.userId && now.generation == current.generation },
                                                onSessionInvalid = { container.logout() })
                                        }
                                        WardOverviewScreen(ward, (wards as? WardsUiState.Loaded)?.displayName.orEmpty(), overviewPage, overview, navigate, switchWard, { container.logout() })
                                    } else if (ward.isAdmin && overviewPage == "roster") {
                                        val initialMonth = draftMonth?.let { runCatching { java.time.YearMonth.parse(it) }.getOrNull() } ?: java.time.YearMonth.now().plusMonths(1)
                                        val draft = viewModel(key = "draft-${ward.wardId}-$initialMonth") {
                                            DraftRosterViewModel(container.draftRosterApi(), container.api, ward.wardId,
                                                sessionValid = { val now = container.session.state.value; now is SessionState.SignedIn && now.userId == current.userId && now.generation == current.generation },
                                                onSessionInvalid = { container.logout() }, initialMonth = initialMonth)
                                        }
                                        DraftRosterScreen(ward.wardName, draft, onBack = { overviewPage = "home" }, onNavigate = navigate)
                                    } else {
                                    val roster = viewModel(key = "roster-${ward.wardId}") {
                                        PublishedRosterViewModel(container.api, ward.wardId, ward.canViewWardCalendar)
                                    }
                                    PublishedRosterScreen(ward.wardName, wardEntry, roster) { selectedWardId = null }
                                    }
                                }
                            }
                            }
                            if (activeWard != null && pendingInvite == null && !creatingWard) {
                                val tab = when {
                                    offWard != null -> "requests"
                                    staffWard != null || adminWard != null -> "staff"
                                    policyKind != null || scheduleWard != null || holidayWard != null || overviewPage in listOf("setup", "profile") -> "more"
                                    overviewPage == "published" -> "roster"
                                    else -> overviewPage
                                }
                                WardNavigation(tab, activeWard.isAdmin, navigate)
                            }
                            }
                            if (pasting) PasteInviteDialog(onDismiss = { pasting = false }) {
                                pasting = false
                                container.invites.offer(it)
                            }
                        }
                    }
                }
            }
            if (invalidInvite) AlertDialog(
                onDismissRequest = container.invites::dismissInvalidLink,
                title = { Text("초대 링크 오류") },
                text = { Text("올바른 초대 링크가 아니에요. 관리자에게 받은 링크를 다시 열어 주세요.") },
                confirmButton = { TextButton(onClick = container.invites::dismissInvalidLink) { Text("확인") } },
            )
            if (pasting && session !is SessionState.SignedIn) PasteInviteDialog(onDismiss = { pasting = false }) {
                pasting = false
                container.invites.offer(it)
            }
            // Demo data is reachable only outside a signed-in session and never substitutes for server data.
            if (session !is SessionState.SignedIn) {
                TextButton(onClick = { demo = true }) { Text("가상 근무표 시연 보기 (서버 미연동)") }
            }
        }
    }
}
