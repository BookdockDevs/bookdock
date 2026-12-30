package app.bookdock.android.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictionaryLinkRewriteTest {
    @Test
    fun rewritesEntryAndSoundLinksWithoutRequiringJavaScript() {
        val html = """
            <p>
              <a data-dictionary-entry="hello &amp; world" href="#">Jump</a>
              <a href="#" data-sound-src="dict-resource://local/file?key=uk%2Fhi.mp3&amp;v=1">Play</a>
              <a href="#section1">Anchor</a>
            </p>
        """.trimIndent()

        val rewritten = rewriteDictionaryLinksForNative(html)
        assertTrue(rewritten.contains("""href="bookdock-entry://lookup?word=hello+%26+world""""))
        assertTrue(rewritten.contains("""href="bookdock-sound://play?src=dict-resource%3A%2F%2Flocal%2Ffile%3Fkey%3Duk%252Fhi.mp3%26v%3D1""""))
        assertTrue(rewritten.contains("""href="#section1""""))
        assertFalse(rewritten.contains("""href="#""""))
    }
}
