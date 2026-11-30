package org.sightech.memoryvault.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

@Configuration
class SyncAsyncConfig {

    // Fixed-size pool for per-user sync work. The queue is left unbounded on purpose: each run
    // submits exactly one task per active user and only one run per job type is in flight, so
    // the queue never holds more than the active user count per job type.
    @Bean(name = ["syncUserExecutor"])
    fun syncUserExecutor(
        @Value("\${memoryvault.sync.user-parallelism}") parallelism: Int
    ): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        corePoolSize = parallelism
        maxPoolSize = parallelism
        setThreadNamePrefix("sync-user-")
        setWaitForTasksToCompleteOnShutdown(true)
        setAwaitTerminationSeconds(30)
        initialize()
    }

    // Runs one coordinator per job type (feeds and YouTube can run side by side). Coordinators
    // only wait on per-user work, so they live outside the per-user pool: sharing it would cost
    // a slot and deadlock at parallelism 1. Rejections propagate to the trigger.
    @Bean(name = ["syncCoordinatorExecutor"])
    fun syncCoordinatorExecutor(): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        corePoolSize = 2
        maxPoolSize = 2
        queueCapacity = 2
        setThreadNamePrefix("sync-coord-")
        setWaitForTasksToCompleteOnShutdown(true)
        setAwaitTerminationSeconds(30)
        initialize()
    }
}
