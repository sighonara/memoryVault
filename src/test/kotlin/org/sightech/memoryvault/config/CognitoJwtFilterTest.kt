package org.sightech.memoryvault.config

import io.mockk.every
import io.mockk.mockk
import jakarta.servlet.FilterChain
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.sightech.memoryvault.auth.entity.User
import org.sightech.memoryvault.auth.entity.UserRole
import org.sightech.memoryvault.auth.repository.UserRepository
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder
import java.util.UUID
import io.mockk.verify
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CognitoJwtFilterTest {

    private val userRepository = mockk<UserRepository>()
    private val tokenValidator = mockk<CognitoTokenValidator>()
    private val filterChain = mockk<FilterChain>(relaxed = true)
    private lateinit var filter: CognitoJwtFilter

    @BeforeEach
    fun setUp() {
        SecurityContextHolder.clearContext()
        filter = CognitoJwtFilter(tokenValidator, userRepository)
    }

    @Test
    fun `sets security context when token is valid`() {
        val userId = UUID.randomUUID()
        val user = mockk<User> {
            every { id } returns userId
            every { role } returns UserRole.OWNER
            every { deletedAt } returns null
        }

        every { tokenValidator.validate("valid-token") } returns CognitoClaims("test@example.com")
        every { userRepository.findByEmailIgnoreCase("test@example.com") } returns user

        val request = MockHttpServletRequest()
        request.addHeader("Authorization", "Bearer valid-token")

        filter.doFilter(request, MockHttpServletResponse(), filterChain)

        val auth = SecurityContextHolder.getContext().authentication!!
        assertEquals(userId.toString(), auth.principal)
    }

    private fun authoritiesFor(dbRole: UserRole): List<String> {
        val user = mockk<User> {
            every { id } returns UUID.randomUUID()
            every { role } returns dbRole
            every { deletedAt } returns null
        }
        every { tokenValidator.validate("valid-token") } returns CognitoClaims("test@example.com")
        every { userRepository.findByEmailIgnoreCase("test@example.com") } returns user

        val request = MockHttpServletRequest()
        request.addHeader("Authorization", "Bearer valid-token")
        filter.doFilter(request, MockHttpServletResponse(), filterChain)

        return SecurityContextHolder.getContext().authentication!!.authorities.map { it.authority.orEmpty() }
    }

    @Test
    fun `authorities come from the database row when the row is VIEWER`() {
        assertEquals(listOf("ROLE_VIEWER"), authoritiesFor(UserRole.VIEWER))
    }

    @Test
    fun `authorities come from the database row when the row is OWNER`() {
        assertEquals(listOf("ROLE_OWNER"), authoritiesFor(UserRole.OWNER))
    }

    @Test
    fun `skips auth for requests without Authorization header`() {
        val request = MockHttpServletRequest()
        filter.doFilter(request, MockHttpServletResponse(), filterChain)
        assertNull(SecurityContextHolder.getContext().authentication)
    }

    @Test
    fun `skips auth when token validation fails`() {
        every { tokenValidator.validate("bad-token") } returns null

        val request = MockHttpServletRequest()
        request.addHeader("Authorization", "Bearer bad-token")

        filter.doFilter(request, MockHttpServletResponse(), filterChain)
        assertNull(SecurityContextHolder.getContext().authentication)
    }

    @Test
    fun `auto-provisions and authenticates when user not found`() {
        val newUser = User(email = "ghost@example.com", displayName = "ghost", role = UserRole.VIEWER)
        every { tokenValidator.validate("valid-token") } returns CognitoClaims("ghost@example.com")
        every { userRepository.findByEmailIgnoreCase("ghost@example.com") } returns null
        every { userRepository.save(any<User>()) } returns newUser

        val request = MockHttpServletRequest()
        request.addHeader("Authorization", "Bearer valid-token")

        filter.doFilter(request, MockHttpServletResponse(), filterChain)

        val auth = SecurityContextHolder.getContext().authentication
        assertEquals(newUser.id.toString(), auth?.principal)
    }

    private fun inactiveUser() = User(
        email = "gone@example.com", displayName = "gone", role = UserRole.VIEWER, deletedAt = Instant.now()
    )

    @Test
    fun `deactivated user gets 403 and is not provisioned`() {
        val gone = inactiveUser()
        every { tokenValidator.validate("valid-token") } returns CognitoClaims("gone@example.com")
        every { userRepository.findByEmailIgnoreCase("gone@example.com") } returns gone

        val request = MockHttpServletRequest()
        request.addHeader("Authorization", "Bearer valid-token")
        val response = MockHttpServletResponse()

        filter.doFilter(request, response, filterChain)

        assertEquals(403, response.status)
        assertEquals("""{"error":"account_inactive"}""", response.contentAsString)
        assertTrue(response.contentType!!.startsWith("application/json"))
        verify(exactly = 0) { filterChain.doFilter(any(), any()) }
        verify(exactly = 0) { userRepository.save(any<User>()) }
        assertNull(SecurityContextHolder.getContext().authentication)
    }

    @Test
    fun `concurrent provision that finds an active row authenticates as that row`() {
        val winner = User(email = "race@example.com", displayName = "race", role = UserRole.VIEWER)
        every { tokenValidator.validate("valid-token") } returns CognitoClaims("race@example.com")
        every { userRepository.findByEmailIgnoreCase("race@example.com") } returnsMany listOf(null, winner)
        every { userRepository.save(any<User>()) } throws DataIntegrityViolationException("duplicate")

        val request = MockHttpServletRequest()
        request.addHeader("Authorization", "Bearer valid-token")
        val response = MockHttpServletResponse()

        filter.doFilter(request, response, filterChain)

        assertEquals(winner.id.toString(), SecurityContextHolder.getContext().authentication!!.principal)
        verify(exactly = 1) { filterChain.doFilter(any(), any()) }
        assertEquals(200, response.status)
    }

    @Test
    fun `concurrent provision that finds a deactivated row gets 403`() {
        val gone = inactiveUser()
        every { tokenValidator.validate("valid-token") } returns CognitoClaims("gone@example.com")
        every { userRepository.findByEmailIgnoreCase("gone@example.com") } returnsMany listOf(null, gone)
        every { userRepository.save(any<User>()) } throws DataIntegrityViolationException("duplicate")

        val request = MockHttpServletRequest()
        request.addHeader("Authorization", "Bearer valid-token")
        val response = MockHttpServletResponse()

        filter.doFilter(request, response, filterChain)

        assertEquals(403, response.status)
        assertEquals("""{"error":"account_inactive"}""", response.contentAsString)
        verify(exactly = 0) { filterChain.doFilter(any(), any()) }
        assertNull(SecurityContextHolder.getContext().authentication)
    }

    @Test
    fun `concurrent provision with no row on re-fetch propagates the original exception`() {
        val original = DataIntegrityViolationException("duplicate")
        every { tokenValidator.validate("valid-token") } returns CognitoClaims("nobody@example.com")
        every { userRepository.findByEmailIgnoreCase("nobody@example.com") } returns null
        every { userRepository.save(any<User>()) } throws original

        val request = MockHttpServletRequest()
        request.addHeader("Authorization", "Bearer valid-token")

        val thrown = assertFailsWith<DataIntegrityViolationException> {
            filter.doFilter(request, MockHttpServletResponse(), filterChain)
        }
        assertSame(original, thrown)
        verify(exactly = 0) { filterChain.doFilter(any(), any()) }
    }
}
