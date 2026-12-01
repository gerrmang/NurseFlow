package com.nurseflow.roster.persistence.entity

import java.time.Instant
import java.time.ZoneId
import java.util.UUID

data class DbRoster(
    val id: UUID,
    val wardId: UUID,
    val month: String,
    val status: String,
    val revision: Int,
    val zone: ZoneId,
    val publishedAt: Instant?,
    val confirmedBy: String?,
    val needsRevalidation: Boolean = false,
    /** A17: the published roster a revision draft was copied from; null for a first draft and older rows. */
    val baseRosterId: UUID? = null,
    /** True only for the month's published roster in force. */
    val active: Boolean = false,
)
