package org.sightech.memoryvault.auth

import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import jakarta.servlet.FilterChain
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.sightech.memoryvault.auth.entity.Tier
import org.sightech.memoryvault.auth.entity.User
import org.sightech.memoryvault.auth.entity.UserRole
import org.sightech.memoryvault.auth.repository.UserRepository
import org.sightech.memoryvault.config.CognitoClaims
import org.sightech.memoryvault.config.CognitoJwtFilter
import org.sightech.memoryvault.config.CognitoTokenValidator
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder
import kotlin.test.assertEquals

class UserProvisioningTest {

    private val tokenValidator = mockk<CognitoTokenValidator>()
    private val userRepository = mockk<UserRepository>(relaxed = true)
    private val filterChain = mockk<FilterChain>(relaxed = true)
    private lateinit var filter: CognitoJwtFilter

    @BeforeEach
    fun setUp() {
        SecurityContextHolder.clearContext()
        filter = CognitoJwtFilter(tokenValidator, userRepository)
    }

    @Test
    fun `first login auto-provisions user with FREE tier and VIEWER role`() {
        val email = "newuser@example.com"
        every { tokenValidator.validate(any()) } returns CognitoClaims(email)
        every { userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email) } returns null

        val userSlot = slot<User>()
        every { userRepository.save(capture(userSlot)) } answers { userSlot.captured }

        val request = MockHttpServletRequest()
        request.addHeader("Authorization", "Bearer sometoken")

        filter.doFilter(request, MockHttpServletResponse(), filterChain)

        verify { userRepository.save(any()) }
        assertEquals(email, userSlot.captured.email)
        assertEquals(Tier.FREE, userSlot.captured.tier)
        assertEquals(UserRole.VIEWER, userSlot.captured.role)
    }

    @Test
    fun `provisioned user is VIEWER regardless of any role in the token`() {
        val email = "claimsowner@example.com"
        every { tokenValidator.validate(any()) } returns CognitoClaims(email)
        every { userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email) } returns null

        val userSlot = slot<User>()
        every { userRepository.save(capture(userSlot)) } answers { userSlot.captured }

        val request = MockHttpServletRequest()
        request.addHeader("Authorization", "Bearer sometoken")

        filter.doFilter(request, MockHttpServletResponse(), filterChain)

        assertEquals(UserRole.VIEWER, userSlot.captured.role)
        val authorities = SecurityContextHolder.getContext().authentication!!.authorities.map { it.authority }
        assertEquals(listOf("ROLE_VIEWER"), authorities)
    }

    @Test
    fun `provisioning matches an existing user regardless of email case`() {
        val existing = User(email = "Owner@Example.com", displayName = "Owner", role = UserRole.OWNER)
        every { tokenValidator.validate(any()) } returns CognitoClaims("owner@example.com")
        every { userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull("owner@example.com") } returns existing

        val request = MockHttpServletRequest()
        request.addHeader("Authorization", "Bearer sometoken")

        filter.doFilter(request, MockHttpServletResponse(), filterChain)

        verify(exactly = 0) { userRepository.save(any()) }
        assertEquals(existing.id.toString(), SecurityContextHolder.getContext().authentication!!.principal)
    }

    @Test
    fun `User default role is VIEWER`() {
        assertEquals(UserRole.VIEWER, User(email = "a@b.c", displayName = "a").role)
    }

    @Test
    fun `existing user is not re-provisioned`() {
        val email = "existing@example.com"
        val existing = User(email = email, displayName = "Existing", role = UserRole.VIEWER)
        every { tokenValidator.validate(any()) } returns CognitoClaims(email)
        every { userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email) } returns existing

        val request = MockHttpServletRequest()
        request.addHeader("Authorization", "Bearer sometoken")

        filter.doFilter(request, MockHttpServletResponse(), filterChain)

        verify(exactly = 0) { userRepository.save(any()) }
    }
}
