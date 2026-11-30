package org.sightech.memoryvault.support

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * One PostgreSQL container shared by every integration test in the JVM. It is started on first use
 * and stopped by Testcontainers' Ryuk reaper when the JVM exits.
 */
object TestPostgres {
    val container: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine").apply {
        withDatabaseName("memoryvault_test")
        withUsername("memoryvault")
        withPassword("memoryvault")
        start()
    }
}

/** Exposes the shared container as the datasource connection for a Spring test context. */
@TestConfiguration(proxyBeanMethods = false)
class TestPostgresConfig {
    @Bean
    @ServiceConnection
    fun postgresContainer(): PostgreSQLContainer = TestPostgres.container
}
