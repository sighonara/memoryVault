package org.sightech.memoryvault.scheduling.controller

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.sightech.memoryvault.cost.service.CostService
import org.sightech.memoryvault.feed.entity.Feed
import org.sightech.memoryvault.feed.service.FeedService
import org.sightech.memoryvault.scheduling.entity.JobStatus
import org.sightech.memoryvault.scheduling.entity.JobType
import org.sightech.memoryvault.scheduling.entity.SyncJob
import org.sightech.memoryvault.scheduling.entity.TriggerSource
import org.sightech.memoryvault.scheduling.service.SyncJobService
import org.sightech.memoryvault.scheduling.service.UserSyncRunner
import org.sightech.memoryvault.youtube.entity.YoutubeList
import org.sightech.memoryvault.youtube.service.SyncResult
import org.sightech.memoryvault.youtube.service.YoutubeListService
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class InternalSyncControllerTest {

    private val feedService = mockk<FeedService>()
    private val youtubeListService = mockk<YoutubeListService>()
    private val costService = mockk<CostService>()
    private val runner = mockk<UserSyncRunner>()
    private val controller = InternalSyncController(feedService, youtubeListService, costService, runner)

    @Test
    fun `syncFeeds returns 202 started when the run is submitted`() {
        every { runner.start(JobType.RSS_FETCH, any(), any()) } returns true

        val response = controller.syncFeeds()

        assertEquals(202, response.statusCode.value())
        assertEquals(mapOf("status" to "started"), response.body)
    }

    @Test
    fun `syncFeeds returns 409 already_running when a feed run is in progress`() {
        every { runner.start(JobType.RSS_FETCH, any(), any()) } returns false

        val response = controller.syncFeeds()

        assertEquals(409, response.statusCode.value())
        assertEquals(mapOf("status" to "already_running"), response.body)
    }

    @Test
    fun `syncYoutube returns 202 or 409 from the runner`() {
        every { runner.start(JobType.YT_SYNC, any(), any()) } returnsMany listOf(true, false)

        assertEquals(202, controller.syncYoutube().statusCode.value())
        assertEquals(409, controller.syncYoutube().statusCode.value())
    }

    @Test
    fun `feed per-user work refreshes that user's feeds and reports counts`() {
        val userId = UUID.randomUUID()
        val feed = Feed(id = UUID.randomUUID(), userId = userId, url = "https://example.com/feed")
        coEvery { feedService.refreshFeedsForUser(userId) } returns listOf(feed to 3, feed to 2)
        val perUser = slot<(UUID) -> Map<String, Int>>()
        every { runner.start(JobType.RSS_FETCH, any(), capture(perUser)) } returns true

        controller.syncFeeds()

        assertEquals(mapOf("feedsRefreshed" to 2, "newItems" to 5), perUser.captured.invoke(userId))
    }

    @Test
    fun `youtube per-user work refreshes that user's lists and reports counts`() {
        val userId = UUID.randomUUID()
        val list = YoutubeList(
            id = UUID.randomUUID(),
            userId = userId,
            youtubeListId = "PL1",
            url = "https://www.youtube.com/playlist?list=PL1"
        )
        val result = SyncResult(list = list, newVideos = 4, removedVideos = 1, downloadSuccesses = 3, downloadFailures = 1)
        every { youtubeListService.refreshListsForUser(userId) } returns listOf(result, result)
        val perUser = slot<(UUID) -> Map<String, Int>>()
        every { runner.start(JobType.YT_SYNC, any(), capture(perUser)) } returns true

        controller.syncYoutube()

        assertEquals(
            mapOf(
                "listsSynced" to 2, "newVideos" to 8, "removedVideos" to 2,
                "downloadSuccesses" to 6, "downloadFailures" to 2
            ),
            perUser.captured.invoke(userId)
        )
    }

    @Test
    fun `runTracked records success on happy path`() {
        // Lightweight check that the service-level contract the runner depends on
        // (start -> task -> success, rethrow on failure) is honored by SyncJobService.
        val repo = mockk<org.sightech.memoryvault.scheduling.repository.SyncJobRepository>()
        val publisher = mockk<org.springframework.context.ApplicationEventPublisher>(relaxed = true)
        val service = SyncJobService(repo, publisher)
        val startedJob = SyncJob(userId = UUID.randomUUID(), type = JobType.RSS_FETCH, triggeredBy = TriggerSource.SCHEDULED).apply {
            status = JobStatus.RUNNING
        }
        every { repo.save(any()) } returnsMany listOf(startedJob, startedJob) andThen startedJob
        every { repo.findById(startedJob.id) } returns java.util.Optional.of(startedJob)

        val metadata = service.runTracked(JobType.RSS_FETCH, TriggerSource.SCHEDULED, UUID.randomUUID()) {
            mapOf("count" to 1)
        }

        assertEquals(1, metadata?.get("count"))
        verify(atLeast = 2) { repo.save(any()) }
    }

    @Test
    fun `runTracked records failure and rethrows`() {
        val repo = mockk<org.sightech.memoryvault.scheduling.repository.SyncJobRepository>()
        val publisher = mockk<org.springframework.context.ApplicationEventPublisher>(relaxed = true)
        val service = SyncJobService(repo, publisher)
        val startedJob = SyncJob(userId = UUID.randomUUID(), type = JobType.YT_SYNC, triggeredBy = TriggerSource.SCHEDULED).apply {
            status = JobStatus.RUNNING
        }
        every { repo.save(any()) } returns startedJob
        every { repo.findById(startedJob.id) } returns java.util.Optional.of(startedJob)

        val ex = assertFailsWith<IllegalStateException> {
            service.runTracked(JobType.YT_SYNC, TriggerSource.SCHEDULED, UUID.randomUUID()) {
                throw IllegalStateException("boom")
            }
        }

        assertEquals("boom", ex.message)
        assertTrue(startedJob.status == JobStatus.FAILED)
    }
}
