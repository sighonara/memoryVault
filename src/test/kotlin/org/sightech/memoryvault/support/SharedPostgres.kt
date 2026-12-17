package org.sightech.memoryvault.support

import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.test.context.junit.jupiter.SpringExtension
import org.springframework.transaction.support.TransactionTemplate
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
        resetDatabase(dataSource)
    }

    companion object {
        private const val SNAPSHOT_SCHEMA = "test_seed_snapshot"

        /** Tables that had rows right after the migrations ran, with their copyable columns. */
        private var seededTables: Map<String, List<String>>? = null

        /**
         * Restores the database to its post-migration state. The first call (before any test has
         * written data) snapshots every table that migrations left rows in, into a side schema.
         * Every call truncates all tables except Flyway's history and copies the snapshot back, so
         * seed data added by future migrations is restored without being listed here.
         */
        @Synchronized
        fun resetDatabase(dataSource: DataSource) {
            val jdbc = JdbcTemplate(dataSource)
            val tables = jdbc.queryForList(
                "SELECT tablename FROM pg_tables WHERE schemaname = current_schema() AND tablename <> 'flyway_schema_history'",
                String::class.java
            )
            val seeded = seededTables ?: takeSnapshot(jdbc, tables).also { seededTables = it }

            // Superuser-only replica mode skips FK checks, so rows can be restored in any order.
            TransactionTemplate(DataSourceTransactionManager(dataSource)).executeWithoutResult {
                jdbc.execute("SET LOCAL session_replication_role = replica")
                if (tables.isNotEmpty()) {
                    jdbc.execute("TRUNCATE TABLE " + tables.joinToString(", ") { "\"$it\"" } + " CASCADE")
                }
                seeded.forEach { (table, columns) ->
                    val cols = columns.joinToString(", ") { "\"$it\"" }
                    jdbc.execute("INSERT INTO \"$table\" ($cols) SELECT $cols FROM $SNAPSHOT_SCHEMA.\"$table\"")
                }
            }
        }

        private fun takeSnapshot(jdbc: JdbcTemplate, tables: List<String>): Map<String, List<String>> {
            jdbc.execute("DROP SCHEMA IF EXISTS $SNAPSHOT_SCHEMA CASCADE")
            jdbc.execute("CREATE SCHEMA $SNAPSHOT_SCHEMA")
            val seeded = mutableMapOf<String, List<String>>()
            for (table in tables) {
                val count = jdbc.queryForObject("SELECT count(*) FROM \"$table\"", Long::class.java) ?: 0L
                if (count == 0L) continue
                val columns = jdbc.queryForList(
                    "SELECT column_name FROM information_schema.columns " +
                        "WHERE table_schema = current_schema() AND table_name = ? AND is_generated = 'NEVER' " +
                        "ORDER BY ordinal_position",
                    String::class.java,
                    table
                )
                val cols = columns.joinToString(", ") { "\"$it\"" }
                jdbc.execute("CREATE TABLE $SNAPSHOT_SCHEMA.\"$table\" AS SELECT $cols FROM \"$table\"")
                seeded[table] = columns
            }
            return seeded
        }
    }
}
