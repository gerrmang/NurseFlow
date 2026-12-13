package com.nurseflow.roster.persistence.repository

import com.nurseflow.roster.application.model.StaffingRequirement
import com.nurseflow.common.error.BusinessException
import com.nurseflow.common.error.ErrorCode
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Size
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.time.YearMonth
import java.time.DayOfWeek
import java.util.UUID

data class DemandRow(val teamId: UUID?, val shiftTypeId: UUID, @field:Min(0) @field:Max(100) val requiredCount: Int, @field:Min(0) @field:Max(100) val offdayCount: Int? = null)
data class DemandOverride(val date: LocalDate, val teamId: UUID?, val shiftTypeId: UUID, @field:Min(0) @field:Max(100) val requiredCount: Int)
data class DemandPlan(@field:Valid @field:Size(max=200) val rows: List<DemandRow> = emptyList(), @field:Valid @field:Size(max=1000) val overrides: List<DemandOverride> = emptyList())
data class DemandTemplate(val revision: Int = 0, @field:Valid @field:Size(max=200) val rows: List<DemandRow> = emptyList())

@Repository
class DemandPlanRepository(private val jdbc: JdbcTemplate, private val mapper: JsonMapper) {
    fun template(wardId: UUID): DemandTemplate = jdbc.query("SELECT revision,rows_json FROM ward_demand_templates WHERE ward_id=?", { rs, _ -> DemandTemplate(rs.getInt(1),mapper.readValue(rs.getString(2),DemandPlan::class.java).rows) },wardId).firstOrNull() ?: DemandTemplate()
    fun saveTemplate(wardId: UUID, value: DemandTemplate): DemandTemplate {
        if (template(wardId).revision != value.revision) throw BusinessException(ErrorCode.STAFF_EDIT_STALE)
        validate(DemandPlan(value.rows))
        value.rows.forEach { row ->
            val validShift = jdbc.queryForObject("SELECT COUNT(*) FROM shift_types WHERE ward_id=? AND shift_type_id=? AND active=TRUE AND kind IN ('DAY','EVENING','NIGHT')",Int::class.java,wardId,row.shiftTypeId)!! > 0
            if (!validShift) throw BusinessException(ErrorCode.SHIFT_TYPE_NOT_FOUND)
            if(row.teamId != null && jdbc.queryForObject("SELECT COUNT(*) FROM ward_teams WHERE ward_id=? AND team_id=? AND active=TRUE",Int::class.java,wardId,row.teamId)!! == 0) throw BusinessException(ErrorCode.TEAM_NOT_FOUND)
            if(row.teamId == null && jdbc.queryForObject("SELECT COUNT(*) FROM ward_teams WHERE ward_id=? AND active=TRUE",Int::class.java,wardId)!! > 0) throw BusinessException(ErrorCode.TEAM_REQUIRED_FOR_DEMAND)
        }
        val next = value.copy(revision=value.revision+1)
        jdbc.update("MERGE INTO ward_demand_templates(ward_id,revision,rows_json) KEY(ward_id) VALUES(?,?,?)",wardId,next.revision,mapper.writeValueAsString(DemandPlan(next.rows)))
        return next
    }
    fun plan(rosterId: UUID): DemandPlan? = jdbc.query("SELECT plan_json FROM roster_demand_plans WHERE roster_id=?",{ rs, _ -> mapper.readValue(rs.getString(1),DemandPlan::class.java) },rosterId).firstOrNull()
    fun savePlan(rosterId: UUID, value: DemandPlan) { jdbc.update("MERGE INTO roster_demand_plans(roster_id,plan_json) KEY(roster_id) VALUES(?,?)",rosterId,mapper.writeValueAsString(value)) }
    fun clearPlan(id: UUID) { jdbc.update("DELETE FROM roster_demand_plans WHERE roster_id=?",id) }
    fun copyPlan(source: UUID, target: UUID) { plan(source)?.let { savePlan(target,it) } }
    private fun validate(value: DemandPlan) {
        if (value.rows.size > 200 || value.overrides.size > 1000 || value.rows.any { it.requiredCount !in 0..100 || it.offdayCount?.let { n -> n !in 0..100 } == true } || value.overrides.any { it.requiredCount !in 0..100 } || value.rows.distinctBy { it.teamId to it.shiftTypeId }.size != value.rows.size || value.overrides.distinctBy { Triple(it.date,it.teamId,it.shiftTypeId) }.size != value.overrides.size) throw BusinessException(ErrorCode.INVALID_REQUIREMENTS)
    }
    fun expand(wardId: UUID, month: String, value: DemandPlan): List<StaffingRequirement> {
        validate(value)
        val ym=YearMonth.parse(month)
        if(value.overrides.any { YearMonth.from(it.date)!=ym || value.rows.none { r -> r.teamId==it.teamId && r.shiftTypeId==it.shiftTypeId } }) throw BusinessException(ErrorCode.INVALID_REQUIREMENTS)
        val holidays=jdbc.query("SELECT holiday_date FROM public_holidays WHERE holiday_date BETWEEN ? AND ?",{rs,_->rs.getDate(1).toLocalDate()},ym.atDay(1),ym.atEndOfMonth()).toSet()
        val ward=jdbc.query("SELECT calendar_date,kind FROM ward_calendar_days WHERE ward_id=? AND calendar_date BETWEEN ? AND ?",{rs,_->rs.getDate(1).toLocalDate() to rs.getString(2)},wardId,ym.atDay(1),ym.atEndOfMonth()).toMap()
        return (1..ym.lengthOfMonth()).flatMap { n ->
            val date=ym.atDay(n)
            val off=ward[date]?.let { it!="WARD_WORKDAY" } ?: (date in holidays || date.dayOfWeek in setOf(DayOfWeek.SATURDAY,DayOfWeek.SUNDAY))
            value.rows.map { row ->
                val count=value.overrides.find { it.date==date && it.teamId==row.teamId && it.shiftTypeId==row.shiftTypeId }?.requiredCount ?: (if(off) row.offdayCount ?: row.requiredCount else row.requiredCount)
                StaffingRequirement(date,row.shiftTypeId,count,emptyList(),row.teamId)
            }.filter { it.requiredCount > 0 }
        }
    }
}
