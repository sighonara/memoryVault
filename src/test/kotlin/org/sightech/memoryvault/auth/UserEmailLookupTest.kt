package org.sightech.memoryvault.auth

import org.junit.jupiter.api.Test
import org.sightech.memoryvault.auth.entity.User
import org.sightech.memoryvault.auth.repository.UserRepository
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
class UserEmailLookupTest {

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
    lateinit var userRepository: UserRepository

    private fun newUser(email: String) = User(email = email, displayName = "x")

    @Test
    fun `lookup ignores ascii case`() {
        val saved = userRepository.save(newUser("lookup-i@x.com"))
        assertEquals(saved.id, userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull("LOOKUP-I@X.COM")?.id)
        assertEquals(saved.id, userRepository.findByEmailIgnoreCase("LOOKUP-I@X.COM")?.id)
    }

    @Test
    fun `lookups never match more than one row for look-alike characters`() {
        val plain = "fold-i@x.com"
        val dotless = "fold-ı@x.com"
        val long = "fold-ſ@x.com"
        val plainS = "fold-s@x.com"
        userRepository.save(newUser(plain))
        userRepository.save(newUser(plainS))
        // each insert either succeeds or is refused by the unique index; neither may break lookups
        for (email in listOf(dotless, long)) {
            try {
                userRepository.save(newUser(email))
            } catch (ex: DataIntegrityViolationException) {
                // refused by the index: acceptable
            }
        }
        for (email in listOf(plain, dotless, long, plainS)) {
            val active = userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email)
            val any = userRepository.findByEmailIgnoreCase(email)
            if (active != null) assertNotNull(any)
        }
        assertEquals(plain, userRepository.findByEmailIgnoreCase(plain)?.email)
        assertEquals(plainS, userRepository.findByEmailIgnoreCase(plainS)?.email)
    }

    @Test
    fun `soft deleted rows are found only by the unfiltered lookup`() {
        val saved = userRepository.save(newUser("gone-user@x.com"))
        saved.deletedAt = Instant.now()
        userRepository.save(saved)
        assertNull(userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull("GONE-USER@x.com"))
        assertEquals(saved.id, userRepository.findByEmailIgnoreCase("GONE-USER@x.com")?.id)
    }
}
