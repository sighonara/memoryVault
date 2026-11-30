package org.sightech.memoryvault.scheduling.service

import org.sightech.memoryvault.auth.CurrentUser
import org.sightech.memoryvault.auth.repository.UserRepository
import org.sightech.memoryvault.scheduling.entity.JobType
import org.sightech.memoryvault.scheduling.entity.TriggerSource
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs a scheduled sync for every active user in the background.
 *
 * One run per job type at a time; users run in parallel on [userExecutor]; users not started
 * within `max-run-minutes` of the run's start are skipped and counted. The whole run is recorded
 * as a single sync job via [SyncJobService.runTracked].
 *
 * Per-user work runs on pool threads with no security context or request, so it must take the
 * user id it is given and never resolve the caller.
 */
@Service
class UserSyncRunner(
    private val syncJobService: SyncJobService,
    private val userRepository: UserRepository,
    private val userExecutor: Executor,
    private val coordinatorExecutor: Executor,
    private val maxRunMinutes: Long,
    private val clock: Clock
) {

    @Autowired
    constructor(
        syncJobService: SyncJobService,
        userRepository: UserRepository,
        @Qualifier("syncUserExecutor") userExecutor: Executor,
        @Qualifier("syncCoordinatorExecutor") coordinatorExecutor: Executor,
        @Value("\${memoryvault.sync.max-run-minutes}") maxRunMinutes: Long
    ) : this(syncJobService, userRepository, userExecutor, coordinatorExecutor, maxRunMinutes, Clock.systemUTC())

    private val log = LoggerFactory.getLogger(javaClass)

    private val running: Map<JobType, AtomicBoolean> =
        listOf(JobType.RSS_FETCH, JobType.YT_SYNC).associateWith { AtomicBoolean(false) }

    private sealed interface Outcome {
        data class Done(val counts: Map<String, Int>) : Outcome
        data object Failed : Outcome
        data object Skipped : Outcome
    }

    /**
     * Submits a run of [type]. Returns false if a run of that type is already in progress, true
     * once the run is submitted. [metricKeys] are always present in the run metadata (as 0 when
     * no user reported them); [perUser] returns that user's counts and may throw.
     */
    fun start(
        type: JobType,
        metricKeys: List<String> = emptyList(),
        perUser: (UUID) -> Map<String, Int>
    ): Boolean {
        val flag = requireNotNull(running[type]) { "Unsupported sync job type: $type" }
        if (!flag.compareAndSet(false, true)) {
            log.info("Sync already running type={}", type)
            return false
        }
        try {
            coordinatorExecutor.execute {
                try {
                    runAll(type, metricKeys, perUser)
                } catch (e: Exception) {
                    log.warn("Sync run failed type={}", type, e)
                } finally {
                    flag.set(false)
                }
            }
        } catch (e: Exception) {
            flag.set(false)
            log.error("Could not submit sync run type={}", type, e)
            throw e
        }
        return true
    }

    private fun runAll(type: JobType, metricKeys: List<String>, perUser: (UUID) -> Map<String, Int>) {
        syncJobService.runTracked(type, TriggerSource.SCHEDULED, CurrentUser.SYSTEM_USER_ID) {
            val deadline = clock.instant().plus(Duration.ofMinutes(maxRunMinutes))
            val users = userRepository.findAllByDeletedAtIsNull()
            log.info("Sync run started type={} users={}", type, users.size)

            val outcomes = users
                .map { user -> CompletableFuture.supplyAsync({ runUser(type, user.id, deadline, perUser) }, userExecutor) }
                .map { it.join() }

            val failed = outcomes.count { it is Outcome.Failed }
            val skipped = outcomes.count { it is Outcome.Skipped }
            val started = outcomes.size - skipped
            if (started > 0 && failed == started) {
                throw IllegalStateException(
                    "Sync $type failed for all $failed started users ($skipped skipped)"
                )
            }

            val totals = linkedMapOf<String, Any>()
            metricKeys.forEach { totals[it] = 0 }
            outcomes.filterIsInstance<Outcome.Done>().forEach { done ->
                done.counts.forEach { (key, value) -> totals[key] = (totals[key] as Int? ?: 0) + value }
            }
            totals["failedUsers"] = failed
            totals["skippedUsers"] = skipped

            log.info("Sync run complete type={} users={} counts={}", type, users.size, totals)
            if (skipped > 0) {
                log.warn(
                    "Sync run type={} skipped {} of {} users after reaching the {}-minute limit",
                    type, skipped, users.size, maxRunMinutes
                )
            }
            totals
        }
    }

    private fun runUser(
        type: JobType,
        userId: UUID,
        deadline: Instant,
        perUser: (UUID) -> Map<String, Int>
    ): Outcome {
        if (!clock.instant().isBefore(deadline)) {
            log.debug("Sync skipped type={} userId={} (run deadline reached)", type, userId)
            return Outcome.Skipped
        }
        return try {
            Outcome.Done(perUser(userId))
        } catch (e: Exception) {
            log.warn("Sync failed type={} userId={}", type, userId, e)
            Outcome.Failed
        }
    }
}
