package com.nurseflow.app.feature.roster

import com.nurseflow.app.core.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class RevisionShift(val code: String, val start: String, val end: String)
data class RevisionRow(val key: String, val date: String, val name: String, val before: List<RevisionShift>, val after: List<RevisionShift>)
data class RevisionContent(val history: RevisionHistoryDto, val revision: Int, val previousRevision: Int?, val timeZone: String, val rows: List<RevisionRow>)
data class RevisionScreenState(val loading: Boolean = false, val content: RevisionContent? = null, val error: String? = null, val publicationChanged: Boolean = false)

class PublishedRevisionModel(private val api: RevisionApi, private val wardId: String, private val scope: CoroutineScope, private val onDenied: () -> Unit) {
    private val mutable = MutableStateFlow(RevisionScreenState())
    val state = mutable.asStateFlow()
    private var job: Job? = null
    private var ticket = 0
    fun clear() { ++ticket; job?.cancel(); mutable.value = RevisionScreenState() }
    fun load(month: String, mode: RosterMode, revision: Int?) {
        clear()
        val mine = ticket
        mutable.value = RevisionScreenState(loading = true)
        job = scope.launch {
            try {
                require(revision != null)
                val history = apiCall { api.history(wardId, month) }
                if (mine != ticket) return@launch
                require(history.wardId == wardId && history.month == month)
                val content = if (mode == RosterMode.MINE) {
                    val changes = apiCall { api.mine(wardId, month) }
                    require(changes.wardId == wardId && changes.month == month)
                    RevisionContent(history, changes.revision, changes.previousRevision, changes.timeZone, changes.changes.map { c ->
                        RevisionRow(c.date, c.date, "내 근무", c.before.map { RevisionShift(it.shiftType, it.startsAt, it.endsAt) }, c.after.map { RevisionShift(it.shiftType, it.startsAt, it.endsAt) })
                    }.sortedBy { it.date })
                } else {
                    val changes = apiCall { api.ward(wardId, month) }
                    require(changes.wardId == wardId && changes.month == month)
                    RevisionContent(history, changes.revision, changes.previousRevision, changes.timeZone, changes.toRows())
                }
                if (mine != ticket) return@launch
                java.time.ZoneId.of(content.timeZone)
                history.items.forEach { java.time.Instant.parse(it.publishedAt) }
                content.rows.forEach { row ->
                    require(java.time.YearMonth.from(java.time.LocalDate.parse(row.date)).toString() == month)
                    (row.before + row.after).forEach { shift ->
                        require(shift.code.isNotBlank() && java.time.Instant.parse(shift.start).isBefore(java.time.Instant.parse(shift.end)))
                    }
                }
                val current = history.items.filter { it.current }
                val previous = history.items.firstOrNull { !it.current }
                if (current.size != 1 || current.single().revision != revision || content.revision != revision || content.previousRevision != previous?.revision) {
                    mutable.value = RevisionScreenState(error = "새 근무표가 공개됐어요. 근무표를 다시 불러와 주세요.", publicationChanged = true)
                } else {
                    require(content.previousRevision != null || content.rows.isEmpty())
                    mutable.value = RevisionScreenState(content = content)
                }
            } catch (e: CancellationException) { throw e
            } catch (e: ApiException) {
                if (mine != ticket) return@launch
                mutable.value = RevisionScreenState(error = "변경 기록을 불러오지 못했어요.")
                if (e.status == 401 || e.status == 403 || e.code == "WARD_NOT_FOUND") { clear(); onDenied() }
            } catch (_: Exception) {
                if (mine == ticket) mutable.value = RevisionScreenState(error = "변경 기록을 표시하지 못했어요. 다시 불러와 주세요.")
            }
        }
    }
}

internal fun WardChangesDto.toRows(): List<RevisionRow> {
    val before = mutableMapOf<String, MutableList<RevisionShift>>()
    val after = mutableMapOf<String, MutableList<RevisionShift>>()
    val identities = mutableMapOf<String, Pair<String, String>>()
    changes.forEach { change ->
        listOf(change.before to before, change.after to after).forEach { (shifts, target) ->
            shifts.forEach { shift ->
                val key = "${change.date}:${shift.nurseId}"
                identities[key] = change.date to (shift.displayName ?: "이름 없음")
                target.getOrPut(key) { mutableListOf() }.add(RevisionShift(shift.shiftCode, shift.startsAt, shift.endsAt))
            }
        }
    }
    fun signature(values: List<RevisionShift>) = values.sortedWith(compareBy({ it.start }, { it.end }, { it.code }))
    return identities.mapNotNull { (key, identity) ->
        val old = before[key].orEmpty(); val new = after[key].orEmpty()
        if (signature(old) == signature(new)) null else RevisionRow(key, identity.first, identity.second, old, new)
    }.sortedWith(compareBy({ it.date }, { it.name }, { it.key }))
}
