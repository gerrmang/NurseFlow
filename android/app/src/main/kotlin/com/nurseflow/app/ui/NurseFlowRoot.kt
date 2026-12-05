package com.nurseflow.app.ui

import java.time.YearMonth
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
import com.nurseflow.app.feature.draft.DraftReviewScreen
import com.nurseflow.app.feature.draft.DraftReviewViewModel
import com.nurseflow.app.feature.holiday.HolidaySettingsScreen
import com.nurseflow.app.feature.holiday.HolidaySettingsViewModel
import com.nurseflow.app.feature.rules.RuleSettingsScreen
import com.nurseflow.app.feature.rules.RuleSettingsViewModel
import com.nurseflow.app.feature.schedule.ScheduleSettingsScreen
import com.nurseflow.app.feature.schedule.ScheduleSettingsViewModel
import com.nurseflow.app.feature.home.ApiWardHomeSource
import com.nurseflow.app.feature.home.WardHomeActions
import com.nurseflow.app.feature.home.WardHomeScreen
import com.nurseflow.app.feature.home.WardHomeViewModel
import com.nurseflow.app.feature.home.WardMoreScreen

@Composable
fun NurseFlowRoot(container: AppContainer, onDemo: ((admin: Boolean) -> Unit)? = null) {
    val session by container.session.state.collectAsStateWithLifecycle()
    val pendingInvite by container.invites.current.collectAsStateWithLifecycle()
    val invalidInvite by container.invites.invalidLink.collectAsStateWithLifecycle()
    val sessionModels: SessionViewModelStore = viewModel()
    val owner = sessionModels.ownerFor(session)
    // Selection belongs to one signed-in session; a new session identity starts without one.
    val sessionKey = (session as? SessionState.SignedIn)?.let { "${it.userId}:${it.generation}" }
    var selectedWardId by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var adminWardId by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    /** The month preferred days off opens on, when it was opened for one (e.g. an unpublished month); null for its default. */
    var offMonth by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    /** Counts entries into preferred days off, so a reused screen opens on the month it was opened for each time. */
    var offEntry by rememberSaveable(sessionKey) { mutableStateOf(0) }
    var scheduleWardId by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    /** The month work settings open on when opened for one (a draft's month); null for its current month. */
    var scheduleMonth by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    /** Counts entries into work settings, so a reused screen opens on the month it was opened for each time. */
    var scheduleEntry by rememberSaveable(sessionKey) { mutableStateOf(0) }
    var holidayWardId by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var ruleWardId by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    var wardEntry by rememberSaveable(sessionKey) { mutableStateOf(0) }
    var tabName by rememberSaveable(sessionKey) { mutableStateOf(WardTab.HOME.name) }
    /** Admin roster tab: draft work (true) or the published month (false). */
    var rosterDraft by rememberSaveable(sessionKey) { mutableStateOf(false) }
    // A published date the admin chose to fill: the draft review opens on it once, then forgets it.
    var draftFocus by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
    /** A lone ward opens by itself only on the first ward list of a session. */
    var autoOpened by rememberSaveable(sessionKey) { mutableStateOf(false) }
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
        if (container.isDemo) DemoBanner()
        run {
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
                            // The demo is offered only on the login screen of the real app and never mixes with server data.
                            demo = onDemo?.let { start -> @Composable { DemoLoginButtons(start) } },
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
                            val scheduleWard = loaded?.firstOrNull { it.wardId == scheduleWardId && it.isAdmin }
                            val holidayWard = loaded?.firstOrNull { it.wardId == holidayWardId && it.isAdmin }
                            val ruleWard = loaded?.firstOrNull { it.wardId == ruleWardId && it.isAdmin }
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
                            val selectWard = { wardId: String, tab: WardTab ->
                                adminWardId = null; scheduleWardId = null; holidayWardId = null; ruleWardId = null
                                selectedWardId = wardId; tabName = tab.name; wardEntry += 1
                            }
                            // One ward: open it directly, once per session (switching wards later shows the list).
                            LaunchedEffect(loaded) {
                                val only = loaded?.singleOrNull()
                                if (!autoOpened && only != null && selectedWardId == null && pendingInvite == null && !creatingWard) selectWard(only.wardId, WardTab.HOME)
                                if (loaded != null) autoOpened = true
                            }
                            val sessionValid = { val now = container.session.state.value; now is SessionState.SignedIn && now.userId == current.userId && now.generation == current.generation }
                            when {
                                // An invitation being handled takes precedence over the ward screens.
                                pendingInvite != null -> {
                                    BackHandler { join.close() }
                                    JoinInvitationScreen(join) { wardId ->
                                        wardsModel.reload()
                                        selectWard(wardId, WardTab.HOME)
                                    }
                                }
                                creatingWard -> {
                                    BackHandler { if (!createState.creating) leaveCreate() }
                                    WardCreateScreen(
                                        createModel,
                                        onClose = { leaveCreate() },
                                        onShowWardList = { leaveCreate(); selectedWardId = null },
                                        onOpenRoster = { leaveCreate(); selectWard(it.wardId, WardTab.HOME) },
                                        onOpenInvites = { leaveCreate(); selectWard(it.wardId, WardTab.HOME); adminWardId = it.wardId },
                                        onOpenStaff = { leaveCreate(); selectWard(it.wardId, WardTab.MEMBERS) },
                                    )
                                }
                                ruleWard != null -> {
                                    val rules = viewModel(key = "rules-${ruleWard.wardId}") {
                                        RuleSettingsViewModel(container.ruleSettingsApi(), ruleWard.wardId,
                                            memberships = { container.api.wards().items }, sessionValid = sessionValid,
                                            onSessionInvalid = { container.logout() })
                                    }
                                    RuleSettingsScreen(ruleWard.wardName, rules,
                                        onBack = { ruleWardId = null; wardsModel.reload(silent = true) },
                                        onForbidden = { ruleWardId = null; selectedWardId = null; wardsModel.reload() })
                                }
                                holidayWard != null -> {
                                    val holidays = viewModel(key = "holiday-${holidayWard.wardId}") {
                                        HolidaySettingsViewModel(container.holidaySettingsApi(), holidayWard.wardId,
                                            memberships = { container.api.wards().items }, sessionValid = sessionValid,
                                            onSessionInvalid = { container.logout() })
                                    }
                                    HolidaySettingsScreen(holidayWard.wardName, holidays,
                                        onBack = { holidayWardId = null; wardsModel.reload(silent = true) },
                                        onForbidden = { holidayWardId = null; selectedWardId = null; wardsModel.reload() })
                                }
                                scheduleWard != null -> {
                                    val settings = viewModel(key = "schedule-${scheduleWard.wardId}") {
                                        ScheduleSettingsViewModel(container.scheduleSettingsApi(), scheduleWard.wardId,
                                            memberships = { container.api.wards().items }, sessionValid = sessionValid,
                                            onSessionInvalid = { container.logout() })
                                    }
                                    LaunchedEffect(scheduleEntry) { settings.enter(scheduleEntry, scheduleMonth) }
                                    ScheduleSettingsScreen(scheduleWard.wardName, settings,
                                        onBack = { scheduleWardId = null; wardsModel.reload(silent = true) },
                                        onForbidden = { scheduleWardId = null; selectedWardId = null; wardsModel.reload() })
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
                                        onBack = { adminWardId = null },
                                        // The server no longer grants admin access: leave and refresh memberships.
                                        onForbidden = { adminWardId = null; wardsModel.reload() },
                                    )
                                }
                                ward == null -> WardListScreen(
                                    wardsModel,
                                    onSelect = { selectWard(it.wardId, WardTab.HOME) },
                                    onPasteInvitation = { pasting = true },
                                    onCreateWard = enterCreate,
                                    onLogout = container::logout,
                                )
                                else -> {
                                    val member = "WARD_MEMBER" in ward.roles
                                    val tab = WardTab.valueOf(tabName).allowedFor(ward.isAdmin)
                                    val goHome = { tabName = WardTab.HOME.name }
                                    val manyWards = (loaded?.size ?: 0) > 1
                                    BackHandler(enabled = tab != WardTab.HOME || manyWards) {
                                        if (tab != WardTab.HOME) goHome() else selectedWardId = null
                                    }
                                    val openRequests = { month: YearMonth? ->
                                        offMonth = month?.toString(); offEntry += 1; tabName = WardTab.REQUESTS.name
                                    }
                                    WardShell(ward.wardName, ward.isAdmin, (wards as? WardsUiState.Loaded)?.displayName?.takeIf { it.isNotBlank() }, tab,
                                        onTab = { next ->
                                            if (next == WardTab.REQUESTS && tab != WardTab.REQUESTS) openRequests(null) else tabName = next.name
                                            // Entering the roster tab reads the latest published month, as reopening the ward did.
                                            if (next == WardTab.ROSTER && tab != WardTab.ROSTER) wardEntry += 1
                                        }) {
                                        when (tab) {
                                            WardTab.HOME -> {
                                                val home = viewModel(key = "home-${ward.wardId}-${ward.isAdmin}-$member") {
                                                    WardHomeViewModel(
                                                        ApiWardHomeSource(ward.wardId, container.api, container.draftRosterApi(), container.offRequestApi(),
                                                            container.invitationApi, container.staffAdminApi()),
                                                        admin = ward.isAdmin, canViewWard = ward.canViewWardCalendar,
                                                    )
                                                }
                                                // Back on home from another tab or page: show what changed there.
                                                LaunchedEffect(Unit) { if (home.state.value is com.nurseflow.app.feature.home.WardHomeState.Ready) home.reload() }
                                                WardHomeScreen(ward.wardName, ward.hospitalName, ward.isAdmin, home, object : WardHomeActions {
                                                    override fun openRoster(draft: Boolean) { rosterDraft = ward.isAdmin && draft; tabName = WardTab.ROSTER.name; wardEntry += 1 }
                                                    override fun openRequests(month: YearMonth?) = openRequests(month)
                                                    override fun openMembers() { tabName = WardTab.MEMBERS.name }
                                                    override fun openInvitations() { adminWardId = ward.wardId }
                                                })
                                            }
                                            WardTab.ROSTER -> Column {
                                                if (ward.isAdmin) RosterModeSwitch(rosterDraft) { rosterDraft = it }
                                                Box(Modifier.weight(1f)) {
                                                    if (ward.isAdmin && rosterDraft) {
                                                        val draft = viewModel(key = "draft-${ward.wardId}") {
                                                            DraftReviewViewModel(container.draftRosterApi(), ward.wardId,
                                                                memberships = { container.api.wards().items }, sessionValid = sessionValid,
                                                                onSessionInvalid = { container.logout() })
                                                        }
                                                        LaunchedEffect(draftFocus) { draftFocus?.let { draft.focusDate(it); draftFocus = null } }
                                                        DraftReviewScreen(ward.wardName, draft,
                                                            onBack = { goHome(); wardsModel.reload(silent = true) },
                                                            onForbidden = { selectedWardId = null; wardsModel.reload() },
                                                            onScheduleSettings = { month -> scheduleMonth = month; scheduleEntry += 1; scheduleWardId = ward.wardId })
                                                    } else {
                                                        // Keyed by role too: a nurse who became an admin (or the reverse) gets a fresh screen, not one built for the old role.
                                                        val roster = viewModel(key = "roster-${ward.wardId}-${ward.isAdmin}-$member") {
                                                            PublishedRosterViewModel(container.api, ward.wardId, ward.canViewWardCalendar,
                                                                // A nurse member sees their own preferred days off; admins review them on the off-request screen.
                                                                offApi = if (!ward.isAdmin && member) container.offRequestApi() else null,
                                                                revisionApi = container.revisionApi())
                                                        }
                                                        PublishedRosterScreen(ward.wardName, wardEntry, roster,
                                                            // Not published yet: a member can still send preferred days off for that month.
                                                            onOffRequests = if (ward.isAdmin || member) ({ month -> openRequests(month) }) else null,
                                                            onFillDay = if (ward.isAdmin) ({ date -> draftFocus = date.toString(); rosterDraft = true }) else null,
                                                        ) { goHome() }
                                                    }
                                                }
                                            }
                                            WardTab.REQUESTS -> if (ward.isAdmin || member) {
                                                val off = viewModel(key = "off-${ward.wardId}-${ward.isAdmin}") {
                                                    OffRequestViewModel(container.offRequestApi(), ward.wardId, ward.isAdmin,
                                                        memberships = { container.api.wards().items }, sessionValid = sessionValid,
                                                        onSessionInvalid = { container.logout() },
                                                        initialMonth = offMonth?.let(YearMonth::parse) ?: YearMonth.now())
                                                }
                                                val openMonth = offMonth?.let(YearMonth::parse) ?: YearMonth.now()
                                                LaunchedEffect(offEntry) { off.enter(offEntry, openMonth) }
                                                OffRequestScreen(ward.wardName, off) { goHome(); wardsModel.reload(silent = true) }
                                            } else Text("이 병동에서는 신청할 수 있는 항목이 없어요.", Modifier.padding(24.dp))
                                            WardTab.MEMBERS -> {
                                                val staff = viewModel(key = "staff-${ward.wardId}") {
                                                    StaffAdminViewModel(container.staffAdminApi(), ward.wardId,
                                                        memberships = { container.api.wards().items }, sessionValid = sessionValid,
                                                        onSessionInvalid = { container.logout() })
                                                }
                                                StaffAdminScreen(ward.wardName, staff,
                                                    onBack = { goHome(); wardsModel.reload(silent = true) },
                                                    onForbidden = { goHome(); wardsModel.reload() },
                                                    onScheduleSettings = { scheduleMonth = null; scheduleEntry += 1; scheduleWardId = ward.wardId })
                                            }
                                            WardTab.MORE -> WardMoreScreen(
                                                displayName = (wards as? WardsUiState.Loaded)?.displayName?.takeIf { it.isNotBlank() },
                                                wardName = ward.wardName, isAdmin = ward.isAdmin,
                                                onSwitchWard = { selectedWardId = null },
                                                onInvitations = { adminWardId = ward.wardId },
                                                onScheduleSettings = { scheduleMonth = null; scheduleEntry += 1; scheduleWardId = ward.wardId },
                                                onHolidaySettings = { holidayWardId = ward.wardId },
                                                onRuleSettings = { ruleWardId = ward.wardId },
                                                onPasteInvitation = { pasting = true },
                                                onLogout = container::logout,
                                            )
                                        }
                                    }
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
        }
    }
}
