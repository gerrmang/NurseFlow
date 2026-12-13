package com.nurseflow.app
import android.content.Context
import com.nurseflow.app.core.demo.DemoBackend
import com.nurseflow.app.core.demo.DemoInterceptor
import com.nurseflow.app.core.network.ApiFactory
import com.nurseflow.app.core.session.SecureTokenStore
import com.nurseflow.app.core.session.SessionManager
import com.nurseflow.app.core.session.SessionState
import com.nurseflow.app.core.session.TokenStore
import com.nurseflow.app.feature.auth.KakaoLoginClient
import com.nurseflow.app.feature.invite.PendingInvitationStore
import kotlinx.coroutines.*

class AppContainer(
    context: Context,
    private val apiBaseUrl: String = BuildConfig.API_BASE_URL,
    tokenStore: TokenStore = SecureTokenStore(context),
    val kakao: KakaoLoginClient = KakaoLoginClient(),
    /** Set only for the in-app demo: every request is answered on the device from fictional recorded data. */
    val demo: DemoBackend? = null,
) {
    private val responder = demo?.let(::DemoInterceptor)
    // Declared before init, which starts the restore and records it here.
    @Volatile private var restoring: Job? = null
    val isDemo: Boolean get() = demo != null
    val session = SessionManager(ApiFactory.authApi(apiBaseUrl, responder), tokenStore)
    val api = ApiFactory.nurseFlowApi(apiBaseUrl, session, responder)
    val invitationApi = ApiFactory.invitationApi(apiBaseUrl, session, responder)
    val wardCreationApi = ApiFactory.wardCreationApi(apiBaseUrl, session, responder)
    /** Created inside the session-owned ViewModel factory, so queued writes keep that identity. */
    fun staffAdminApi() = ApiFactory.staffAdminApi(apiBaseUrl, session, responder)
    fun offRequestApi() = ApiFactory.offRequestApi(apiBaseUrl, session, responder)
    fun scheduleSettingsApi() = ApiFactory.scheduleSettingsApi(apiBaseUrl, session, responder)
    fun holidaySettingsApi() = ApiFactory.holidaySettingsApi(apiBaseUrl, session, responder)
    fun ruleSettingsApi() = ApiFactory.ruleSettingsApi(apiBaseUrl, session, responder)
    fun draftRosterApi() = ApiFactory.draftRosterApi(apiBaseUrl, session, responder)
    fun revisionApi() = ApiFactory.revisionApi(apiBaseUrl, session, responder)
    /** Invitation link being handled; memory only, never persisted. */
    val invites = PendingInvitationStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    init {
        restoreSession()
        // An invitation received during one account's session never carries over to another
        // account (logout, expired session or account switch). One received while signed out
        // is kept so the flow can resume after login.
        scope.launch {
            var previous: SessionState.SignedIn? = null
            session.state.collect { state ->
                val signedIn = state as? SessionState.SignedIn
                if (previous != null && (signedIn?.userId != previous?.userId || signedIn?.generation != previous?.generation)) {
                    invites.clear()
                }
                previous = signedIn
            }
        }
    }
    /** Demo buttons only: signs in a fictional demo account of [admin] or nurse role. */
    @Volatile var loginPending: Boolean = false
        private set
    fun loginDemo(admin: Boolean) = scope.launch {
        if (demo == null) return@launch
        loginPending = true
        try {
            restoring?.join() // A login racing the start-up restore would be dropped as stale.
            session.loginWithKakao(if (admin) DemoBackend.TOKEN_ADMIN else DemoBackend.TOKEN_NURSE, "demo") }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* The login screen stays; the demo backend answers locally. */ }
        finally { loginPending = false }
    }
    // Startup and UI retries share the application lifetime, including Activity recreation.
    fun restoreSession() = scope.launch { session.restore() }.also { restoring = it }
    fun logout() = scope.launch {
        invites.clear()
        // SDK tokens belong to the session being ended. Never clear them after waiting for
        // server revocation: another login may already have completed by then.
        try { if (demo == null) kakao.logout() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* NurseFlow logout still runs if the SDK cache is unavailable. */ }
        finally { session.logout() }
    }
}
