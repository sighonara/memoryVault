package org.sightech.memoryvault.scheduling

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.sightech.memoryvault.auth.entity.User
import org.sightech.memoryvault.auth.repository.UserRepository
import org.sightech.memoryvault.cost.service.CostService
import org.sightech.memoryvault.feed.entity.Feed
import org.sightech.memoryvault.feed.service.FeedService
import org.sightech.memoryvault.scheduling.controller.InternalSyncController
import org.sightech.memoryvault.scheduling.entity.JobStatus
import org.sightech.memoryvault.scheduling.entity.JobType
import org.sightech.memoryvault.scheduling.entity.SyncJob
import org.sightech.memoryvault.scheduling.repository.SyncJobRepository
import org.sightech.memoryvault.scheduling.service.SyncJobService
import org.sightech.memoryvault.scheduling.service.UserSyncRunner
import org.sightech.memoryvault.youtube.entity.YoutubeList
import org.sightech.memoryvault.youtube.service.SyncResult
import org.sightech.memoryvault.youtube.service.YoutubeListService
import org.springframework.context.ApplicationEventPublisher
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Optional
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class InternalSyncAllUsersTest {

    private val feedService = mockk<FeedService>()
    private val youtubeListService = mockk<YoutubeListService>()
    private val costService = mockk<CostService>()
    private val userRepository = mockk<UserRepository>()
    private val syncJobRepository = mockk<SyncJobRepository>()

    // Snapshots of every saved job, keyed by id. Values are never mutated after insertion, so a
    // poller never observes a half-updated job.
    private val jobs = ConcurrentHashMap<UUID, SyncJob>()

    private val syncJobService = SyncJobService(syncJobRepository, mockk<ApplicationEventPublisher>(relaxed = true))

    private val executors = mutableListOf<ThreadPoolTaskExecutor>()

    private val user1 = User(email = "a@example.com", displayName = "A")
    private val user2 = User(email = "b@example.com", displayName = "B")
    private val user3 = User(email = "c@example.com", displayName = "C")

    init {
        every { syncJobRepository.save(any()) } answers {
            val job = firstArg<SyncJob>()
            jobs[job.id] = copy(job)
            job
        }
        every { syncJobRepository.findById(any()) } answers {
            Optional.ofNullable(jobs[firstArg<UUID>()]?.let { copy(it) })
        }
    }

    @AfterEach
    fun shutdown() {
        executors.forEach { it.shutdown() }
        SecurityContextHolder.clearContext()
        RequestContextHolder.resetRequestAttributes()
    }

    private fun copy(job: SyncJob) = SyncJob(
        id = job.id, userId = job.userId, type = job.type, status = job.status,
        startedAt = job.startedAt, completedAt = job.completedAt, errorMessage = job.errorMessage,
        triggeredBy = job.triggeredBy, metadata = job.metadata
    )

    private fun pool(size: Int, prefix: String): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        corePoolSize = size
        maxPoolSize = size
        setThreadNamePrefix(prefix)
        initialize()
    }.also { executors.add(it) }

    private fun runner(
        maxRunMinutes: Long = 20,
        parallelism: Int = 2,
        clock: Clock = Clock.systemUTC(),
        coordinator: Executor = pool(2, "test-sync-coord-")
    ) = UserSyncRunner(
        syncJobService, userRepository, pool(parallelism, "test-sync-user-"), coordinator, maxRunMinutes, clock
    )

    private fun controller(runner: UserSyncRunner) =
        InternalSyncController(feedService, youtubeListService, costService, runner)

    private fun awaitFinished(type: JobType, count: Int = 1): List<SyncJob> {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            val done = jobs.values.filter { it.type == type && it.status in setOf(JobStatus.SUCCESS, JobStatus.FAILED) }
            if (done.size >= count) return done
            Thread.sleep(20)
        }
        fail("Timed out waiting for $count finished $type job(s); jobs=${jobs.values.map { it.status }}")
    }

    @Suppress("UNCHECKED_CAST")
    private fun metadataOf(job: SyncJob): Map<String, Any> =
        ObjectMapper().readValue(job.metadata, Map::class.java) as Map<String, Any>

    private fun result(userId: UUID, newVideos: Int): SyncResult {
        val list = YoutubeList(userId = userId, youtubeListId = "PL", url = "https://www.youtube.com/playlist?list=PL")
        return SyncResult(list, newVideos, 0, 0, 0)
    }

    @Test
    fun `feeds trigger returns 202 and the run completes for all users`() {
        every { userRepository.findAllByDeletedAtIsNull() } returns listOf(user1, user2)
        val feed = Feed(userId = user1.id, url = "https://example.com/feed")
        coEvery { feedService.refreshFeedsForUser(user1.id) } returns listOf(feed to 3)
        coEvery { feedService.refreshFeedsForUser(user2.id) } returns listOf(feed to 2, feed to 1)

        val response = controller(runner()).syncFeeds()

        assertEquals(202, response.statusCode.value())
        assertEquals("started", response.body?.get("status"))
        val job = awaitFinished(JobType.RSS_FETCH).single()
        assertEquals(JobStatus.SUCCESS, job.status)
        val metadata = metadataOf(job)
        assertEquals(3, metadata["feedsRefreshed"])
        assertEquals(6, metadata["newItems"])
        assertEquals(0, metadata["failedUsers"])
        assertEquals(0, metadata["skippedUsers"])
        coVerify(exactly = 1) { feedService.refreshFeedsForUser(user1.id) }
        coVerify(exactly = 1) { feedService.refreshFeedsForUser(user2.id) }
    }

    @Test
    fun `second trigger while running returns 409`() {
        every { userRepository.findAllByDeletedAtIsNull() } returns listOf(user1)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        coEvery { feedService.refreshFeedsForUser(user1.id) } coAnswers {
            entered.countDown()
            release.await(10, TimeUnit.SECONDS)
            emptyList()
        }
        every { youtubeListService.refreshListsForUser(user1.id) } returns emptyList()
        val controller = controller(runner())

        try {
            assertEquals(202, controller.syncFeeds().statusCode.value())
            assertTrue(entered.await(10, TimeUnit.SECONDS), "first run never reached the user")

            val second = controller.syncFeeds()
            assertEquals(409, second.statusCode.value())
            assertEquals("already_running", second.body?.get("status"))

            // A different job type is not blocked by the running feed sync.
            assertEquals(202, controller.syncYoutube().statusCode.value())
        } finally {
            release.countDown()
        }

        assertEquals(JobStatus.SUCCESS, awaitFinished(JobType.RSS_FETCH).single().status)
        assertEquals(JobStatus.SUCCESS, awaitFinished(JobType.YT_SYNC).single().status)
        coVerify(exactly = 1) { feedService.refreshFeedsForUser(user1.id) }
    }

    @Test
    fun `a finished run releases the job type for the next trigger`() {
        every { userRepository.findAllByDeletedAtIsNull() } returns listOf(user1)
        coEvery { feedService.refreshFeedsForUser(user1.id) } returns emptyList()
        val controller = controller(runner())

        assertEquals(202, controller.syncFeeds().statusCode.value())
        awaitFinished(JobType.RSS_FETCH, 1)

        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var status = controller.syncFeeds().statusCode.value()
        while (status != 202 && System.nanoTime() < deadline) {
            Thread.sleep(20)
            status = controller.syncFeeds().statusCode.value()
        }
        assertEquals(202, status)
        assertEquals(2, awaitFinished(JobType.RSS_FETCH, 2).size)
    }

    @Test
    fun `a rejected coordinator submit releases the job type`() {
        every { userRepository.findAllByDeletedAtIsNull() } returns emptyList()
        val coordinator = mockk<Executor>()
        every { coordinator.execute(any()) } throws RejectedExecutionException("full") andThenAnswer {
            firstArg<Runnable>().run()
        }
        val runner = runner(coordinator = coordinator)

        assertFailsWith<RejectedExecutionException> { runner.start(JobType.RSS_FETCH) { emptyMap() } }

        assertTrue(runner.start(JobType.RSS_FETCH) { emptyMap() })
        verify(exactly = 2) { coordinator.execute(any()) }
    }

    @Test
    fun `one failing user does not stop the others`() {
        every { userRepository.findAllByDeletedAtIsNull() } returns listOf(user1, user2)
        val feed = Feed(userId = user2.id, url = "https://example.com/feed")
        coEvery { feedService.refreshFeedsForUser(user1.id) } throws RuntimeException("boom")
        coEvery { feedService.refreshFeedsForUser(user2.id) } returns listOf(feed to 4)

        controller(runner()).syncFeeds()

        val job = awaitFinished(JobType.RSS_FETCH).single()
        assertEquals(JobStatus.SUCCESS, job.status)
        val metadata = metadataOf(job)
        assertEquals(1, metadata["feedsRefreshed"])
        assertEquals(4, metadata["newItems"])
        assertEquals(1, metadata["failedUsers"])
    }

    @Test
    fun `all users failing records FAILED`() {
        every { userRepository.findAllByDeletedAtIsNull() } returns listOf(user1, user2)
        coEvery { feedService.refreshFeedsForUser(any()) } throws RuntimeException("boom")
        every { youtubeListService.refreshListsForUser(any()) } throws RuntimeException("boom")
        val controller = controller(runner())

        controller.syncFeeds()
        controller.syncYoutube()

        assertEquals(JobStatus.FAILED, awaitFinished(JobType.RSS_FETCH).single().status)
        assertEquals(JobStatus.FAILED, awaitFinished(JobType.YT_SYNC).single().status)
    }

    @Test
    fun `users beyond the deadline are skipped and counted`() {
        every { userRepository.findAllByDeletedAtIsNull() } returns listOf(user1, user2, user3)

        controller(runner(maxRunMinutes = 0)).syncFeeds()

        val job = awaitFinished(JobType.RSS_FETCH).single()
        assertEquals(JobStatus.SUCCESS, job.status)
        val metadata = metadataOf(job)
        assertEquals(3, metadata["skippedUsers"])
        assertEquals(0, metadata["failedUsers"])
        assertEquals(0, metadata["feedsRefreshed"])
        coVerify(exactly = 0) { feedService.refreshFeedsForUser(any()) }
    }

    @Test
    fun `a run whose started users all fail is FAILED even when others were skipped`() {
        every { userRepository.findAllByDeletedAtIsNull() } returns listOf(user1, user2)
        val clock = MutableClock(Instant.parse("2026-01-01T00:00:00Z"))
        coEvery { feedService.refreshFeedsForUser(user1.id) } answers {
            clock.advance(Duration.ofMinutes(5))
            throw RuntimeException("boom")
        }

        controller(runner(maxRunMinutes = 1, parallelism = 1, clock = clock)).syncFeeds()

        assertEquals(JobStatus.FAILED, awaitFinished(JobType.RSS_FETCH).single().status)
        coVerify(exactly = 0) { feedService.refreshFeedsForUser(user2.id) }
    }

    @Test
    fun `per-user work never calls CurrentUser`() {
        every { userRepository.findAllByDeletedAtIsNull() } returns listOf(user1, user2)
        val seenAuth = CopyOnWriteArrayList<Any?>()
        val seenRequest = CopyOnWriteArrayList<Any?>()
        val seenUsers = CopyOnWriteArrayList<UUID>()
        every { youtubeListService.refreshListsForUser(any()) } answers {
            seenAuth.add(SecurityContextHolder.getContext().authentication)
            seenRequest.add(RequestContextHolder.getRequestAttributes())
            seenUsers.add(firstArg())
            listOf(result(firstArg(), 1))
        }
        // The trigger thread looks like a web request with an authenticated caller; none of that
        // reaches the per-user threads, which work only from the explicit user id.
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(UUID.randomUUID().toString(), null, emptyList())
        RequestContextHolder.setRequestAttributes(ServletRequestAttributes(MockHttpServletRequest()))

        controller(runner()).syncYoutube()

        val job = awaitFinished(JobType.YT_SYNC).single()
        assertEquals(JobStatus.SUCCESS, job.status)
        assertEquals(2, metadataOf(job)["listsSynced"])
        assertEquals(2, metadataOf(job)["newVideos"])
        assertEquals(setOf(user1.id, user2.id), seenUsers.toSet())
        seenAuth.forEach { assertNull(it) }
        seenRequest.forEach { assertNull(it) }
    }

    @Test
    fun `zero users succeeds with zero counts`() {
        every { userRepository.findAllByDeletedAtIsNull() } returns emptyList()

        controller(runner()).syncYoutube()

        val job = awaitFinished(JobType.YT_SYNC).single()
        assertEquals(JobStatus.SUCCESS, job.status)
        val metadata = metadataOf(job)
        assertEquals(0, metadata["listsSynced"])
        assertEquals(0, metadata["failedUsers"])
        assertEquals(0, metadata["skippedUsers"])
    }

    private class MutableClock(@Volatile private var now: Instant) : Clock() {
        fun advance(by: Duration) { now = now.plus(by) }
        override fun instant(): Instant = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?): Clock = this
    }
}
