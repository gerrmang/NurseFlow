package com.nurseflow.roster.application.service

import com.nurseflow.policy.persistence.repository.ShiftTypeJdbcRepository
import com.nurseflow.roster.persistence.repository.RosterJdbcRepository
import com.nurseflow.ward.application.service.WardService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

data class EligibilityItem(val nurseId: UUID, val displayName: String, val eligible: Boolean, val reason: String)
data class EligibilityResult(val policyRevision: Int, val items: List<EligibilityItem>)

/**
 * Who the ward's rosters may place (A7). Every active nurse record the admin registered takes part, whether or not
 * an account is linked to it; a linked record also needs an active WARD_MEMBER account that is not an active admin.
 * The admin leaves someone out by deactivating the record. The reasons mirror [RosterJdbcRepository]'s rosterable
 * predicate, which candidates, assignment, generation, confirmation and staffing counts use.
 */
@Service
class RosterEligibilityService(
    private val wards: WardService,
    private val roster: RosterJdbcRepository,
    private val policy: ShiftTypeJdbcRepository,
) {
    @Transactional(readOnly = true)
    fun get(wardId: UUID, actor: String): EligibilityResult {
        wards.requireAdmin(wardId, actor)
        val revision = policy.policyRevision(wardId)
        val items = roster.eligibilityRows(wardId).map { row ->
            val reason = when {
                !row.staffActive -> "STAFF_INACTIVE"
                row.adminActive -> "ADMIN_EXCLUDED"
                row.subject != null && !row.memberActive -> "MEMBERSHIP_INACTIVE_OR_MISSING"
                else -> "ELIGIBLE"
            }
            EligibilityItem(row.id, row.displayName, reason == "ELIGIBLE", reason)
        }
        return EligibilityResult(revision, items)
    }
}
