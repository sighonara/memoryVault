package org.sightech.memoryvault.auth

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.sightech.memoryvault.auth.dto.LoginRequest
import org.sightech.memoryvault.support.SharedPostgres
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.reactive.server.WebTestClient

@SharedPostgres
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AuthIntegrationTest {

    @LocalServerPort
    private var port: Int = 0

    private lateinit var webTestClient: WebTestClient

    @BeforeEach
    fun setup() {
        webTestClient = WebTestClient.bindToServer()
            .baseUrl("http://localhost:$port")
            .build()
    }

    @Test
    fun `login with valid credentials returns JWT token`() {
        webTestClient.post()
            .uri("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(LoginRequest("system@memoryvault.local", "memoryvault"))
            .exchange()
            .expectStatus().isOk
            .expectBody()
            .jsonPath("$.token").isNotEmpty
            .jsonPath("$.email").isEqualTo("system@memoryvault.local")
            .jsonPath("$.role").isEqualTo("OWNER")
    }

    @Test
    fun `login with wrong password returns 401`() {
        webTestClient.post()
            .uri("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(LoginRequest("system@memoryvault.local", "wrongpassword"))
            .exchange()
            .expectStatus().isUnauthorized
    }

    @Test
    fun `login with unknown email returns 401`() {
        webTestClient.post()
            .uri("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(LoginRequest("nobody@example.com", "memoryvault"))
            .exchange()
            .expectStatus().isUnauthorized
    }
}
