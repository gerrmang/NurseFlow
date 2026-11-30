package com.nurseflow.roster.domain.model

import java.time.LocalDate
import java.util.UUID

enum class RestDayKind { OF, SOF }

/**
 * [suggested] marks an SOF that automatic placement put in because the admin had entered none (A19b, decision 16).
 * The next generation replaces it; an admin save of the same nurse, date and kind keeps the mark.
 */
data class RosterRestDay(val nurseId: UUID, val date: LocalDate, val kind: RestDayKind, val suggested: Boolean = false)
