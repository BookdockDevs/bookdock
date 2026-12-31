package app.bookdock.android.data.server

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsPreviewTest {
    @Test
    fun successfulEmptyPreviewSurvivesTransportFailureButNotDenialOrMutation() = runBlocking {
        val cache = MetadataReadCache<List<String>>(30_000)
        var preview: List<String>? = null
        cache.observe { preview = it }
        cache.read(false) { emptyList() }
        runCatching { cache.read(true) { throw java.io.IOException() } }
        assertEquals(emptyList<String>(), preview)
        runCatching { cache.read(true) { throw ServerException.Api(404, null, null) } }
        assertNull(preview)
        assertNull(cache.value)
        cache.store(listOf("service"))
        assertEquals(listOf("service"), preview)
        cache.invalidate(discard = false)
        assertNull(preview)
        assertEquals(listOf("service"), cache.value)
    }
}
