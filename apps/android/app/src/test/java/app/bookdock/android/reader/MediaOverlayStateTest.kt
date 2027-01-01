package app.bookdock.android.reader

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaOverlayStateTest {
    @Test
    fun `parses media overlay state and trims label`() {
        val state = MediaOverlayState.fromJson(
            JSONObject()
                .put("available", true)
                .put("playing", true)
                .put("loading", false)
                .put("paused", true)
                .put("label", "  Chapter One  "),
        )
        assertEquals(
            MediaOverlayState(
                available = true,
                playing = true,
                loading = false,
                paused = true,
                label = "Chapter One",
            ),
            state,
        )
    }

    @Test
    fun `missing fields default to inactive state`() {
        val state = requireNotNull(MediaOverlayState.fromJson(JSONObject()))
        assertFalse(state.available)
        assertFalse(state.playing)
        assertFalse(state.loading)
        assertFalse(state.paused)
        assertEquals("", state.label)
        assertNull(MediaOverlayState.fromJson(null))
    }

    @Test
    fun `loading state is preserved`() {
        val state = requireNotNull(
            MediaOverlayState.fromJson(
                JSONObject().put("available", true).put("loading", true).put("label", "Track"),
            ),
        )
        assertTrue(state.available)
        assertTrue(state.loading)
        assertFalse(state.playing)
        assertFalse(state.paused)
        assertEquals("Track", state.label)
    }
}
