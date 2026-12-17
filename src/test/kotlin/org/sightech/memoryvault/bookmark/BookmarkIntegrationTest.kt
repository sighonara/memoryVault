package org.sightech.memoryvault.bookmark

import org.junit.jupiter.api.Test
import org.sightech.memoryvault.support.AsSystemUser
import org.sightech.memoryvault.auth.CurrentUser
import org.sightech.memoryvault.bookmark.service.BookmarkService
import org.springframework.beans.factory.annotation.Autowired
import org.sightech.memoryvault.support.SharedPostgres
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@SharedPostgres
@SpringBootTest
@ActiveProfiles("test")
@AsSystemUser
class BookmarkIntegrationTest {

    @Autowired
    lateinit var bookmarkService: BookmarkService

    private val userId = CurrentUser.SYSTEM_USER_ID

    @Test
    fun `create and retrieve bookmark`() {
        val bookmark = bookmarkService.create("https://example.com", "Example Site", null)
        assertNotNull(bookmark.id)
        assertEquals("Example Site", bookmark.title)

        val found = bookmarkService.findAll(null, null)
        assert(found.any { it.id == bookmark.id })
    }

    @Test
    fun `create bookmark with tags`() {
        val bookmark = bookmarkService.create("https://kotlin.dev", "Kotlin", listOf("lang", "jvm"))
        assertEquals(2, bookmark.tags.size)

        val found = bookmarkService.findAll(null, listOf("lang"))
        assert(found.any { it.id == bookmark.id })
    }

    @Test
    fun `update tags on bookmark`() {
        val bookmark = bookmarkService.create("https://spring.io", "Spring", listOf("java"))
        val updated = bookmarkService.updateTags(bookmark.id, listOf("kotlin", "framework"))

        assertNotNull(updated)
        assertEquals(2, updated.tags.size)
        assert(updated.tags.any { it.name == "kotlin" })
        assert(updated.tags.none { it.name == "java" })
    }

    @Test
    fun `soft delete bookmark`() {
        val bookmark = bookmarkService.create("https://delete-me.com", "Delete Me", null)
        val deleted = bookmarkService.softDelete(bookmark.id)

        assertNotNull(deleted)
        assertNotNull(deleted.deletedAt)

        val found = bookmarkService.findAll(null, null)
        assert(found.none { it.id == bookmark.id })
    }

    @Test
    fun `export bookmarks as Netscape HTML`() {
        bookmarkService.create("https://export-test.com", "Export Test", listOf("test"))
        val html = bookmarkService.exportNetscapeHtml()

        assert(html.contains("<!DOCTYPE NETSCAPE-Bookmark-file-1>"))
        assert(html.contains("https://export-test.com"))
        assert(html.contains("Export Test"))
        assert(html.contains("TAGS=\"test\""))
    }

    @Test
    fun `tags are reused across bookmarks`() {
        bookmarkService.create("https://a.com", "A", listOf("shared-tag"))
        bookmarkService.create("https://b.com", "B", listOf("shared-tag"))

        val results = bookmarkService.findAll(null, listOf("shared-tag"))
        assert(results.size >= 2)
    }
}
