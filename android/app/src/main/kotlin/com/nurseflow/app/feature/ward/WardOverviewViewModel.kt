package com.nurseflow.app.feature.ward

import androidx.lifecycle.ViewModel
import com.nurseflow.app.core.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.YearMonth
import java.time.ZoneId

data class WardOverviewState(
    val loading: Boolean = false, val saving: Boolean = false, val uncertain: Boolean = false,
    val error: String? = null, val notice: String? = null,
    val personal: PublishedPersonalCalendarDto? = null, val readiness: SetupReadinessDto? = null,
    val rosters: List<HomeRosterDto> = emptyList(), val profile: MyProfileDto? = null,
)

class WardOverviewViewModel(
    private val api: WardOverviewApi, private val published: NurseFlowApi,
    private val wardId: String, private val admin: Boolean,
    private val sessionValid: () -> Boolean,
    private val onSessionInvalid: () -> Unit,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private val mutable = MutableStateFlow(WardOverviewState())
    val state = mutable.asStateFlow()
    private var ticket = 0
    private var read: Job? = null
    val month: YearMonth get() = YearMonth.now(ZoneId.of("Asia/Seoul"))
    fun reload() {
        if (mutable.value.saving || !sessionValid()) return
        read?.cancel()
        val mine = ++ticket
        mutable.value = WardOverviewState(loading = true)
        read = scope.launch {
            try {
                val membership = apiCall { published.wards() }.items.firstOrNull { it.wardId == wardId }
                if (mine != ticket || !sessionValid()) return@launch
                if (membership == null || membership.isAdmin != admin) throw ApiException(403, "WARD_ACCESS_CHANGED", "소속과 역할을 다시 확인해 주세요.")
                val next = if (admin) coroutineScope {
                    val readiness = async { apiCall { api.readiness(wardId) } }
                    val current = async { apiCall { api.rosters(wardId, month.toString()) }.items }
                    val future = async { apiCall { api.rosters(wardId, month.plusMonths(1).toString()) }.items }
                    WardOverviewState(readiness = readiness.await(), rosters = current.await() + future.await())
                } else {
                    val profile = apiCall { api.profile(wardId) }
                    val personal = try { apiCall { published.publishedMine(wardId, month.toString()) } }
                    catch (e: ApiException) { if (e.code == "PUBLISHED_ROSTER_NOT_FOUND") null else throw e }
                    WardOverviewState(personal = personal, profile = profile)
                }
                if (mine == ticket && sessionValid()) mutable.value = next
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (mine == ticket && sessionValid()) { mutable.value = WardOverviewState(error = e.userMessage()); if (e is ApiException && e.status == 401) onSessionInvalid() }
            }
        }
    }
    fun saveProfile(month: String) {
        val state = mutable.value
        if (admin || state.loading || state.saving || state.uncertain || state.profile == null || !sessionValid()) return
        try { require(YearMonth.parse(month).year >= 1950) } catch (_: Exception) { mutable.value = state.copy(error = "입사 연월을 YYYY-MM 형식으로 입력해 주세요."); return }
        mutable.value = state.copy(saving = true, error = null, notice = null)
        scope.launch {
            try {
                val result = apiCall { api.saveProfile(wardId, JoinMonthDto(month)) }
                if (sessionValid()) mutable.value = mutable.value.copy(saving = false, profile = result, notice = "저장했어요.")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (sessionValid()) {
                    val denied = e is ApiException && (e.status == 401 || e.status == 403 || e.code == "WARD_NOT_FOUND")
                    mutable.value = mutable.value.copy(saving = false, profile = if (denied) null else state.profile, uncertain = !denied, error = e.userMessage(), notice = if (!denied) "저장됐을 수 있어요. 최신 정보를 다시 조회해 주세요." else null)
                    if (e is ApiException && e.status == 401) onSessionInvalid()
                }
            }
        }
    }
}
