package com.nurseflow.staff.persistence.migration

import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import tools.jackson.core.type.TypeReference

@Component
@Order(-10)
class ThreeStageMigration(private val jdbc: JdbcTemplate, private val mapper: JsonMapper) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) {
        jdbc.update("MERGE INTO career_stage_migration(migration_key,completed) KEY(migration_key) SELECT 'three-stage-v1',FALSE WHERE NOT EXISTS (SELECT 1 FROM career_stage_migration WHERE migration_key='three-stage-v1')")
        val completed = jdbc.queryForObject("SELECT completed FROM career_stage_migration WHERE migration_key='three-stage-v1' FOR UPDATE", Boolean::class.java)!!
        if (completed) return
        val policies = jdbc.query("SELECT ward_id,stage_threshold_months FROM ward_career_policies") { rs, _ -> rs.getObject(1) to rs.getString(2) }
        policies.forEach { (ward, raw) ->
            val values = mapper.readValue(raw, object : TypeReference<List<Int>>() {})
            if (values.size == 4) {
                jdbc.update("INSERT INTO career_policy_v1_backup VALUES(?,?)", ward, raw)
                jdbc.update("UPDATE ward_career_policies SET stage_threshold_months=? WHERE ward_id=?", mapper.writeValueAsString(listOf(values[0],values[2])), ward)
            } else check(values.size == 2) { "Invalid career policy size" }
        }
        jdbc.update("INSERT INTO career_override_v1_backup SELECT nurse_id,stage_override FROM nurses WHERE stage_override IS NOT NULL")
        jdbc.update("UPDATE nurses SET stage_override=CASE WHEN stage_override=1 THEN 1 WHEN stage_override IN (2,3) THEN 2 ELSE 3 END WHERE stage_override IS NOT NULL")
        jdbc.update("UPDATE rosters SET revision=revision+1,needs_revalidation=TRUE WHERE status='DRAFT'")
        jdbc.update("UPDATE career_stage_migration SET completed=TRUE WHERE migration_key='three-stage-v1'")
    }
}
