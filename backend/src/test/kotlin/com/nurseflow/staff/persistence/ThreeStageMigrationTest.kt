package com.nurseflow.staff.persistence

import com.nurseflow.staff.persistence.migration.ThreeStageMigration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import tools.jackson.databind.json.JsonMapper
import java.sql.DriverManager
import java.util.UUID

class ThreeStageMigrationTest {
    @Test
    fun keepsOriginalValuesAndRunsOnlyOnce() {
        DriverManager.getConnection("jdbc:h2:mem:${UUID.randomUUID()}").use { connection ->
            val jdbc = JdbcTemplate(SingleConnectionDataSource(connection, true))
            jdbc.execute("CREATE TABLE career_stage_migration(migration_key VARCHAR PRIMARY KEY,completed BOOLEAN)")
            jdbc.execute("CREATE TABLE career_policy_v1_backup(ward_id UUID PRIMARY KEY,thresholds VARCHAR)")
            jdbc.execute("CREATE TABLE career_override_v1_backup(nurse_id UUID PRIMARY KEY,stage_override INT)")
            jdbc.execute("CREATE TABLE ward_career_policies(ward_id UUID PRIMARY KEY,stage_threshold_months VARCHAR)")
            jdbc.execute("CREATE TABLE nurses(nurse_id UUID PRIMARY KEY,stage_override INT,team_order INT,senior_eligible BOOLEAN)")
            jdbc.execute("CREATE TABLE rosters(revision INT,needs_revalidation BOOLEAN,status VARCHAR)")
            jdbc.update("INSERT INTO ward_career_policies VALUES(?,'[8,30,70,110]')",UUID.randomUUID())
            (1..5).forEach { jdbc.update("INSERT INTO nurses VALUES(?,?,?,TRUE)",UUID.randomUUID(),it,it) }
            jdbc.update("INSERT INTO rosters VALUES(1,FALSE,'DRAFT')")
            jdbc.update("INSERT INTO rosters VALUES(2,FALSE,'PUBLISHED')")
            val migration=ThreeStageMigration(jdbc,JsonMapper.builder().build())
            migration.run(DefaultApplicationArguments())
            migration.run(DefaultApplicationArguments())
            assertEquals("[8,70]",jdbc.queryForObject("SELECT stage_threshold_months FROM ward_career_policies",String::class.java))
            assertEquals(listOf(1,2,2,3,3),jdbc.queryForList("SELECT stage_override FROM nurses ORDER BY team_order",Int::class.java))
            assertEquals(listOf(1,2,3,4,5),jdbc.queryForList("SELECT stage_override FROM career_override_v1_backup ORDER BY stage_override",Int::class.java))
            assertEquals(5,jdbc.queryForObject("SELECT COUNT(*) FROM nurses WHERE senior_eligible=TRUE",Int::class.java))
            assertEquals(2,jdbc.queryForObject("SELECT revision FROM rosters WHERE status='PUBLISHED'",Int::class.java))
            assertEquals(2,jdbc.queryForObject("SELECT revision FROM rosters WHERE status='DRAFT'",Int::class.java))
        }
    }
}
