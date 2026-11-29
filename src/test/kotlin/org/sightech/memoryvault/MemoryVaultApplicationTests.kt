package org.sightech.memoryvault

import org.junit.jupiter.api.Test
import org.sightech.memoryvault.support.SharedPostgres
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles

@SharedPostgres
@SpringBootTest
@ActiveProfiles("test")
class MemoryVaultApplicationTests {

    @Test
    fun `application context loads`() {
        // If this passes, Spring context + DB + MCP server all wired correctly
    }
}
