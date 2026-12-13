package com.nurseflow.app.core.demo

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** A demo answer: HTTP status, JSON body (null for 204) and ETag. */
class DemoReply(val status: Int, val body: JsonElement?, val etag: String? = null)

enum class DemoRole { ADMIN, NURSE }

@Serializable data class DemoOffRequest(
    val requestId: String, val nurseId: String, val date: String, var status: String, val source: String,
    val submittedAt: String, var decidedAt: String? = null, val afterDeadline: Boolean = false, val note: String? = null,
)

internal val demoJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = true }

private fun JsonElement?.o(): JsonObject? = this as? JsonObject
private fun JsonElement?.arr(): JsonArray = (this as? JsonArray) ?: JsonArray(emptyList())
private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
private inline fun <reified T> enc(value: T): JsonElement = demoJson.encodeToJsonElement(value)
private fun ok(body: JsonElement?, etag: String? = null) = DemoReply(200, body, etag)
private fun fail(status: Int, code: String, extra: Map<String, JsonElement> = emptyMap()) =
    DemoReply(status, JsonObject(mapOf("code" to JsonPrimitive(code)) + extra))
private fun now() = Instant.now().toString()
private fun uuid() = UUID.randomUUID().toString()

/**
 * Demo mode only: a small in-memory ward on top of the recorded responses (ported from web/src/demo/demoWorld.ts),
 * so a demo can change things and see the result: 칸 직접 배치, 자동배치, 공개, 공개 후 수정, 희망 오프 신청·결정.
 * It starts from the recording's next-month draft and keeps every change in memory; nothing leaves the device.
 * Paths it does not answer fall back to the recording.
 */
class DemoWorld private constructor(
    private val admin: Map<String, RecordedResponse>,
    private val nurse: Map<String, RecordedResponse>,
    private val nextMonth: String,
    private val prevMonth: String,
    private val wardPath: String,
    private val summary: JsonObject,
    draft: JsonObject,
    staffBody: JsonObject,
    shiftBody: JsonObject,
) {
    private val rosterId = summary.str("rosterId")!!
    private val R = "/rosters/$rosterId"
    private val W = wardPath
    private fun read(path: String): JsonObject? = admin[path]?.takeIf { it.status == 200 }?.body.o()
    private val shiftTypes: List<JsonObject> = shiftBody["items"].arr().mapNotNull { it.o() }.filter { (it["active"] as? JsonPrimitive)?.booleanOrNull != false }
    private val myNurseId: String? = nurse["$W/my-profile"]?.body.o()?.str("nurseId")
    private val timeZone = summary.str("timeZone") ?: "Asia/Seoul"

    // ---- state ----
    private var policyRevision = read("$W/consecutive-work-policy")?.int("policyRevision") ?: 1
    private var revision = draft.int("revision") ?: 1
    private var slots: MutableList<DemoSlot> = demoJson.decodeFromJsonElement<List<DemoSlot>>(draft["slots"] ?: JsonArray(emptyList())).toMutableList()
    private var restDays: MutableList<DemoRestDay> = demoJson.decodeFromJsonElement<List<DemoRestDay>>(read("$R/rest-days")?.get("items") ?: JsonArray(emptyList())).toMutableList()
    private val prevRests: List<DemoRestDay> = read("$W/rosters?month=$prevMonth")?.get("items").arr().firstOrNull().o()?.str("rosterId")
        ?.let { read("/rosters/$it/rest-days")?.get("items") }?.let { demoJson.decodeFromJsonElement<List<DemoRestDay>>(it) } ?: emptyList()
    private class Version(val at: String, val revision: Int, val slots: List<DemoSlot>, val restDays: List<DemoRestDay> = emptyList(), val absences: List<DemoAbsence> = emptyList())
    private var published: Version? = null
    private val versions = mutableListOf<Version>()
    private var draftOpen = true
    private var job: JsonObject? = null
    private var jobPolls = 0
    private var maxConsecutive = read("$W/consecutive-work-policy")?.int("maxConsecutiveWorkDays") ?: 5
    private var nightPolicy: JsonObject = read("$W/night-policy") ?: buildJsonObject {
        put("sofNightThreshold", 6); put("sofDays", 1); put("dedicatedHeadcount", 2); put("dedicatedRotationMonths", 3); put("dedicatedMinNights", 15)
    }
    private var offPolicy: JsonObject = read("$W/off-requests/policy") ?: buildJsonObject { put("monthlyLimit", 4); put("deadlineDay", 15) }
    private val absences: MutableList<DemoAbsence> = demoJson.decodeFromJsonElement<List<DemoAbsence>>(read("$R/absences")?.get("items") ?: JsonArray(emptyList())).toMutableList()
    private val offLists = mutableMapOf<String, MutableList<DemoOffRequest>>()
    private val patterns = mutableMapOf<String, String>()
    private val staff: List<JsonObject> = staffBody["items"].arr().mapNotNull { it.o() }
    private val dedicatedTerms: MutableList<JsonObject> = (read("$W/night-dedicated-terms?includeCancelled=true") ?: read("$W/night-dedicated-terms?includeCancelled=false"))
        ?.get("items").arr().mapNotNull { it.o() }.toMutableList()
    private val allowances: MutableList<JsonObject> = read("$W/support-allowances")?.get("items").arr().mapNotNull { it.o() }.toMutableList()

    init {
        for ((path, entry) in admin) {
            Regex("^${Regex.escape(W)}/off-requests\\?month=(\\d{4}-\\d{2})$").find(path)?.let { m ->
                if (entry.status == 200) offLists[m.groupValues[1]] = demoJson.decodeFromJsonElement<List<DemoOffRequest>>(entry.body.o()?.get("items") ?: JsonArray(emptyList())).toMutableList()
            }
            Regex("/staff/([^/]+)/work-pattern$").find(path)?.let { m -> entry.body.o()?.str("workPattern")?.let { patterns[m.groupValues[1]] = it } }
        }
    }

    private val teamMembers: Map<String?, List<JsonObject>> = staff.groupBy { it["team"].o()?.str("teamId") }
        .mapValues { (_, list) -> list.sortedBy { it.int("teamOrder") ?: 0 } }
    private fun nurses(): Map<String, DemoNurse> = staff.filter { (it["active"] as? JsonPrimitive)?.booleanOrNull != false }.associate { n ->
        val id = n.str("nurseId")!!
        val team = n["team"].o()?.str("teamId")
        id to DemoNurse(id, n.str("displayName") ?: "간호사", team, teamMembers[team]?.indexOf(n) ?: 0,
            (n["seniorEligible"] as? JsonPrimitive)?.booleanOrNull == true, patterns[id] ?: "GENERAL")
    }
    private fun nameOf(id: String) = staff.firstOrNull { it.str("nurseId") == id }?.str("displayName") ?: "간호사"

    private val carry: Map<String, Map<String, String>> = run {
        val map = mutableMapOf<String, MutableMap<String, String>>()
        for (s in read("$W/published-rosters?month=$prevMonth")?.get("slots").arr()) {
            val slot = s.o() ?: continue
            val nurseId = slot["assignment"].o()?.str("nurseId") ?: continue
            map.getOrPut(nurseId) { mutableMapOf() }[slot.str("date")!!] = slot.str("shiftKind")!!
        }
        map
    }
    private val dates = monthDates(nextMonth)
    private fun offs(): List<DemoOffRequest> = offLists[nextMonth] ?: emptyList()
    private fun dedicated(): Set<String> = dedicatedTerms.filter {
        it.str("status") != "CANCELLED" && (it.str("startMonth") ?: "") <= nextMonth && nextMonth <= (it.str("endMonth") ?: "")
    }.mapNotNull { it.str("nurseId") }.toSet()
    private fun restKey(r: DemoRestDay) = "${r.nurseId}|${r.date}"
    // The recording's OF days came from the demo seed's rotation, so they count as the demo's own too.
    private var autoRests: Set<String> = restDays.map(::restKey).toSet()
    private fun ctx(clearRest: Pair<String, String>? = null) = RuleContext(
        nurses = nurses(), maxConsecutive = maxConsecutive,
        restDays = prevRests + restDays.filter { restKey(it) !in autoRests && (it.nurseId to it.date) != clearRest },
        confirmedOff = offs().filter { it.status == "CONFIRMED" }.map { "${it.nurseId}|${it.date}" }.toSet(),
        carry = carry, covered = "$prevMonth-01" to dates.last(), openDays = dates.toSet(), absences = absences,
        supportAllowances = demoJson.decodeFromJsonElement<List<DemoSupportAllowance>>(JsonArray(allowances)),
    )
    private fun etag() = "\"roster-$rosterId-r$revision\""
    private fun policyTag() = "\"policy-$policyRevision\""

    // ---- derived views ----
    private fun staffingOf(list: List<DemoSlot>) = buildJsonObject {
        val assigned = list.count { it.assignment != null }
        put("required", list.size); put("assigned", assigned); put("unfilled", list.size - assigned)
        put("hardRuleViolations", currentViolations(ctx(), list).size)
        put("seniorUnfilled", list.count { it.seniorRequired && it.assignment == null })
    }
    private fun rosterSummary(): JsonObject = buildJsonObject {
        put("rosterId", rosterId); put("wardId", summary.str("wardId")); put("month", nextMonth)
        put("status", if (draftOpen) "DRAFT" else "PUBLISHED"); put("revision", revision); put("timeZone", timeZone)
        put("staffing", staffingOf(slots)); put("publishedAt", if (draftOpen) null else published?.at); put("needsRevalidation", false)
    }
    private fun publishedSummary(): JsonObject? = published?.let { p ->
        JsonObject(rosterSummary() + mapOf("status" to JsonPrimitive("PUBLISHED"), "revision" to JsonPrimitive(p.revision),
            "publishedAt" to JsonPrimitive(p.at), "staffing" to staffingOf(p.slots)))
    }
    private fun rosterBody() = JsonObject(rosterSummary() + ("slots" to enc(slots)))
    private fun unfilledItem(s: DemoSlot, senior: Boolean) = buildJsonObject {
        put("slotId", s.slotId); put("date", s.date); put("shiftTypeId", s.shiftTypeId); put("shiftCode", s.shiftCode); put("teamId", s.teamId)
        put("reason", if (senior) "SENIOR_UNFILLED" else "UNFILLED_SLOT")
        put("message", if (senior) "선임 자격자가 배치되지 않은 선임 필수 칸입니다." else "배치된 간호사가 없는 근무 칸입니다.")
    }
    private fun minutesOf(code: String) = shiftTypes.firstOrNull { it.str("code") == code }?.int("targetCreditMinutes") ?: 480
    private fun hourTarget(): Int = read("$R/hour-diagnostics")?.get("target").o()?.int("generalTargetMinutes") ?: 10080

    private class Hours(val nurseId: String, val name: String, val pattern: String, val shiftCount: Int, val actual: Int, val sof: Int,
                        val leaveDays: Int, val halfDays: Int, val absenceCredit: Int, val credit: Int, val target: Int)
    private fun hours(): List<Hours> {
        val target = hourTarget()
        val nightTarget = read("$W/target-hour-policy")?.int("nightDedicatedTargetMinutes")
        val ded = dedicated()
        return nurses().values.map { n ->
            val mine = slots.filter { it.assignment?.nurseId == n.nurseId }
            val actual = mine.sumOf { minutesOf(it.shiftCode) }
            val sof = restDays.count { it.nurseId == n.nurseId && it.kind == "SOF" }
            val own = absences.filter { it.nurseId == n.nurseId }
            val leave = own.filter { it.kind == "APPROVED_LEAVE" }.sumOf {
                maxOf(1L, java.time.Duration.between(Instant.parse(it.startsAt), Instant.parse(it.endsAt)).toHours().let { h -> (h + 12) / 24 }).toInt()
            }
            val half = own.count { it.kind == "APPROVED_HALF_DAY" }
            val absenceCredit = sof * 480 + leave * 480 + half * 240
            Hours(n.nurseId, n.displayName, n.pattern, mine.size, actual, sof, leave, half, absenceCredit, actual + absenceCredit,
                if (n.nurseId in ded) nightTarget ?: target else target)
        }
    }
    private fun confirmationCheck(): JsonObject {
        val blocking = currentViolations(ctx(), slots).flatMap { it.second }
        val general = slots.filter { it.assignment == null && !it.seniorRequired }.map { unfilledItem(it, false) }
        val senior = slots.filter { it.assignment == null && it.seniorRequired }.map { unfilledItem(it, true) }
        val short = hours().filter { it.credit < it.target }.map { h ->
            buildJsonObject {
                put("nurseId", h.nurseId); put("displayName", h.name); put("targetMinutes", h.target); put("creditMinutes", h.credit)
                put("shortfallMinutes", h.target - h.credit); put("reason", "BELOW_MONTHLY_TARGET")
                put("message", "배치된 근무와 인정 부재를 합해도 월 목표시간에 못 미칩니다.")
            }
        }
        return buildJsonObject {
            put("rosterId", rosterId); put("status", if (draftOpen) "DRAFT" else "PUBLISHED"); put("revision", revision)
            put("confirmable", blocking.isEmpty() && draftOpen); put("blockingViolations", enc(blocking))
            putJsonObject("generalUnfilled") { put("count", general.size); put("items", JsonArray(general)) }
            putJsonObject("seniorUnfilled") { put("count", senior.size); put("items", JsonArray(senior)) }
            putJsonObject("hourShortfalls") {
                put("count", short.size); put("totalShortfallMinutes", short.sumOf { it.int("shortfallMinutes") ?: 0 }); put("items", JsonArray(short))
            }
        }
    }
    private fun changes() = buildJsonObject {
        put("rosterId", rosterId); put("revision", revision); put("baseRevision", published?.revision)
        put("changedDates", JsonArray(emptyList())); put("affectedNurses", JsonArray(emptyList())); put("changes", JsonArray(emptyList()))
        put("affectedAssignments", JsonArray(currentViolations(ctx(), slots).map { (slot, violations) ->
            buildJsonObject {
                put("slotId", slot.slotId); put("date", slot.date); put("shiftCode", slot.shiftCode)
                put("nurseId", slot.assignment!!.nurseId); put("displayName", slot.assignment!!.displayName); put("violations", enc(violations))
            }
        }))
    }
    private fun hourBody() = JsonObject((read("$R/hour-diagnostics") ?: JsonObject(emptyMap())) + mapOf(
        "revision" to JsonPrimitive(revision), "status" to JsonPrimitive(if (draftOpen) "DRAFT" else "PUBLISHED"),
        "items" to JsonArray(hours().map { h ->
            val shortfall = maxOf(0, h.target - h.credit); val over = maxOf(0, h.credit - h.target)
            buildJsonObject {
                put("nurseId", h.nurseId); put("displayName", h.name); put("workPattern", h.pattern); put("rosterable", true)
                put("shiftCount", h.shiftCount); put("actualMinutes", h.actual); put("shiftCreditMinutes", h.actual)
                put("leaveDays", h.leaveDays); put("halfDays", h.halfDays); put("sofDays", h.sof); put("absenceCreditMinutes", h.absenceCredit)
                put("creditMinutes", h.credit); put("targetMinutes", h.target); put("remainingMinutes", h.credit - h.target)
                put("shortfallMinutes", shortfall); put("overtimeMinutes", over)
                put("status", if (shortfall > 0) "SHORTFALL" else if (over > 0) "OVER" else "MET"); put("carriedInShifts", 0); put("carriedOutShifts", 0)
            }
        }),
    ))
    private fun precheck(): JsonObject {
        val body = read("$R/generation-precheck") ?: return JsonObject(emptyMap())
        val pending = offs().count { it.status == "SUBMITTED" }
        val items = body["items"].arr().mapNotNull { it.o() }.map { item ->
            when (item.str("key")) {
                "WORK_RULES" -> JsonObject(item + mapOf("status" to JsonPrimitive("COMPLETE"), "message" to JsonPrimitive("최대 연속 근무 ${maxConsecutive}일")))
                "PENDING_OFF_REQUESTS" -> JsonObject(item + mapOf(
                    "status" to JsonPrimitive(if (pending > 0) "WARNING" else "COMPLETE"),
                    "message" to JsonPrimitive(if (pending > 0) "확정하지 않은 희망 오프 ${pending}건은 선호로만 반영됩니다." else "확정하지 않은 희망 오프가 없습니다.")))
                else -> item
            }
        }
        return JsonObject(body + mapOf("revision" to JsonPrimitive(revision), "items" to JsonArray(items)))
    }
    private fun restDayBody() = buildJsonObject { put("items", enc(restDays.sortedBy { it.date })) }

    // ---- published views ----
    /** Ward table rows like the server: by team order (no team last), then the admin's order in the team, then name. */
    private fun members(shown: Set<String>): JsonArray = JsonArray(staff
        .filter { (it["active"] as? JsonPrimitive)?.booleanOrNull != false || it.str("nurseId") in shown }
        .sortedWith(compareBy<JsonObject>({ if (it["team"].o() == null) 1 else 0 }, { it["team"].o()?.int("sortOrder") ?: 0 },
            { if (it.int("teamOrder") == null) 1 else 0 }, { it.int("teamOrder") ?: 0 }, { it.str("displayName") ?: "" }))
        .map { n -> buildJsonObject {
            put("nurseId", n.str("nurseId")); put("displayName", n.str("displayName"))
            put("teamId", n["team"].o()?.str("teamId")); put("teamName", n["team"].o()?.str("name"))
        } })
    /** The published copy's approved leave by ward-local date; a VY wins over a half-day on the same date. */
    private fun publishedLeave(p: Version): List<Triple<String, String, String>> {
        val zone = java.time.ZoneId.of(timeZone)
        val days = linkedMapOf<Pair<String, String>, String>()
        for (a in p.absences) for (date in dates) {
            val start = LocalDate.parse(date).atStartOfDay(zone).toInstant()
            if (java.time.Instant.parse(a.startsAt) < start.plusSeconds(86_400) && java.time.Instant.parse(a.endsAt) > start) {
                val key = a.nurseId to date
                if (days[key] != "APPROVED_LEAVE") days[key] = a.kind
            }
        }
        return days.map { (k, kind) -> Triple(k.first, k.second, kind) }.sortedBy { it.second }
    }
    /** Other nurses' absences stay private: a nurse's ward view carries only their own leave. */
    private fun publishedBody(asAdmin: Boolean) = published?.let { p ->
        buildJsonObject {
            put("wardId", summary.str("wardId")); put("month", nextMonth); put("revision", p.revision); put("timeZone", timeZone)
            put("staffing", staffingOf(p.slots)); put("slots", enc(p.slots))
            // Stated rest days (OF, SOF); a nurse-day with neither a shift nor one of these is unassigned.
            put("restDays", JsonArray(p.restDays.sortedBy { it.date }.map { r ->
                buildJsonObject { put("nurseId", r.nurseId); put("displayName", nameOf(r.nurseId)); put("date", r.date); put("kind", r.kind) }
            }))
            put("members", members(p.slots.mapNotNull { it.assignment?.nurseId }.toSet() + p.restDays.map { it.nurseId }))
            put("leaveDays", JsonArray(publishedLeave(p).filter { asAdmin || it.first == myNurseId }.map { (nurse, date, kind) ->
                buildJsonObject { put("nurseId", nurse); put("displayName", nameOf(nurse)); put("date", date); put("kind", kind) }
            }))
        }
    }
    private fun mine() = published?.let { p ->
        buildJsonObject {
            put("wardId", summary.str("wardId")); put("month", nextMonth); put("revision", p.revision); put("timeZone", timeZone)
            put("assignments", JsonArray(p.slots.filter { it.assignment?.nurseId == myNurseId }.map { s ->
                buildJsonObject { put("date", s.date); put("shiftType", s.shiftCode); put("startsAt", s.startAt); put("endsAt", s.endAt) }
            }))
            put("restDays", JsonArray(p.restDays.filter { it.nurseId == myNurseId }.sortedBy { it.date }.map { r ->
                buildJsonObject { put("date", r.date); put("kind", r.kind) }
            }))
            put("leaveDays", JsonArray(publishedLeave(p).filter { it.first == myNurseId }.map { (_, date, kind) ->
                buildJsonObject { put("date", date); put("kind", kind) }
            }))
        }
    }
    /** Nurse-by-date differences between the version in force and the one before it. */
    private fun publishedChanges(mineOnly: Boolean): JsonObject {
        val current = published!!
        val previous = versions.getOrNull(versions.indexOf(current) - 1)
        val before = previous?.slots?.let(::byNurseDate) ?: emptyMap()
        val after = byNurseDate(current.slots)
        val keys = (before.keys + after.keys).filter { before[it] != after[it] }
            .filter { !mineOnly || it.first == myNurseId }.sortedBy { it.second }
        return buildJsonObject {
            put("wardId", summary.str("wardId")); put("month", nextMonth); put("timeZone", timeZone)
            put("revision", current.revision); put("previousRevision", previous?.revision)
            if (!mineOnly) put("changedDates", JsonArray(keys.map { it.second }.distinct().map(::JsonPrimitive)))
            put("changes", JsonArray(if (previous == null) emptyList() else keys.map { (nurseId, date) ->
                buildJsonObject {
                    put("date", date)
                    if (!mineOnly) { put("nurseId", nurseId); put("displayName", nameOf(nurseId)) }
                    put("before", before[nurseId to date]); put("after", after[nurseId to date])
                }
            }))
        }
    }
    private fun byNurseDate(list: List<DemoSlot>) = list.mapNotNull { s -> s.assignment?.let { (it.nurseId to s.date) to s.shiftCode } }.toMap()

    // ---- writes ----
    private fun assign(slotId: String, input: JsonObject): DemoReply {
        if (!draftOpen) return fail(409, "NOT_DRAFT")
        val slot = slots.firstOrNull { it.slotId == slotId } ?: return fail(404, "SLOT_NOT_FOUND")
        val nurseId = input.str("nurseId") ?: ""
        if (nurseId !in nurses()) return fail(404, "NURSE_NOT_FOUND")
        // A move (the grid's cell edit) releases the nurse's other slot in the same step; a refused move keeps it.
        val from = input.str("moveFromSlotId")?.let { id -> slots.firstOrNull { it.slotId == id && it.assignment?.nurseId == nurseId } ?: return fail(404, "SLOT_NOT_FOUND") }
        val held = from?.assignment
        if (from != null) { from.assignment = null; from.status = "UNFILLED" }
        val clearRest = input["clearRestDay"]?.jsonPrimitive?.booleanOrNull == true
        val violations = validate(ctx(if (clearRest) nurseId to slot.date else null), slot, nurseId, workMap(slots, slot.slotId))
        if (violations.isNotEmpty()) {
            if (from != null) { from.assignment = held; from.status = "FILLED" }
            return fail(422, "RULE_VIOLATION", mapOf("ruleViolations" to enc(violations)))
        }
        restDays.removeAll { it.nurseId == nurseId && it.date == slot.date && (clearRest || restKey(it) in autoRests) }
        slot.assignment = DemoAssignment(nurseId, nameOf(nurseId), (input["locked"] as? JsonPrimitive)?.booleanOrNull == true)
        slot.status = "FILLED"
        revision++
        return ok(rosterBody(), etag())
    }
    /** Whether an approved leave touches [date] in the ward's zone; a half day still leaves room for a shift. */
    private fun leaveOn(nurseId: String, date: String): Boolean {
        val start = java.time.LocalDate.parse(date).atStartOfDay(java.time.ZoneId.of(timeZone)).toInstant()
        val end = start.plus(java.time.Duration.ofDays(1))
        return absences.any { it.nurseId == nurseId && it.kind == "APPROVED_LEAVE" && java.time.Instant.parse(it.startsAt) < end && java.time.Instant.parse(it.endsAt) > start }
    }
    /** Like the server, automatic placement states an OF on every day a nurse has no shift, rest day or approved leave. */
    private fun fillOff(list: List<DemoSlot>, rests: List<DemoRestDay>): List<DemoRestDay> = nurses().keys.flatMap { nurseId ->
        dates.filter { date -> list.none { it.date == date && it.assignment?.nurseId == nurseId } && rests.none { it.nurseId == nurseId && it.date == date } && !leaveOn(nurseId, date) }
            .map { DemoRestDay(nurseId, it, "OF", suggested = true) }
    }
    private fun startJob(input: JsonObject): DemoReply {
        if (!draftOpen) return fail(409, "NOT_DRAFT")
        val source = revision
        val result = generate(GenerateInput(
            month = nextMonth, slots = slots, ctx = ctx(), preserveLocked = (input["preserveLockedAssignments"] as? JsonPrimitive)?.booleanOrNull != false,
            submittedOff = offs().filter { it.status == "SUBMITTED" }.map { "${it.nurseId}|${it.date}" }.toSet(),
            dedicated = dedicated(), sofThreshold = nightPolicy.int("sofNightThreshold") ?: 6, sofDays = nightPolicy.int("sofDays") ?: 1,
        ))
        slots = result.slots.toMutableList()
        val kept = restDays.filter { restKey(it) !in autoRests }
        val placed = kept + result.restDays.filter { r -> kept.none { restKey(it) == restKey(r) } }
        restDays = (placed + fillOff(slots, placed)).toMutableList()
        autoRests = restDays.filter { it !in kept }.map(::restKey).toSet()
        revision++
        val unfilled = slots.filter { it.assignment == null }
        job = buildJsonObject {
            put("jobId", uuid()); put("rosterId", rosterId); put("status", if (unfilled.isEmpty()) "COMPLETED" else "PARTIAL")
            put("sourceRosterRevision", source); put("createdAt", now()); put("progressPercent", 100); put("resultRosterRevision", revision)
            put("staffing", staffingOf(slots)); put("finishedAt", now())
            put("diagnostics", JsonArray(unfilled.take(20).map { x ->
                buildJsonObject {
                    put("code", if (x.seniorRequired) "SENIOR_UNFILLED" else "UNFILLED_SLOT"); put("severity", "SOFT")
                    put("message", if (x.seniorRequired) "선임 필수 칸이 비어 있습니다." else "현재 배치 순서와 필수 규칙으로 채우지 못한 칸입니다.")
                    put("affectedDate", x.date)
                }
            }))
        }
        jobPolls = 0
        return DemoReply(202, running(job!!, 10))
    }
    private fun running(job: JsonObject, percent: Int) = JsonObject(job.filterKeys { it !in setOf("staffing", "diagnostics", "finishedAt", "resultRosterRevision") } +
        mapOf("status" to JsonPrimitive("RUNNING"), "progressPercent" to JsonPrimitive(percent)))
    private fun confirm(): DemoReply {
        if (!draftOpen) return fail(409, "NOT_DRAFT")
        val blocking = currentViolations(ctx(), slots)
        if (blocking.isNotEmpty()) return fail(422, "RULE_VIOLATION", mapOf("ruleViolations" to enc(blocking.flatMap { it.second })))
        val version = Version(now(), revision, slots.map { it.copy(assignment = it.assignment?.copy()) }, restDays.toList(), absences.toList())
        published = version
        versions += version
        draftOpen = false
        return ok(rosterSummary(), etag())
    }
    private fun openRevision(): DemoReply {
        if (draftOpen) return fail(409, "DRAFT_EXISTS")
        draftOpen = true
        revision = versions.maxOf { it.revision } + 1
        job = null
        return DemoReply(201, rosterBody(), etag())
    }
    private fun discard(): DemoReply {
        val p = published
        if (!draftOpen || p == null) return fail(409, "NOT_DRAFT")
        draftOpen = false
        slots = p.slots.map { it.copy(assignment = it.assignment?.copy()) }.toMutableList()
        restDays = p.restDays.toMutableList(); autoRests = restDays.filter { it.suggested }.map(::restKey).toSet()
        revision = p.revision
        job = null
        return DemoReply(204, null)
    }
    /** Android's 필요 인원 저장: the full list of (date, team, shift) counts for the month. */
    private fun saveRequirements(input: JsonObject): DemoReply {
        if (!draftOpen) return fail(409, "NOT_DRAFT")
        val items = input["items"].arr().mapNotNull { it.o() }
        val built = mutableListOf<DemoSlot>()
        for (item in items) {
            val date = item.str("date") ?: continue
            val typeId = item.str("shiftTypeId") ?: continue
            val teamId = item.str("teamId")
            val want = item.int("requiredCount") ?: 0
            val existing = slots.filter { it.date == date && it.teamId == teamId && it.shiftTypeId == typeId }
                .sortedWith(compareByDescending<DemoSlot> { it.assignment != null }.thenByDescending { it.seniorRequired })
            val kept = existing.take(want).toMutableList()
            if (existing.drop(want).any { it.assignment != null }) return fail(409, "ASSIGNMENTS_EXIST")
            val type = shiftTypes.firstOrNull { it.str("shiftTypeId") == typeId } ?: continue
            while (kept.size < want) kept += newSlot(date, type, teamId, kept.none { it.seniorRequired } && teamId != null)
            built += kept
        }
        slots = built
        revision++
        return ok(rosterBody(), etag())
    }
    private var template: JsonObject = read("$W/demand-template") ?: buildJsonObject { put("revision", 0); put("rows", JsonArray(emptyList())) }
    private var plan: JsonObject? = null
    /** The month's plan: the one saved in this demo, else the recorded one, else the draft's slots as usual counts plus exceptions. */
    private fun planBody(): JsonObject {
        plan?.let { return it }
        val recorded = read("$R/demand-plan")
        if (recorded != null && recorded["rows"].arr().isNotEmpty()) return recorded
        return planFromSlots()
    }
    private fun planFromSlots(): JsonObject {
        val groups = linkedMapOf<Pair<String?, String>, MutableMap<String, Int>>()
        for (s in slots) groups.getOrPut(s.teamId to s.shiftTypeId) { linkedMapOf() }.merge(s.date, 1, Int::plus)
        val rows = mutableListOf<JsonObject>(); val overrides = mutableListOf<JsonObject>()
        for ((key, byDate) in groups) {
            val usual = byDate.values.groupingBy { it }.eachCount().maxBy { it.value }.key
            rows += buildJsonObject { put("teamId", key.first); put("shiftTypeId", key.second); put("requiredCount", usual); put("offdayCount", null as String?) }
            for ((date, n) in byDate) if (n != usual) overrides += buildJsonObject { put("date", date); put("teamId", key.first); put("shiftTypeId", key.second); put("requiredCount", n) }
        }
        return buildJsonObject { put("rows", JsonArray(rows)); put("overrides", JsonArray(overrides)) }
    }
    /** 팀별 기본 인원 적용: rebuilds the month's slots from usual counts, weekend counts and exceptions; dropped filled slots must be released. */
    private fun savePlan(input: JsonObject): DemoReply {
        if (!draftOpen) return fail(409, "NOT_DRAFT")
        val next = input["plan"].o() ?: return fail(400, "INVALID_REQUEST")
        val release = input["releaseSlotIds"].arr().mapNotNull { (it as? JsonPrimitive)?.content }.toSet()
        val rows = next["rows"].arr().mapNotNull { it.o() }
        val overrides = next["overrides"].arr().mapNotNull { it.o() }
        val weekend = dates.filter { LocalDate.parse(it).dayOfWeek.value >= 6 }.toSet()
        val built = mutableListOf<DemoSlot>()
        for (date in dates) for (row in rows) {
            val teamId = row.str("teamId"); val typeId = row.str("shiftTypeId") ?: continue
            val override = overrides.firstOrNull { it.str("date") == date && it.str("teamId") == teamId && it.str("shiftTypeId") == typeId }
            val want = override?.int("requiredCount") ?: if (date in weekend) row.int("offdayCount") ?: row.int("requiredCount") ?: 0 else row.int("requiredCount") ?: 0
            val existing = slots.filter { it.date == date && it.teamId == teamId && it.shiftTypeId == typeId }
                .sortedWith(compareByDescending<DemoSlot> { it.assignment != null }.thenByDescending { it.seniorRequired })
            val kept = existing.take(want).toMutableList()
            if (existing.drop(want).any { it.assignment != null && (it.slotId !in release || it.assignment?.locked == true) }) return fail(409, "ASSIGNMENTS_EXIST")
            val type = shiftTypes.firstOrNull { it.str("shiftTypeId") == typeId } ?: continue
            while (kept.size < want) kept += newSlot(date, type, teamId, kept.none { it.seniorRequired } && kept.isEmpty())
            built += kept
        }
        slots = built
        plan = next
        revision++
        return ok(rosterBody(), etag())
    }
    private fun newSlot(date: String, type: JsonObject, teamId: String?, senior: Boolean): DemoSlot {
        val start = LocalDate.parse(date).atTime(java.time.LocalTime.parse(type.str("startTime") ?: "07:00")).atZone(java.time.ZoneId.of(timeZone)).toInstant()
        val end = start.plusSeconds(60L * (type.int("durationMinutes") ?: 480))
        return DemoSlot(uuid(), date, type.str("shiftTypeId")!!, type.str("code") ?: "?", type.str("kind") ?: "OTHER",
            start.toString(), end.toString(), "UNFILLED", null, teamId, senior)
    }

    private fun deadline(month: String): String {
        val day = offPolicy.int("deadlineDay") ?: 15
        val prev = YearMonth.parse(month).minusMonths(1)
        return prev.atDay(minOf(day, prev.lengthOfMonth())).atTime(23, 59, 59).atZone(java.time.ZoneId.of(timeZone)).toInstant().toString()
    }
    private fun offList(role: DemoRole, month: String): JsonObject? {
        val list = offLists[month] ?: return null
        val items = if (role == DemoRole.NURSE) list.filter { it.nurseId == myNurseId } else list
        return buildJsonObject { put("items", enc(items)); put("deadline", deadline(month)); put("monthlyLimit", offPolicy.int("monthlyLimit") ?: 4) }
    }
    private fun submitOff(role: DemoRole, input: JsonObject): DemoReply {
        val date = input.str("date") ?: ""
        val nurseId = if (role == DemoRole.NURSE) myNurseId else input.str("nurseId")
        if (nurseId.isNullOrBlank() || !Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(date)) return fail(400, "INVALID_REQUEST")
        val note = input.str("note")?.trim()?.ifEmpty { null }
        if (note != null && !com.nurseflow.app.core.network.offNoteValid(note)) return fail(400, "INVALID_REQUEST")
        val month = date.take(7)
        val list = offLists.getOrPut(month) { mutableListOf() }
        val active = list.filter { it.nurseId == nurseId && (it.status == "SUBMITTED" || it.status == "CONFIRMED") }
        if (active.any { it.date == date }) return fail(409, "OFF_REQUEST_DUPLICATE")
        if (role == DemoRole.NURSE && active.size >= (offPolicy.int("monthlyLimit") ?: 4)) return fail(409, "OFF_REQUEST_LIMIT_REACHED")
        val request = DemoOffRequest(uuid(), nurseId, date, "SUBMITTED", if (role == DemoRole.NURSE) "NURSE" else "ADMIN", now(), null,
            Instant.now() > Instant.parse(deadline(month)), note)
        list += request
        return ok(enc(request))
    }
    private fun decideOff(role: DemoRole, requestId: String, action: String): DemoReply {
        for (list in offLists.values) {
            val request = list.firstOrNull { it.requestId == requestId } ?: continue
            if (role == DemoRole.NURSE && (request.nurseId != myNurseId || action != "withdraw")) return fail(403, "WARD_ADMIN_REQUIRED")
            if (action == "withdraw" && !(request.status == "SUBMITTED" || (role == DemoRole.ADMIN && request.status == "CONFIRMED"))) return fail(409, "OFF_REQUEST_STATE_CONFLICT")
            if (action != "withdraw" && request.status != "SUBMITTED") return fail(409, "OFF_REQUEST_STATE_CONFLICT")
            request.status = when (action) { "confirm" -> "CONFIRMED"; "reject" -> "REJECTED"; else -> "WITHDRAWN" }
            request.decidedAt = now()
            return ok(enc(request))
        }
        return fail(404, "OFF_REQUEST_NOT_FOUND")
    }
    private fun withRevision(body: JsonObject) = JsonObject(body + ("policyRevision" to JsonPrimitive(policyRevision)))

    /** Answers [method] [path] (with its query, without /api/v1) for [role], or null to fall back to the recording. */
    fun handle(role: DemoRole, method: String, path: String, query: Map<String, String>, input: JsonObject): DemoReply? {
        val isAdmin = role == DemoRole.ADMIN
        val month = query["month"]
        if (method == "GET") {
            when {
                path == "$W/rosters" && month == nextMonth && isAdmin ->
                    return ok(buildJsonObject { put("items", JsonArray(if (draftOpen) listOfNotNull(rosterSummary(), publishedSummary()) else listOfNotNull(publishedSummary()))) })
                path == R && isAdmin -> return ok(rosterBody(), etag())
                path == "$R/confirmation-check" && isAdmin -> return ok(confirmationCheck())
                path == "$R/changes" && isAdmin -> return ok(changes())
                path == "$R/rest-days" && isAdmin -> return ok(restDayBody(), etag())
                path == "$R/demand-plan" && isAdmin -> return ok(planBody())
                path == "$W/demand-template" && isAdmin -> return ok(template)
                path == "$R/hour-diagnostics" && isAdmin -> return ok(hourBody())
                path == "$R/generation-precheck" && isAdmin -> return ok(precheck())
                path == "$R/absences" && isAdmin -> return ok(buildJsonObject { put("items", enc(absences)) }, etag())
                job != null && path == "/generation-jobs/${job!!.str("jobId")}" -> {
                    jobPolls++
                    return ok(if (jobPolls < 2) running(job!!, 60) else job)
                }
                path == "$W/off-requests" && month != null -> offList(role, month)?.let { return ok(it) }
                path == "$W/off-requests/policy" && isAdmin -> return ok(withRevision(offPolicy), policyTag())
                path == "$W/night-policy" && isAdmin -> return ok(withRevision(nightPolicy), policyTag())
                path == "$W/night-dedicated-terms" && isAdmin -> return ok(buildJsonObject {
                    put("items", JsonArray(dedicatedTerms.filter { query["includeCancelled"] == "true" || it.str("status") != "CANCELLED" }))
                })
                path == "$W/support-allowances" && isAdmin -> return ok(buildJsonObject { put("items", JsonArray(allowances.filter { it.str("status") == "ACTIVE" })) })
                path == "$W/consecutive-work-policy" && isAdmin ->
                    return ok(buildJsonObject { put("maxConsecutiveWorkDays", maxConsecutive); put("policyRevision", policyRevision) }, policyTag())
                patternOf(path) != null && isAdmin -> return ok(buildJsonObject { put("workPattern", patterns[patternOf(path)] ?: "GENERAL") })
            }
            if (month == nextMonth) {
                val p = published
                if (p == null) {
                    // History of a month never published is empty; the other published views stay the recorded 404.
                    return null
                }
                when (path) {
                    "$W/published-rosters" -> return ok(publishedBody(isAdmin))
                    "$W/published-rosters/history" -> return ok(buildJsonObject {
                        put("wardId", summary.str("wardId")); put("month", nextMonth)
                        put("items", JsonArray(versions.reversed().map { v ->
                            buildJsonObject { put("revision", v.revision); put("publishedAt", v.at); put("current", v === p) }
                        }))
                    })
                    "$W/published-rosters/changes" -> return ok(publishedChanges(mineOnly = false))
                    "$W/published-rosters/mine" -> if (role == DemoRole.NURSE && myNurseId != null) return ok(mine())
                    "$W/published-rosters/mine/changes" -> if (role == DemoRole.NURSE) return ok(publishedChanges(mineOnly = true))
                }
            }
            return null
        }

        // Writes. Nurses may only file and withdraw their own preferred days off.
        if (path == "$W/off-requests" && method == "POST") return submitOff(role, input)
        Regex("^${Regex.escape(W)}/off-requests/([^/]+)/(confirm|reject|withdraw)$").find(path)?.let { m ->
            if (method == "POST") return decideOff(role, m.groupValues[1], m.groupValues[2])
        }
        if (!isAdmin) return null
        if (path == "$W/rosters" && method == "POST" && input.str("month") == nextMonth) return openRevision()
        if (path == R && method == "DELETE") return discard()
        if (path == "$R/generation-jobs" && method == "POST") return startJob(input)
        if (path.startsWith("/generation-jobs/") && path.endsWith("/cancel") && method == "POST") return fail(409, "GENERATION_NOT_CANCELLABLE")
        if (path == "$R/assignments/validate" && method == "POST") {
            val slot = slots.firstOrNull { it.slotId == input.str("slotId") } ?: return fail(404, "SLOT_NOT_FOUND")
            val nurseId = input.str("nurseId") ?: ""
            val hardViolations = validate(ctx(), slot, nurseId, workMap(slots, slot.slotId))
            val soft = if (offs().any { it.nurseId == nurseId && it.date == slot.date && it.status == "SUBMITTED" })
                listOf(DemoDiagnostic("OFF_REQUEST_SUBMITTED", "SOFT", "이 날짜에 희망 오프를 신청했어요(아직 확정 전).", slot.date)) else emptyList()
            return ok(buildJsonObject {
                put("allowed", hardViolations.isEmpty()); put("hardViolations", enc(hardViolations)); put("softWarnings", enc(soft)); put("rosterRevision", revision)
            })
        }
        Regex("^${Regex.escape(R)}/slots/([^/]+)/assignment$").find(path)?.let { m ->
            if (method == "PUT") return assign(m.groupValues[1], input)
            if (method == "DELETE") {
                if (!draftOpen) return fail(409, "NOT_DRAFT")
                val slot = slots.firstOrNull { it.slotId == m.groupValues[1] } ?: return fail(404, "SLOT_NOT_FOUND")
                slot.assignment = null; slot.status = "UNFILLED"; revision++
                return DemoReply(204, null, etag())
            }
        }
        if (path == "$R/confirm" && method == "POST") return confirm()
        if (path == "$R/requirements" && method == "PUT") return saveRequirements(input)
        if (path == "$R/demand-plan" && method == "PUT") return savePlan(input)
        if (path == "$W/demand-template" && method == "PUT") {
            template = buildJsonObject { put("revision", (template.int("revision") ?: 0) + 1); put("rows", input["rows"] ?: JsonArray(emptyList())) }
            return ok(template)
        }
        Regex("^${Regex.escape(R)}/absences(?:/([^/]+))?$").find(path)?.let { m ->
            if (!draftOpen) return fail(409, "NOT_DRAFT")
            val id = m.groupValues[1].ifEmpty { null }
            if (method == "DELETE" && id != null) {
                if (!absences.removeAll { it.absenceId == id }) return fail(404, "NOT_FOUND")
                revision++
                return DemoReply(204, null, etag())
            }
            if ((method == "POST" && id == null) || (method == "PUT" && id != null)) {
                val value = DemoAbsence(id ?: uuid(), input.str("nurseId") ?: "", if (input.str("kind") == "APPROVED_HALF_DAY") "APPROVED_HALF_DAY" else "APPROVED_LEAVE",
                    input.str("startsAt") ?: "", input.str("endsAt") ?: "")
                if (runCatching { Instant.parse(value.startsAt) < Instant.parse(value.endsAt) }.getOrDefault(false).not()) return fail(400, "INVALID_REQUEST")
                absences.removeAll { it.absenceId == value.absenceId }
                absences += value
                revision++
                return DemoReply(if (method == "POST") 201 else 200, enc(value), etag())
            }
        }
        if (path == "$R/rest-days/fill-off" && method == "POST") {
            if (!draftOpen) return fail(409, "NOT_DRAFT")
            val added = fillOff(slots, restDays)
            if (added.isNotEmpty()) { restDays += added; autoRests = autoRests + added.map(::restKey); revision++ }
            return ok(restDayBody(), etag())
        }
        if (path == "$R/rest-days" && method == "PUT") {
            // Like the server, an item saved unchanged keeps its suggested mark; anything else is the admin's own.
            val next = demoJson.decodeFromJsonElement<List<DemoRestDay>>(input["items"] ?: JsonArray(emptyList()))
                .filter { it.date.startsWith(nextMonth) }.map { it.copy(suggested = restKey(it) in autoRests) }
            val ids = input["unassignSlotIds"].arr().map { it.jsonPrimitive.content }
            if (ids.size > 10_000 || ids.distinct().size != ids.size) return fail(400, "INVALID_REST_DAYS")
            val released = ids.map { id -> slots.firstOrNull { it.slotId == id } ?: return fail(404, "SLOT_NOT_FOUND") }
            if (released.any { s -> s.assignment == null || next.none { it.nurseId == s.assignment?.nurseId && it.date == s.date } }) return fail(400, "INVALID_REST_DAYS")
            if (next.any { r -> leaveOn(r.nurseId, r.date) || slots.any { it.slotId !in ids && it.date == r.date && it.assignment?.nurseId == r.nurseId } }) return fail(409, "REST_DAY_CONFLICT")
            released.forEach { it.assignment = null; it.status = "UNFILLED" }
            restDays = next.toMutableList()
            autoRests = restDays.filter { it.suggested }.map(::restKey).toSet()
            revision++
            return ok(restDayBody(), etag())
        }
        if (path == "$W/night-policy" && method == "PUT") { policyRevision++; nightPolicy = JsonObject(nightPolicy + input); return ok(withRevision(nightPolicy), policyTag()) }
        if (path == "$W/consecutive-work-policy" && method == "PUT") {
            val value = input.int("maxConsecutiveWorkDays") ?: return fail(400, "INVALID_REQUEST")
            if (value !in 1..31) return fail(400, "INVALID_REQUEST")
            maxConsecutive = value; policyRevision++
            return ok(buildJsonObject { put("maxConsecutiveWorkDays", value); put("policyRevision", policyRevision) }, policyTag())
        }
        if (path == "$W/night-dedicated-terms" && method == "POST") return createTerm(input)
        Regex("^${Regex.escape(W)}/night-dedicated-terms/([^/]+)/end$").find(path)?.let { m -> if (method == "POST") return endTerm(m.groupValues[1], input) }
        if (path == "$W/support-allowances" && method == "POST") return createAllowance(input)
        Regex("^${Regex.escape(W)}/support-allowances/([^/]+)/revoke$").find(path)?.let { m ->
            if (method == "POST") {
                val i = allowances.indexOfFirst { it.str("allowanceId") == m.groupValues[1] }
                if (i < 0) return fail(404, "SUPPORT_ALLOWANCE_NOT_FOUND")
                allowances[i] = JsonObject(allowances[i] + mapOf("status" to JsonPrimitive("REVOKED"), "revokedAt" to JsonPrimitive(now())))
                return ok(buildJsonObject { put("allowance", allowances[i]); put("flaggedDraftCount", 0) })
            }
        }
        if (path == "$W/off-requests/policy" && method == "PUT") { policyRevision++; offPolicy = JsonObject(offPolicy + input); return ok(withRevision(offPolicy), policyTag()) }
        patternOf(path)?.let { id ->
            if (method == "PUT") {
                val value = input.str("workPattern")
                if (value !in setOf("GENERAL", "DAY_EVENING_ONLY", "NIGHT_ONLY")) return fail(400, "INVALID_REQUEST")
                patterns[id] = value!!
                return ok(buildJsonObject { put("workPattern", value) })
            }
        }
        return null
    }

    private fun months(from: String, to: String) = java.time.temporal.ChronoUnit.MONTHS.between(java.time.YearMonth.parse(from), java.time.YearMonth.parse(to)) + 1
    private fun createTerm(input: JsonObject): DemoReply {
        val nurseId = input.str("nurseId") ?: return fail(400, "INVALID_REQUEST")
        val start = input.str("startMonth")?.takeIf { Regex("^\\d{4}-\\d{2}$").matches(it) } ?: return fail(400, "INVALID_NIGHT_DEDICATED_TERM")
        val end = input.str("endMonth") ?: java.time.YearMonth.parse(start).plusMonths((nightPolicy.int("dedicatedRotationMonths") ?: 1) - 1L).toString()
        if (!Regex("^\\d{4}-\\d{2}$").matches(end) || months(start, end) !in 1..12) return fail(400, "INVALID_NIGHT_DEDICATED_TERM")
        if (nurses()[nurseId] == null) return fail(404, "NURSE_NOT_FOUND")
        val live = dedicatedTerms.filter { it.str("nurseId") == nurseId && it.str("status") != "CANCELLED" }
        live.firstOrNull { it.str("startMonth") == start && it.str("plannedEndMonth") == end }?.let { return ok(it) }
        if (live.any { (it.str("startMonth") ?: "") <= end && start <= (it.str("endMonth") ?: "") }) return fail(409, "NIGHT_DEDICATED_TERM_OVERLAP")
        val term = buildJsonObject {
            put("termId", uuid()); put("nurseId", nurseId); put("startMonth", start); put("plannedEndMonth", end); put("endMonth", end)
            put("status", "ACTIVE"); put("createdAt", now()); put("endedAt", JsonNull)
        }
        dedicatedTerms += term
        return ok(term)
    }
    private fun endTerm(termId: String, input: JsonObject): DemoReply {
        val i = dedicatedTerms.indexOfFirst { it.str("termId") == termId }
        if (i < 0) return fail(404, "NIGHT_DEDICATED_TERM_NOT_FOUND")
        val term = dedicatedTerms[i]
        val last = input.str("lastMonth") ?: return fail(400, "INVALID_NIGHT_DEDICATED_TERM")
        val start = term.str("startMonth")!!; val end = term.str("endMonth")!!
        if (last == end) return ok(term)
        if (!Regex("^\\d{4}-\\d{2}$").matches(last) || last > end || last < java.time.YearMonth.parse(start).minusMonths(1).toString()) return fail(400, "INVALID_NIGHT_DEDICATED_TERM")
        val status = if (last < start) "CANCELLED" else "SHORTENED"
        dedicatedTerms[i] = JsonObject(term + mapOf("endMonth" to JsonPrimitive(last), "status" to JsonPrimitive(status), "endedAt" to JsonPrimitive(now())))
        return ok(dedicatedTerms[i])
    }
    private fun createAllowance(input: JsonObject): DemoReply {
        val nurse = nurses()[input.str("nurseId") ?: ""] ?: return fail(404, "NURSE_NOT_FOUND")
        val teamId = input.str("teamId") ?: return fail(400, "INVALID_SUPPORT_ALLOWANCE")
        val start = input.str("startDate") ?: ""; val end = input.str("endDate") ?: ""
        val valid = runCatching { java.time.LocalDate.parse(start) to java.time.LocalDate.parse(end) }.getOrNull()
        if (valid == null || valid.second < valid.first || java.time.temporal.ChronoUnit.DAYS.between(valid.first, valid.second) > 365 || nurse.teamId == teamId)
            return fail(400, "INVALID_SUPPORT_ALLOWANCE")
        val allowance = buildJsonObject {
            put("allowanceId", uuid()); put("nurseId", nurse.nurseId); put("teamId", teamId); put("startDate", start); put("endDate", end)
            put("shiftTypeIds", input["shiftTypeIds"] ?: JsonArray(emptyList())); put("status", "ACTIVE"); put("createdAt", now())
        }
        allowances += allowance
        return ok(allowance)
    }

    private fun patternOf(path: String): String? = Regex("^${Regex.escape(W)}/staff/([^/]+)/work-pattern$").find(path)?.groupValues?.get(1)

    companion object {
        /** Builds the world from the admin's recording, or null when the recording lacks the next-month draft. */
        fun create(recording: DemoRecording): DemoWorld? {
            val admin = recording.roles[DemoRole.ADMIN]?.responses ?: return null
            val nurse = recording.roles[DemoRole.NURSE]?.responses ?: emptyMap()
            val next = recording.nextMonth
            val listPath = admin.keys.firstOrNull { Regex("^/wards/[^/]+/rosters\\?month=").containsMatchIn(it) && it.endsWith(next) } ?: return null
            val ward = listPath.substringBefore("/rosters?")
            val summary = admin[listPath]?.body.o()?.get("items").arr().mapNotNull { it.o() }.firstOrNull { it.str("status") == "DRAFT" } ?: return null
            val draft = admin["/rosters/${summary.str("rosterId")}"]?.body.o() ?: return null
            val staff = admin["$ward/staff?includeInactive=true"]?.body.o() ?: admin["$ward/staff"]?.body.o() ?: return null
            val shifts = admin["$ward/shift-types"]?.body.o() ?: return null
            return DemoWorld(admin, nurse, next, recording.thisMonth, ward, summary, draft, staff, shifts)
        }
    }
}
