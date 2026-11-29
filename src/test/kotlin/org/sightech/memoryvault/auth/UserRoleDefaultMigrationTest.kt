package org.sightech.memoryvault.auth

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
class UserRoleDefaultMigrationTest {

    companion object {
        @Container
        val postgres = PostgreSQLContainer("postgres:16-alpine").apply {
            withDatabaseName("memoryvault_test")
            withUsername("memoryvault")
            withPassword("memoryvault")
        }

        @DynamicPropertySource
        @JvmStatic
        fun configureProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", postgres::getJdbcUrl)
            registry.add("spring.datasource.username", postgres::getUsername)
            registry.add("spring.datasource.password", postgres::getPassword)
        }
    }

    @Autowired
    lateinit var jdbc: JdbcTemplate

    @Test
    fun `users role column defaults to VIEWER`() {
        val default = jdbc.queryForObject(
            "SELECT column_default FROM information_schema.columns WHERE table_name = 'users' AND column_name = 'role'",
            String::class.java
        )
        assertEquals(true, default!!.startsWith("'VIEWER'"), "unexpected default: $default")
    }

    @Test
    fun `emails differing only by case violate the unique index`() {
        val insert = "INSERT INTO users (id, email, display_name, role) VALUES (gen_random_uuid(), ?, 'x', 'VIEWER')"
        jdbc.update(insert, "CaseDup@x.com")
        assertFailsWith<DataIntegrityViolationException> { jdbc.update(insert, "casedup@x.com") }
    }
}
