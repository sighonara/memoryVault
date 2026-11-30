package org.sightech.memoryvault.scheduling.controller

import kotlinx.coroutines.runBlocking
import org.sightech.memoryvault.cost.service.CostService
import org.sightech.memoryvault.feed.service.FeedService
import org.sightech.memoryvault.scheduling.entity.JobType
import org.sightech.memoryvault.scheduling.service.UserSyncRunner
import org.sightech.memoryvault.youtube.service.YoutubeListService
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Profile
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@Profile("aws")
@RequestMapping("/api/internal/sync")
class InternalSyncController(
    private val feedService: FeedService,
    private val youtubeListService: YoutubeListService,
    private val costService: CostService,
    private val userSyncRunner: UserSyncRunner
) {

    private val log = LoggerFactory.getLogger(javaClass)

    private companion object {
        val FEED_KEYS = listOf("feedsRefreshed", "newItems")
        val YOUTUBE_KEYS = listOf("listsSynced", "newVideos", "removedVideos", "downloadSuccesses", "downloadFailures")
    }

    // The run happens in the background (UserSyncRunner); the response only says whether it
    // started. Per-user work receives an explicit user id and never resolves the caller.
    @PostMapping("/feeds")
    fun syncFeeds(): ResponseEntity<Map<String, Any>> {
        log.info("Internal trigger: feed sync")
        val started = userSyncRunner.start(JobType.RSS_FETCH, FEED_KEYS) { userId ->
            val results = runBlocking { feedService.refreshFeedsForUser(userId) }
            mapOf("feedsRefreshed" to results.size, "newItems" to results.sumOf { it.second })
        }
        return triggerResponse(started)
    }

    @PostMapping("/youtube")
    fun syncYoutube(): ResponseEntity<Map<String, Any>> {
        log.info("Internal trigger: YouTube sync")
        val started = userSyncRunner.start(JobType.YT_SYNC, YOUTUBE_KEYS) { userId ->
            val results = youtubeListService.refreshListsForUser(userId)
            mapOf(
                "listsSynced" to results.size,
                "newVideos" to results.sumOf { it.newVideos },
                "removedVideos" to results.sumOf { it.removedVideos },
                "downloadSuccesses" to results.sumOf { it.downloadSuccesses },
                "downloadFailures" to results.sumOf { it.downloadFailures }
            )
        }
        return triggerResponse(started)
    }

    private fun triggerResponse(started: Boolean): ResponseEntity<Map<String, Any>> =
        if (started) {
            ResponseEntity.status(HttpStatus.ACCEPTED).body(mapOf("status" to "started"))
        } else {
            ResponseEntity.status(HttpStatus.CONFLICT).body(mapOf("status" to "already_running"))
        }

    @PostMapping("/costs/refresh")
    fun refreshCosts(): ResponseEntity<Map<String, Any>> {
        log.info("Internal trigger: cost refresh")
        val record = costService.refreshCosts()
        return if (record != null) {
            ResponseEntity.ok(mapOf(
                "billingDate" to record.billingDate.toString(),
                "totalCostUsd" to record.totalCostUsd.toString()
            ))
        } else {
            ResponseEntity.noContent().build()
        }
    }
}
