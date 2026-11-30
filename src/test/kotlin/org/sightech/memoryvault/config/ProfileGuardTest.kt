package org.sightech.memoryvault.config

import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProfileGuardTest {

    private fun env(vararg profiles: String) = MockEnvironment().apply {
        setActiveProfiles(*profiles)
    }

    private val webhookSecretKey = "memoryvault.billing.stripe-webhook-secret"
    private val webhookSecretMessage =
        "STRIPE_WEBHOOK_SECRET must be set to the Stripe webhook signing secret in production"

    private fun envWithSecret(secret: String?, vararg profiles: String) = env(*profiles).apply {
        if (secret != null) setProperty(webhookSecretKey, secret)
    }

    private fun assertSecretRejected(secret: String?) {
        val ex = assertFailsWith<IllegalStateException> {
            ProfileGuard.check(envWithSecret(secret, "aws", "prod"))
        }
        assertEquals(webhookSecretMessage, ex.message)
        if (!secret.isNullOrEmpty()) {
            assertFalse(ex.message!!.contains(secret))
        }
    }

    @Test
    fun `aws without prod fails`() {
        assertFailsWith<IllegalStateException> { ProfileGuard.check(env("aws")) }
    }

    @Test
    fun `prod without aws fails`() {
        assertFailsWith<IllegalStateException> { ProfileGuard.check(env("prod")) }
    }

    @Test
    fun `aws and prod ok`() {
        ProfileGuard.check(envWithSecret("whsec_abc123", "aws", "prod"))
    }

    @Test
    fun `prod with disabled secret fails`() {
        assertSecretRejected("disabled")
    }

    @Test
    fun `prod with blank secret fails`() {
        assertSecretRejected("   ")
    }

    @Test
    fun `prod with missing secret fails`() {
        assertSecretRejected(null)
    }

    @Test
    fun `prod with non-whsec value fails`() {
        assertSecretRejected("sk_live_notAWebhookSecret")
    }

    @Test
    fun `prod with whsec_ value passes`() {
        ProfileGuard.check(envWithSecret("whsec_realLookingValue", "aws", "prod"))
    }

    @Test
    fun `local with disabled passes`() {
        ProfileGuard.check(envWithSecret("disabled", "local"))
    }

    @Test
    fun `local ok`() {
        ProfileGuard.check(env("local"))
    }

    @Test
    fun `test ok`() {
        ProfileGuard.check(env("test"))
    }

    @Test
    fun `aws prod local fails`() {
        assertFailsWith<IllegalStateException> { ProfileGuard.check(env("aws", "prod", "local")) }
    }

    @Test
    fun `aws prod test fails`() {
        assertFailsWith<IllegalStateException> { ProfileGuard.check(env("aws", "prod", "test")) }
    }

    @Test
    fun `no profiles fails and names SPRING_PROFILES_ACTIVE`() {
        val ex = assertFailsWith<IllegalStateException> { ProfileGuard.check(env()) }
        assertTrue(ex.message!!.contains("SPRING_PROFILES_ACTIVE"))
    }
}
