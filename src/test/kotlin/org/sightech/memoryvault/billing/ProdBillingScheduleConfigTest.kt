package org.sightech.memoryvault.billing

import org.junit.jupiter.api.Test
import org.springframework.scheduling.support.CronExpression
import java.util.Properties
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The grace-period video purge is scheduled in-process by SpringJobScheduler and defaults to
 * "-" (disabled) in application.properties — the same gap that left Phase 10's backup jobs off
 * in prod. Without this, cancelled users' video files are never deleted. This guards the prod
 * schedule.
 */
class ProdBillingScheduleConfigTest {

    private val prodProperties = Properties().apply {
        val stream = ProdBillingScheduleConfigTest::class.java.classLoader.getResourceAsStream("application-prod.properties")
        assertNotNull(stream, "application-prod.properties must be on the classpath")
        stream.use { load(it) }
    }

    @Test
    fun `video purge job is enabled in prod daily at 04_00 UTC`() {
        val key = "memoryvault.billing.video-purge-cron"
        val value = prodProperties.getProperty(key)
        assertNotNull(value, "$key must be set in application-prod.properties")
        assertTrue(value != "-", "$key must not be disabled (\"-\") in prod")
        CronExpression.parse(value) // throws if not a valid Spring cron expression
        assertEquals("0 0 4 * * *", value)
    }

    @Test
    fun `video purge never shares a run time with backup upload or health check`() {
        // Purge deletes video files; backup upload streams them. Keep them apart so a purge
        // never deletes a file mid-upload, and so three jobs never queue on the 2-thread pool.
        val purge = CronExpression.parse(prodProperties.getProperty("memoryvault.billing.video-purge-cron"))
        val others = listOf("memoryvault.backup.upload-cron", "memoryvault.backup.health-check-cron")
            .map { CronExpression.parse(prodProperties.getProperty(it)) }

        var t = java.time.ZonedDateTime.parse("2026-01-01T00:00:00Z").minusSeconds(1)
        repeat(30) {
            t = purge.next(t)!!
            val purgeRun = t
            others.forEach { other ->
                val next = other.next(purgeRun.minusSeconds(1))!!
                assertTrue(next != purgeRun, "purge at $purgeRun collides with another job")
            }
        }
    }
}
