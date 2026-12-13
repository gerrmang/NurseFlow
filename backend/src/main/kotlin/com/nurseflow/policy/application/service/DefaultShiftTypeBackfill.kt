package com.nurseflow.policy.application.service

import com.nurseflow.ward.persistence.repository.WardJdbcRepository
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate

/**
 * Gives wards created before [DefaultShiftTypes] existed the D/E/N kinds they have never had. Runs at every
 * startup after the schema migrations; a ward that already has a type of each kind is left untouched, so it is a
 * no-op once done. Each ward is handled under its own lock and transaction, so a second instance starting at the
 * same time waits and then finds nothing missing.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
class DefaultShiftTypeBackfill(
    private val wards: WardJdbcRepository,
    private val defaults: DefaultShiftTypes,
    private val transactions: TransactionTemplate,
) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun run(args: ApplicationArguments) {
        val added = wards.allWardIds().sumOf { wardId ->
            transactions.execute {
                if (wards.lockWard(wardId)) defaults.createMissing(wardId, DefaultShiftTypes.SYSTEM_ACTOR).size else 0
            } ?: 0
        }
        if (added > 0) log.info("Added {} default shift types to existing wards", added)
    }
}
