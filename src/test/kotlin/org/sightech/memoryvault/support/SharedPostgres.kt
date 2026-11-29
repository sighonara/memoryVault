package org.sightech.memoryvault.support

import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.junit.jupiter.SpringExtension
import javax.sql.DataSource

/**
 * Runs an integration test class against the JVM-wide shared PostgreSQL container, and resets the
 * database to its post-migration state before the class runs so that classes do not see each
 * other's data.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@Import(TestPostgresConfig::class)
@ExtendWith(ResetDatabaseExtension::class)
annotation class SharedPostgres

class ResetDatabaseExtension : BeforeAllCallback {
    override fun beforeAll(context: ExtensionContext) {
        val dataSource = SpringExtension.getApplicationContext(context).getBean(DataSource::class.java)
        resetDatabase(JdbcTemplate(dataSource))
    }

    companion object {
        private const val SYSTEM_USER_ID = "00000000-0000-0000-0000-000000000001"

        // Seed password hash written by migration V4 for the system user.
        private const val SYSTEM_USER_PASSWORD_HASH =
            "\$2b\$12\$nDUurP9RwJl.cj36vBkDn.jRLEF/y/4V2aQ1VVJfQ05o/pcvjLXt6"

        /**
         * Truncates every table except Flyway's history, then restores the rows the migrations
         * seed: the system user and its "Subscribed" feed category.
         */
        fun resetDatabase(jdbc: JdbcTemplate) {
            val tables = jdbc.queryForList(
                "SELECT tablename FROM pg_tables WHERE schemaname = current_schema() AND tablename <> 'flyway_schema_history'",
                String::class.java
            )
            if (tables.isNotEmpty()) {
                jdbc.execute("TRUNCATE TABLE " + tables.joinToString(", ") { "\"$it\"" } + " CASCADE")
            }
            jdbc.update(
                "INSERT INTO users (id, email, password_hash, display_name, role) VALUES (?::uuid, ?, ?, ?, ?)",
                SYSTEM_USER_ID, "system@memoryvault.local", SYSTEM_USER_PASSWORD_HASH, "System", "OWNER"
            )
            jdbc.update(
                "INSERT INTO feed_categories (id, user_id, name, sort_order) VALUES (gen_random_uuid(), ?::uuid, 'Subscribed', 0)",
                SYSTEM_USER_ID
            )
        }
    }
}
