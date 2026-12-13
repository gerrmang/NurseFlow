package com.nurseflow.roster.persistence.repository

import com.nurseflow.roster.domain.model.RestDayKind
import com.nurseflow.roster.domain.model.RosterRestDay
import com.nurseflow.roster.domain.model.ShiftKind
import com.nurseflow.roster.domain.model.WorkPattern
import com.nurseflow.roster.persistence.entity.DbAbsence
import com.nurseflow.roster.persistence.entity.DbGenerationJob
import com.nurseflow.roster.persistence.entity.DbNurse
import com.nurseflow.roster.persistence.entity.DbRoster
import com.nurseflow.roster.persistence.entity.DbSlot
import com.nurseflow.roster.persistence.entity.NewSlot
import com.nurseflow.roster.persistence.entity.ShiftDefinition
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.json.JsonMapper
import java.sql.ResultSet
import java.time.Instant
import java.time.ZoneId
import java.time.YearMonth
import java.util.UUID

@Repository
class RosterJdbcRepository(
    private val jdbc: JdbcTemplate,
    private val mapper: JsonMapper,
) {
    private val strings = object : TypeReference<List<String>>() {}

    // ── Roster ──

    fun findRoster(id: UUID): DbRoster? = jdbc.query(
        "SELECT r.*,w.time_zone FROM rosters r JOIN wards w ON w.ward_id=r.ward_id WHERE r.roster_id=?",
        { rs, _ -> mapRoster(rs) }, id,
    ).firstOrNull()

    fun listRosterIds(wardId: UUID, month: String): List<UUID> = jdbc.query(
        "SELECT roster_id FROM rosters WHERE ward_id=? AND roster_month=? ORDER BY status, revision DESC",
        { rs, _ -> uuid(rs, "roster_id") }, wardId, month,
    )

    fun draftExistsForMonth(wardId: UUID, month: String): Boolean =
        (jdbc.queryForObject(
            "SELECT COUNT(*) FROM rosters WHERE ward_id=? AND roster_month=? AND status='DRAFT'",
            Int::class.java, wardId, month,
        ) ?: 0) > 0

    /**
     * A17: a revision draft names the published roster it was copied from ([baseRosterId]) and starts above its
     * revision, so the month's published revisions keep increasing.
     */
    fun insertRoster(id: UUID, wardId: UUID, month: String, revision: Int = 1, baseRosterId: UUID? = null) {
        jdbc.update(
            "INSERT INTO rosters(roster_id,ward_id,roster_month,status,active,revision,base_roster_id) VALUES(?,?,?,'DRAFT',FALSE,?,?)",
            id, wardId, month, revision, baseRosterId,
        )
    }

    /**
     * Every roster of the month ever published, the active one included, newest first. published_at is stored as
     * Instant text, which drops zero fractions and so does not sort as time: it is ordered here as an instant, and
     * a tie by the revision.
     */
    fun publishedHistory(wardId: UUID, month: String): List<DbRoster> = jdbc.query(
        """SELECT r.*,w.time_zone FROM rosters r JOIN wards w ON w.ward_id=r.ward_id
            WHERE r.ward_id=? AND r.roster_month=? AND r.status='PUBLISHED'""",
        { rs, _ -> mapRoster(rs) }, wardId, month,
    ).sortedWith(PUBLICATION_ORDER.reversed())

    /** The highest revision any roster of the ward's month has reached, drafts and replaced publications included. */
    fun maxRevision(wardId: UUID, month: String): Int = jdbc.queryForObject(
        "SELECT COALESCE(MAX(revision),0) FROM rosters WHERE ward_id=? AND roster_month=?", Int::class.java, wardId, month,
    ) ?: 0

    fun activePublished(wardId: UUID, month: String): DbRoster? = jdbc.query(
        """SELECT r.*,w.time_zone FROM rosters r JOIN wards w ON w.ward_id=r.ward_id
            WHERE r.ward_id=? AND r.roster_month=? AND r.status='PUBLISHED' AND r.active=TRUE""",
        { rs, _ -> mapRoster(rs) }, wardId, month,
    ).firstOrNull()

    fun deactivatePublished(wardId: UUID, month: String) {
        jdbc.update("UPDATE rosters SET active=FALSE WHERE ward_id=? AND roster_month=? AND active=TRUE", wardId, month)
    }

    /**
     * Publishes the draft above every revision its ward's month has had (its own included), so a draft opened before
     * revision drafts started above the published roster (A17) cannot repeat a publication number. The caller holds
     * the ward lock.
     */
    fun publishRoster(rosterId: UUID, publishedAt: Instant, confirmedBy: String) {
        jdbc.update(
            """UPDATE rosters SET status='PUBLISHED',active=TRUE,needs_revalidation=FALSE,
                    revision=(SELECT MAX(o.revision) FROM rosters o WHERE o.ward_id=rosters.ward_id AND o.roster_month=rosters.roster_month)+1,
                    published_at=?,confirmed_by=? WHERE roster_id=?""",
            publishedAt.toString(), confirmedBy, rosterId,
        )
    }

    fun increment(id: UUID) {
        jdbc.update("UPDATE rosters SET revision=revision+1 WHERE roster_id=?", id)
    }

    fun markDraftForRevalidation(id: UUID) {
        jdbc.update("UPDATE rosters SET revision=revision+1,needs_revalidation=TRUE WHERE roster_id=?", id)
    }

    fun restDays(rosterId: UUID): List<RosterRestDay> = jdbc.query(
        "SELECT nurse_id, rest_date, kind, suggested FROM roster_rest_days WHERE roster_id=? ORDER BY rest_date,nurse_id",
        { rs, _ -> mapRestDay(rs) }, rosterId,
    )

    fun adjacentPublishedRestDays(wardId: UUID, month: String): List<RosterRestDay> = jdbc.query(
        """SELECT d.nurse_id,d.rest_date,d.kind,d.suggested FROM roster_rest_days d
            JOIN rosters r ON r.roster_id=d.roster_id
            WHERE r.ward_id=? AND r.active=TRUE AND r.status='PUBLISHED' AND r.roster_month<>?""",
        { rs, _ -> mapRestDay(rs) }, wardId, month,
    )

    fun copyRestDays(source: UUID, target: UUID) {
        jdbc.update(
            """INSERT INTO roster_rest_days(roster_id,nurse_id,rest_date,kind,suggested)
                SELECT ?,nurse_id,rest_date,kind,suggested FROM roster_rest_days WHERE roster_id=?""",
            target, source,
        )
    }

    fun replaceRestDays(rosterId: UUID, items: List<RosterRestDay>) {
        jdbc.update("DELETE FROM roster_rest_days WHERE roster_id=?", rosterId)
        if (items.isEmpty()) return
        insertRestDays(rosterId, items)
    }

    fun insertRestDays(rosterId: UUID, items: List<RosterRestDay>) {
        if (items.isEmpty()) return
        jdbc.batchUpdate(
            "INSERT INTO roster_rest_days(roster_id,nurse_id,rest_date,kind,suggested) VALUES(?,?,?,?,?)",
            items.map { arrayOf<Any>(rosterId, it.nurseId, java.sql.Date.valueOf(it.date), it.kind.name, it.suggested) },
        )
    }

    fun deleteRestDays(rosterId: UUID, items: List<RosterRestDay>) {
        if (items.isEmpty()) return
        jdbc.batchUpdate(
            "DELETE FROM roster_rest_days WHERE roster_id=? AND nurse_id=? AND rest_date=?",
            items.map { arrayOf<Any>(rosterId, it.nurseId, java.sql.Date.valueOf(it.date)) },
        )
    }

    /**
     * Nurse and date of the ward's off requests with [status] in [month] (A12). A nurse's undecided exception
     * request filed after the deadline has no effect until an admin confirms it, so [onTimeOnly] leaves those out;
     * an admin's own late entry is the admin taking the exception in, so it stays.
     */
    fun offRequestDays(
        wardId: UUID, month: YearMonth, status: String, onTimeOnly: Boolean = false,
    ): List<Pair<UUID, java.time.LocalDate>> = jdbc.query(
        "SELECT nurse_id,off_date FROM off_requests WHERE ward_id=? AND status=? AND off_date BETWEEN ? AND ?" +
            if (onTimeOnly) " AND NOT (after_deadline=TRUE AND source='NURSE')" else "",
        { rs, _ -> uuid(rs, "nurse_id") to rs.getDate("off_date").toLocalDate() },
        wardId, status, java.sql.Date.valueOf(month.atDay(1)), java.sql.Date.valueOf(month.atEndOfMonth()),
    )

    /** Confirmed days across the current month and contiguous published months used by the work-run rule. */
    fun confirmedOffDays(wardId: UUID, from: java.time.LocalDate, to: java.time.LocalDate): Set<Pair<UUID, java.time.LocalDate>> = jdbc.query(
        "SELECT nurse_id,off_date FROM off_requests WHERE ward_id=? AND status='CONFIRMED' AND off_date BETWEEN ? AND ?",
        { rs, _ -> uuid(rs, "nurse_id") to rs.getDate("off_date").toLocalDate() },
        wardId, java.sql.Date.valueOf(from), java.sql.Date.valueOf(to),
    ).toSet()

    fun wardNurseIds(wardId: UUID): Set<UUID> = jdbc.query(
        "SELECT nurse_id FROM nurses WHERE ward_id=?", { rs, _ -> uuid(rs, "nurse_id") }, wardId,
    ).toSet()

    private fun mapRestDay(rs: ResultSet) = RosterRestDay(
        uuid(rs, "nurse_id"), rs.getDate("rest_date").toLocalDate(), RestDayKind.valueOf(rs.getString("kind")),
        rs.getBoolean("suggested"),
    )

    fun lockRoster(id: UUID) {
        jdbc.query("SELECT roster_id FROM rosters WHERE roster_id=? FOR UPDATE", { rs, _ -> rs.getString(1) }, id)
    }

    // ── Ward ──

    fun lockWard(wardId: UUID): Boolean = jdbc.query(
                "SELECT ward_id FROM wards WHERE ward_id=? FOR UPDATE",
                { rs, _ -> rs.getString(1) }, wardId,
            ).isNotEmpty()

    fun memberships(wardId: UUID, subject: String): Set<String> = jdbc.query(
        "SELECT role FROM ward_memberships WHERE ward_id=? AND subject=? AND active=TRUE",
        { rs, _ -> rs.getString("role") }, wardId, subject,
    ).toSet()

    fun canViewWardCalendar(wardId: UUID, subject: String): Boolean =
        (jdbc.queryForObject(
            "SELECT COUNT(*) FROM ward_memberships WHERE ward_id=? AND subject=? AND can_view_ward_calendar=TRUE AND active=TRUE",
            Int::class.java, wardId, subject,
        ) ?: 0) > 0

    // ── Slots ──

    /** Code and kind of a slot, or of its type when the slot no longer exists. Null for an unknown type. */
    fun slotShift(slotId: UUID, shiftTypeId: UUID): Pair<String, String>? = jdbc.query(
        """SELECT COALESCE(s.shift_code,t.code) AS code,COALESCE(s.shift_kind,t.kind) AS kind FROM shift_types t
            LEFT JOIN roster_slots s ON s.slot_id=? AND s.shift_type_id=t.shift_type_id WHERE t.shift_type_id=?""",
        { rs, _ -> rs.getString("code") to rs.getString("kind") }, slotId, shiftTypeId,
    ).firstOrNull()

    fun slots(rosterId: UUID): List<DbSlot> = jdbc.query(
        // The slot's own code and kind: a later shift type edit must not change a published roster.
        """SELECT s.*,COALESCE(s.shift_code,t.code) AS code,COALESCE(s.shift_kind,t.kind) AS kind,n.display_name FROM roster_slots s
            JOIN shift_types t ON t.shift_type_id=s.shift_type_id
            LEFT JOIN nurses n ON n.nurse_id=s.nurse_id
            WHERE s.roster_id=? ORDER BY s.shift_date,s.starts_at,s.slot_id""",
        { rs, _ ->
            DbSlot(
                uuid(rs, "slot_id"), uuid(rs, "roster_id"), rs.getDate("shift_date").toLocalDate(),
                uuid(rs, "shift_type_id"), rs.getString("code"), ShiftKind.valueOf(rs.getString("kind")),
                Instant.parse(rs.getString("starts_at")), Instant.parse(rs.getString("ends_at")),
                mapper.readValue(rs.getString("required_qualifications"), strings).toSet(),
                rs.getString("nurse_id")?.let(UUID::fromString), rs.getString("display_name"), rs.getBoolean("locked"),
                rs.getObject("team_id", UUID::class.java), rs.getBoolean("senior_required"),
            )
        },
        rosterId,
    )

    fun activeTeamIds(wardId: UUID): Set<UUID> = jdbc.query(
        "SELECT team_id FROM ward_teams WHERE ward_id=? AND active=TRUE",
        { rs, _ -> uuid(rs, "team_id") }, wardId,
    ).toSet()

    fun deleteSlot(rosterId: UUID, slotId: UUID) { jdbc.update("DELETE FROM roster_slots WHERE roster_id=? AND slot_id=?", rosterId,slotId) }
    fun setSeniorRequired(rosterId: UUID, slotId: UUID, required: Boolean) { jdbc.update("UPDATE roster_slots SET senior_required=? WHERE roster_id=? AND slot_id=?",required,rosterId,slotId) }

    fun deleteSlots(rosterId: UUID) {
        jdbc.update("DELETE FROM roster_slots WHERE roster_id=?", rosterId)
    }

    /** Inserts a slot; a revision draft's copied slot (A17) also carries its nurse and lock. */
    fun insertSlot(rosterId: UUID, slot: NewSlot, nurseId: UUID? = null, locked: Boolean = false) {
        jdbc.update(
            """INSERT INTO roster_slots(slot_id,roster_id,shift_date,shift_type_id,shift_code,shift_kind,starts_at,ends_at,required_qualifications,team_id,senior_required,nurse_id,locked)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            UUID.randomUUID(), rosterId, slot.date, slot.shiftTypeId, slot.shiftCode, slot.shiftKind.name,
            slot.startsAt.toString(), slot.endsAt.toString(),
            mapper.writeValueAsString(slot.requiredQualifications), slot.teamId, slot.seniorRequired, nurseId, locked,
        )
    }

    fun assignSlot(slotId: UUID, rosterId: UUID, nurseId: UUID, locked: Boolean) {
        jdbc.update(
            "UPDATE roster_slots SET nurse_id=?,locked=? WHERE slot_id=? AND roster_id=?",
            nurseId, locked, slotId, rosterId,
        )
    }

    fun unassignSlot(slotId: UUID, rosterId: UUID): Boolean =
        jdbc.update(
            "UPDATE roster_slots SET nurse_id=NULL,locked=FALSE WHERE slot_id=? AND roster_id=?",
            slotId, rosterId,
        ) > 0

    fun clearUnlockedAssignments(rosterId: UUID) {
        jdbc.update("UPDATE roster_slots SET nurse_id=NULL,locked=FALSE WHERE roster_id=? AND locked=FALSE", rosterId)
    }

    fun clearAllAssignments(rosterId: UUID) {
        jdbc.update("UPDATE roster_slots SET nurse_id=NULL,locked=FALSE WHERE roster_id=?", rosterId)
    }

    // ── Shift Types ──

    fun findShiftDefinition(shiftTypeId: UUID, wardId: UUID): ShiftDefinition? = jdbc.query(
        "SELECT code,kind,start_time,end_time,spans_midnight FROM shift_types WHERE shift_type_id=? AND ward_id=? AND active=TRUE",
        { rs, _ ->
            ShiftDefinition(
                rs.getString("code"), ShiftKind.valueOf(rs.getString("kind")),
                rs.getTime("start_time").toLocalTime(), rs.getTime("end_time").toLocalTime(),
                rs.getBoolean("spans_midnight"),
            )
        }, shiftTypeId, wardId,
    ).firstOrNull()

    // ── Nurses ──

    /**
     * An active nurse record the ward admin registered is rostered whether or not an account is linked to it, so
     * staff who have not accepted an invitation still take part in automatic placement. A record linked to an
     * account is rostered only while that account is an active WARD_MEMBER and not an active admin (admins are
     * never rostered; a deactivated member has no ward access). Membership and staff rules keep such records
     * inactive; this predicate also covers data from before those rules, so candidates, manual and automatic
     * assignment, confirmation and staffing counts agree. To leave someone out, the admin deactivates the record.
     */
    private val rosterable = """nurses.active=TRUE AND (nurses.subject IS NULL OR (
        EXISTS (SELECT 1 FROM ward_memberships m WHERE m.ward_id=nurses.ward_id AND m.subject=nurses.subject
            AND m.role='WARD_MEMBER' AND m.active=TRUE)
        AND NOT EXISTS (SELECT 1 FROM ward_memberships m WHERE m.ward_id=nurses.ward_id AND m.subject=nurses.subject
            AND m.role='WARD_ADMIN' AND m.active=TRUE)))"""

    fun maxConsecutiveWorkDays(wardId: UUID): Int? = jdbc.query(
        "SELECT max_consecutive_work_days FROM wards WHERE ward_id=?", { rs, _ -> rs.getInt(1) }, wardId,
    ).firstOrNull()

    fun setMaxConsecutiveWorkDays(wardId: UUID, limitDays: Int) {
        jdbc.update("UPDATE wards SET max_consecutive_work_days=? WHERE ward_id=?", limitDays, wardId)
    }

    fun invalidateWardDrafts(wardId: UUID) {
        jdbc.update("UPDATE rosters SET revision=revision+1,needs_revalidation=TRUE WHERE ward_id=? AND status='DRAFT'", wardId)
    }

    data class EligibilityRow(val id: UUID, val displayName: String, val staffActive: Boolean, val subject: String?,
        val memberActive: Boolean, val adminActive: Boolean)

    /** In the ward table's order: by team, then the admin's order in the team, then name (see [calendarMembers]). */
    fun eligibilityRows(wardId: UUID): List<EligibilityRow> = jdbc.query(
        """SELECT nurses.nurse_id,nurses.display_name,nurses.active,nurses.subject,
                  EXISTS(SELECT 1 FROM ward_memberships m WHERE m.ward_id=nurses.ward_id AND m.subject=nurses.subject
                      AND m.role='WARD_MEMBER' AND m.active=TRUE) AS member_active,
                  EXISTS(SELECT 1 FROM ward_memberships m WHERE m.ward_id=nurses.ward_id AND m.subject=nurses.subject
                      AND m.role='WARD_ADMIN' AND m.active=TRUE) AS admin_active
           FROM nurses LEFT JOIN ward_teams t ON t.team_id=nurses.team_id AND t.active=TRUE
           WHERE nurses.ward_id=?
           ORDER BY CASE WHEN t.team_id IS NULL THEN 1 ELSE 0 END, t.sort_order, t.name,
               CASE WHEN nurses.team_order IS NULL THEN 1 ELSE 0 END, nurses.team_order, nurses.display_name, nurses.nurse_id""",
        { rs, _ -> EligibilityRow(uuid(rs,"nurse_id"),rs.getString("display_name"),rs.getBoolean("active"),
            rs.getString("subject"),rs.getBoolean("member_active"),rs.getBoolean("admin_active")) }, wardId,
    )

    fun findNurse(id: UUID, wardId: UUID): DbNurse? = jdbc.query(
        "SELECT nurse_id,qualifications,team_id,senior_eligible,work_pattern,($rosterable) AS active FROM nurses WHERE nurse_id=? AND ward_id=?",
        { rs, _ ->
            DbNurse(
                uuid(rs, "nurse_id"),
                mapper.readValue(rs.getString("qualifications"), strings).toSet(),
                rs.getBoolean("active"),
                rs.getObject("team_id", UUID::class.java), rs.getBoolean("senior_eligible"),
                WorkPattern.valueOf(rs.getString("work_pattern")),
            )
        }, id, wardId,
    ).firstOrNull()

    /**
     * Rosterable nurses of the ward with their team, manual team order and career start month (the confirmed one
     * first), for the career tiers of automatic placement (A19b).
     */
    fun careerOrder(wardId: UUID): List<NurseCareer> = jdbc.query(
        """SELECT nurse_id,team_id,team_order,COALESCE(confirmed_career_started_on,career_started_on) AS career
            FROM nurses WHERE ward_id=? AND $rosterable""",
        { rs, _ ->
            NurseCareer(uuid(rs, "nurse_id"), rs.getObject("team_id", UUID::class.java), rs.getObject("team_order") as Int?, rs.getString("career"))
        }, wardId,
    )

    fun activeNurses(wardId: UUID): List<DbNurse> = jdbc.query(
        "SELECT nurse_id,qualifications,team_id,senior_eligible,work_pattern,active FROM nurses WHERE ward_id=? AND $rosterable",
        { rs, _ ->
            DbNurse(
                uuid(rs, "nurse_id"),
                mapper.readValue(rs.getString("qualifications"), strings).toSet(),
                rs.getBoolean("active"),
                rs.getObject("team_id", UUID::class.java), rs.getBoolean("senior_eligible"),
                WorkPattern.valueOf(rs.getString("work_pattern")),
            )
        }, wardId,
    )

    fun activeNurseCount(wardId: UUID): Int =
        jdbc.queryForObject("SELECT COUNT(*) FROM nurses WHERE ward_id=? AND $rosterable", Int::class.java, wardId) ?: 0

    /** Display names of the ward's nurses, active or not, for published rest days. */
    fun nurseNames(wardId: UUID): Map<UUID, String> = jdbc.query(
        "SELECT nurse_id, display_name FROM nurses WHERE ward_id=?", { rs, _ -> uuid(rs, "nurse_id") to rs.getString("display_name") }, wardId,
    ).toMap()

    /**
     * The ward's nurses as the published ward table lists them: by team (team order, no team last), then the admin's
     * seniority order in the team, then name. [CalendarMember.rosterable] marks those rostering would place now.
     */
    fun calendarMembers(wardId: UUID): List<CalendarMember> = jdbc.query(
        """SELECT nurses.nurse_id, nurses.display_name, t.team_id, t.name AS team_name, CASE WHEN $rosterable THEN TRUE ELSE FALSE END AS rosterable
            FROM nurses LEFT JOIN ward_teams t ON t.team_id=nurses.team_id AND t.active=TRUE
            WHERE nurses.ward_id=?
            ORDER BY CASE WHEN t.team_id IS NULL THEN 1 ELSE 0 END, t.sort_order, t.name,
                CASE WHEN nurses.team_order IS NULL THEN 1 ELSE 0 END, nurses.team_order, nurses.display_name, nurses.nurse_id""",
        { rs, _ -> CalendarMember(uuid(rs, "nurse_id"), rs.getString("display_name"), rs.getObject("team_id", UUID::class.java), rs.getString("team_name"), rs.getBoolean("rosterable")) },
        wardId,
    )

    fun findNurseIdBySubject(wardId: UUID, subject: String): UUID? = jdbc.query(
        // Same rule as rostering: an admin's (or inactive member's) leftover record has no personal calendar.
        "SELECT nurse_id FROM nurses WHERE ward_id=? AND subject=? AND $rosterable",
        { rs, _ -> uuid(rs, "nurse_id") }, wardId, subject,
    ).firstOrNull()

    // ── Absences ──

    fun absences(rosterId: UUID): List<DbAbsence> = jdbc.query(
        "SELECT absence_id,nurse_id,kind,starts_at,ends_at FROM approved_absences WHERE roster_id=? ORDER BY starts_at",
        { rs, _ -> mapAbsence(rs) }, rosterId,
    )

    fun insertAbsence(id: UUID, rosterId: UUID, nurseId: UUID, kind: String, startsAt: Instant, endsAt: Instant) {
        jdbc.update(
            "INSERT INTO approved_absences(absence_id,roster_id,nurse_id,kind,starts_at,ends_at) VALUES(?,?,?,?,?,?)",
            id, rosterId, nurseId, kind, startsAt.toString(), endsAt.toString(),
        )
    }

    fun updateAbsence(absenceId: UUID, rosterId: UUID, nurseId: UUID, kind: String, startsAt: Instant, endsAt: Instant) {
        jdbc.update(
            "UPDATE approved_absences SET nurse_id=?,kind=?,starts_at=?,ends_at=? WHERE absence_id=? AND roster_id=?",
            nurseId, kind, startsAt.toString(), endsAt.toString(), absenceId, rosterId,
        )
    }

    fun deleteAbsence(absenceId: UUID, rosterId: UUID): Boolean =
        jdbc.update("DELETE FROM approved_absences WHERE absence_id=? AND roster_id=?", absenceId, rosterId) > 0

    fun adjacentPublishedAbsences(wardId: UUID, month: String): List<DbAbsence> = jdbc.query(
        """SELECT a.absence_id,a.nurse_id,a.kind,a.starts_at,a.ends_at FROM approved_absences a
            JOIN rosters r ON r.roster_id=a.roster_id
            WHERE r.ward_id=? AND r.active=TRUE AND r.status='PUBLISHED' AND r.roster_month<>?""",
        { rs, _ -> mapAbsence(rs) }, wardId, month,
    )

    fun adjacentPublishedMonths(wardId: UUID, month: String): List<Pair<YearMonth, UUID>> = jdbc.query(
        "SELECT roster_month,roster_id FROM rosters WHERE ward_id=? AND active=TRUE AND status='PUBLISHED' AND roster_month<>?",
        { rs, _ -> YearMonth.parse(rs.getString("roster_month")) to uuid(rs, "roster_id") }, wardId, month,
    )

    fun adjacentPublishedRosterIds(wardId: UUID, month: String): List<UUID> =
        adjacentPublishedMonths(wardId, month).map { it.second }

    // ── Generation Jobs ──

    fun jobRosterId(jobId: UUID): UUID? = jdbc.query(
        "SELECT roster_id FROM generation_jobs WHERE job_id=?",
        { rs, _ -> uuid(rs, "roster_id") }, jobId,
    ).firstOrNull()

    fun readGenerationJob(jobId: UUID): DbGenerationJob? = jdbc.query(
        "SELECT * FROM generation_jobs WHERE job_id=?",
        { rs, _ ->
            DbGenerationJob(
                jobId = uuid(rs, "job_id"),
                rosterId = uuid(rs, "roster_id"),
                status = rs.getString("status"),
                sourceRevision = rs.getInt("source_revision"),
                createdAt = Instant.parse(rs.getString("created_at")),
                resultRevision = rs.getObject("result_revision")?.let { rs.getInt("result_revision") },
                staffingJson = rs.getString("staffing_json"),
                diagnosticsJson = rs.getString("diagnostics_json"),
                finishedAt = rs.getString("finished_at")?.let(Instant::parse),
                sourcePolicyRevision = rs.getObject("source_policy_revision")?.let { rs.getInt("source_policy_revision") },
                engine = rs.getString("engine"),
                unfilledJson = rs.getString("unfilled_json"),
                sourceInputHash = rs.getString("source_input_hash"),
            )
        }, jobId,
    ).firstOrNull()

    fun insertGenerationJob(
        jobId: UUID, rosterId: UUID, requestedBy: String, sourceRevision: Int,
        preserveLocked: Boolean, timeLimitSeconds: Int, createdAt: Instant, sourcePolicyRevision: Int,
        sourceInputHash: String,
    ) {
        jdbc.update(
            """INSERT INTO generation_jobs(job_id,roster_id,requested_by,status,source_revision,
                preserve_locked,time_limit_seconds,created_at,source_policy_revision,source_input_hash)
                VALUES(?,?,?,'QUEUED',?,?,?,?,?,?)""",
            jobId, rosterId, requestedBy, sourceRevision, preserveLocked, timeLimitSeconds, createdAt.toString(),
            sourcePolicyRevision, sourceInputHash,
        )
    }

    /** Removes a draft and everything that belongs only to it. Published rosters are never passed here. */
    fun deleteDraft(rosterId: UUID) {
        listOf(
            "DELETE FROM generation_jobs WHERE roster_id=?",
            "DELETE FROM roster_demand_plans WHERE roster_id=?",
            "DELETE FROM approved_absences WHERE roster_id=?",
            "DELETE FROM roster_rest_days WHERE roster_id=?",
            "DELETE FROM roster_slots WHERE roster_id=?",
            "DELETE FROM rosters WHERE roster_id=? AND status='DRAFT'",
        ).forEach { jdbc.update(it, rosterId) }
    }

    fun pendingGenerationCount(rosterId: UUID): Int =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM generation_jobs WHERE roster_id=? AND status IN ('QUEUED','RUNNING')",
            Int::class.java, rosterId,
        ) ?: 0

    fun lockGenerationJob(jobId: UUID) {
        jdbc.query("SELECT job_id FROM generation_jobs WHERE job_id=? FOR UPDATE", { rs, _ -> rs.getString(1) }, jobId)
    }

    fun cancelQueuedJob(jobId: UUID) {
        jdbc.update(
            "UPDATE generation_jobs SET status='CANCELLED',cancel_requested=TRUE,finished_at=? WHERE job_id=?",
            Instant.now().toString(), jobId,
        )
    }

    fun requestCancel(jobId: UUID) {
        jdbc.update("UPDATE generation_jobs SET cancel_requested=TRUE WHERE job_id=?", jobId)
    }

    fun markRunning(jobId: UUID): Boolean =
        jdbc.update(
            "UPDATE generation_jobs SET status='RUNNING' WHERE job_id=? AND status='QUEUED' AND cancel_requested=FALSE",
            jobId,
        ) == 1

    fun markFailed(jobId: UUID) {
        jdbc.update(
            // An accepted cancel wins over a failure, as in every other final decision of a generation.
            """UPDATE generation_jobs SET status=CASE WHEN cancel_requested THEN 'CANCELLED' ELSE 'FAILED' END,finished_at=?
                WHERE job_id=? AND status IN ('QUEUED','RUNNING')""",
            Instant.now().toString(), jobId,
        )
    }

    fun finishGeneration(
        jobId: UUID, status: String, resultRevision: Int?,
        staffingJson: String?, diagnosticsJson: String, engine: String? = null, unfilledJson: String? = null,
    ) {
        jdbc.update(
            """UPDATE generation_jobs SET status=?,result_revision=?,staffing_json=?,diagnostics_json=?,finished_at=?,
                engine=?,unfilled_json=? WHERE job_id=?""",
            status, resultRevision, staffingJson, diagnosticsJson, Instant.now().toString(), engine, unfilledJson, jobId,
        )
    }

    fun generationCancelled(jobId: UUID): Boolean =
        jdbc.queryForObject("SELECT cancel_requested FROM generation_jobs WHERE job_id=?", Boolean::class.java, jobId) == true

    fun timeLimitNanos(jobId: UUID): Long =
        (jdbc.queryForObject(
            "SELECT time_limit_seconds FROM generation_jobs WHERE job_id=?",
            Int::class.java, jobId,
        ) ?: 120).toLong() * 1_000_000_000L

    fun generationRequestedBy(jobId: UUID): String = jdbc.query(
        "SELECT requested_by FROM generation_jobs WHERE job_id=?",
        { rs, _ -> rs.getString(1) }, jobId,
    ).first()

    fun preserveLocked(jobId: UUID): Boolean =
        jdbc.queryForObject("SELECT preserve_locked FROM generation_jobs WHERE job_id=?", Boolean::class.java, jobId) == true

    // ── Shared ──

    private fun mapRoster(rs: ResultSet) = DbRoster(
        uuid(rs, "roster_id"), uuid(rs, "ward_id"),
        rs.getString("roster_month"), rs.getString("status"), rs.getInt("revision"),
        ZoneId.of(rs.getString("time_zone")),
        rs.getString("published_at")?.let(Instant::parse), rs.getString("confirmed_by"),
        rs.getBoolean("needs_revalidation"),
        rs.getObject("base_roster_id", UUID::class.java),
        rs.getBoolean("active"),
    )

    private fun mapAbsence(rs: ResultSet) = DbAbsence(
        uuid(rs, "absence_id"), uuid(rs, "nurse_id"), rs.getString("kind"),
        Instant.parse(rs.getString("starts_at")), Instant.parse(rs.getString("ends_at")),
    )

    private fun uuid(rs: ResultSet, column: String): UUID = UUID.fromString(rs.getString(column))

}

data class NurseCareer(val nurseId: UUID, val teamId: UUID?, val teamOrder: Int?, val careerStartedOn: String?)

/** Oldest publication first: by the instant it was published, then by revision. */
val PUBLICATION_ORDER: Comparator<DbRoster> = compareBy<DbRoster>({ it.publishedAt }, { it.revision })


data class CalendarMember(val nurseId: UUID, val displayName: String, val teamId: UUID?, val teamName: String?, val rosterable: Boolean)
