package com.nurseflow.roster.domain.model

import java.time.LocalDate
import java.util.UUID

enum class RestDayKind { OF, SOF }

/**
 * [suggested] marks a rest day automatic placement put in: an SOF the admin had not entered (A19b, decision 16), or an
 * OF a run of work needed to stay within the consecutive-work limit.
 * The next generation replaces it; an admin save of the same nurse, date and kind keeps the mark.
 */
data class RosterRestDay(val nurseId: UUID, val date: LocalDate, val kind: RestDayKind, val suggested: Boolean = false)
