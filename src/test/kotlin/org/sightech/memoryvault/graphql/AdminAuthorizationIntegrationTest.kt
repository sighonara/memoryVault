package org.sightech.memoryvault.graphql

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.sightech.memoryvault.auth.entity.Tier
import org.sightech.memoryvault.auth.entity.User
import org.sightech.memoryvault.auth.entity.UserRole
import org.sightech.memoryvault.auth.repository.UserRepository
import org.sightech.memoryvault.auth.service.JwtService
import org.sightech.memoryvault.config.AuthorizationDenialLogger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.graphql.execution.ErrorType
import org.springframework.graphql.test.tester.HttpGraphQlTester
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.reactive.server.WebTestClient
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AdminAuthorizationIntegrationTest {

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
    lateinit var jwtService: JwtService

    @Autowired
    lateinit var userRepository: UserRepository

    @LocalServerPort
    var localPort: Int = 0

    private fun testerFor(token: String): HttpGraphQlTester =
        HttpGraphQlTester.create(
            WebTestClient.bindToServer().baseUrl("http://localhost:$localPort/graphql").build()
        ).mutate().header("Authorization", "Bearer $token").build()

    private fun viewer() = testerFor(jwtService.generateToken(UUID.randomUUID(), "viewer@test.local", "VIEWER"))

    private fun owner() = testerFor(
        jwtService.generateToken(
            UUID.fromString("00000000-0000-0000-0000-000000000001"),
            "system@memoryvault.local",
            "OWNER"
        )
    )

    @Test
    fun `viewer is forbidden from logs`() {
        viewer().document("{ logs(limit: 5) { message } }").execute()
            .errors().satisfy { assert(it[0].errorType == ErrorType.FORBIDDEN) }
    }

    @Test
    fun `viewer is forbidden from costs`() {
        viewer().document("{ costs { current { id } } }").execute()
            .errors().satisfy { assert(it[0].errorType == ErrorType.FORBIDDEN) }
    }

    @Test
    fun `viewer is forbidden from refreshCosts`() {
        viewer().document("mutation { refreshCosts { id } }").execute()
            .errors().satisfy { assert(it[0].errorType == ErrorType.FORBIDDEN) }
    }

    @Test
    fun `owner can read logs`() {
        owner().document("{ logs(limit: 5) { message } }").execute()
            .errors().verify()
    }

    @Test
    fun `viewer stats hide global storage`() {
        val response = viewer().document("{ stats { bookmarkCount storageUsedBytes } }").execute()
        response.errors().verify()
        response.path("stats.bookmarkCount").hasValue()
        response.path("stats.storageUsedBytes").valueIsNull()
    }

    @Test
    fun `owner stats include global storage`() {
        val response = owner().document("{ stats { bookmarkCount storageUsedBytes } }").execute()
        response.errors().verify()
        response.path("stats.storageUsedBytes").hasValue()
    }

    @Test
    fun `viewer can still use own data`() {
        viewer().document("{ bookmarks { id } }").execute().errors().verify()
        viewer().document("{ jobs(limit: 5) { id } }").execute().errors().verify()
    }

    private fun newTarget(): User = userRepository.save(
        User(
            email = "target-${UUID.randomUUID()}@test.local",
            displayName = "Target",
            role = UserRole.VIEWER
        )
    )

    @Test
    fun `viewer is forbidden from adminUsers`() {
        val response = viewer().document("{ adminUsers { id } }").execute()
        response.errors().satisfy { assert(it[0].errorType == ErrorType.FORBIDDEN) }
    }

    @Test
    fun `viewer is forbidden from adminSetUserTier`() {
        val target = newTarget()
        viewer().document("""mutation { adminSetUserTier(userId: "${target.id}", tier: "PRO") }""").execute()
            .errors().satisfy { assert(it[0].errorType == ErrorType.FORBIDDEN) }
        assertEquals(Tier.FREE, userRepository.findById(target.id).get().tier)
    }

    @Test
    fun `viewer is forbidden from adminSetUserActive`() {
        val target = newTarget()
        viewer().document("""mutation { adminSetUserActive(userId: "${target.id}", active: false) }""").execute()
            .errors().satisfy { assert(it[0].errorType == ErrorType.FORBIDDEN) }
        assertNull(userRepository.findById(target.id).get().deletedAt)
    }

    @Test
    fun `owner can list users and set a tier`() {
        owner().document("{ adminUsers { id email } }").execute()
            .errors().verify()
            .path("adminUsers[0].id").hasValue()

        val target = newTarget()
        owner().document("""mutation { adminSetUserTier(userId: "${target.id}", tier: "PREMIUM") }""").execute()
            .errors().verify()
            .path("adminSetUserTier").entity(Boolean::class.java).isEqualTo(true)
        assertEquals(Tier.PREMIUM, userRepository.findById(target.id).get().tier)
    }

    @Test
    fun `owner cannot deactivate their own account`() {
        val ownId = "00000000-0000-0000-0000-000000000001"
        owner().document("""mutation { adminSetUserActive(userId: "$ownId", active: false) }""").execute()
            .errors().satisfy {
                assert(it[0].errorType == ErrorType.BAD_REQUEST)
                assert(it[0].message == "You cannot deactivate your own account")
            }
        assertNull(userRepository.findById(UUID.fromString(ownId)).get().deletedAt)
    }

    @Test
    fun `owner can deactivate another user`() {
        val target = newTarget()
        owner().document("""mutation { adminSetUserActive(userId: "${target.id}", active: false) }""").execute()
            .errors().verify()
            .path("adminSetUserActive").entity(Boolean::class.java).isEqualTo(true)
        assertNotNull(userRepository.findById(target.id).get().deletedAt)
    }

    @Test
    fun `unauthenticated request to a protected path logs no denial warning`() {
        val logger = LoggerFactory.getLogger(AuthorizationDenialLogger::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            val client = WebTestClient.bindToServer().baseUrl("http://localhost:$localPort").build()
            client.get().uri("/api/some-protected-path").exchange().expectStatus().isUnauthorized
            client.post().uri("/graphql").exchange().expectStatus().isUnauthorized

            assertTrue(appender.list.none { it.formattedMessage.contains("Access denied") })
        } finally {
            logger.detachAppender(appender)
        }
    }

    @Test
    fun `denied call logs one warning with the principal and no arguments`() {
        val logger = LoggerFactory.getLogger(AuthorizationDenialLogger::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            val viewerId = UUID.randomUUID()
            val target = newTarget()
            testerFor(jwtService.generateToken(viewerId, "v2@test.local", "VIEWER"))
                .document("""mutation { adminSetUserTier(userId: "${target.id}", tier: "PRO") }""").execute()
                .errors().satisfy { assert(it[0].errorType == ErrorType.FORBIDDEN) }

            val warnings = appender.list.filter { it.level == Level.WARN && it.formattedMessage.contains(viewerId.toString()) }
            assertEquals(1, warnings.size)
            assertTrue(warnings[0].formattedMessage.contains("AdminUserResolver.adminSetUserTier"))
            assertFalse(warnings[0].formattedMessage.contains(target.id.toString()))
        } finally {
            logger.detachAppender(appender)
        }
    }
}
