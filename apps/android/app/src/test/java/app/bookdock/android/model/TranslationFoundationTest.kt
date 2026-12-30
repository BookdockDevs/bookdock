package app.bookdock.android.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TranslationFoundationTest {
    @Test
    fun languageMapsLegacyCodes() {
        assertEquals(TranslationLanguage.SIMPLIFIED_CHINESE, TranslationLanguage.fromStoredCode("zh-CN"))
        assertEquals(TranslationLanguage.TRADITIONAL_CHINESE, TranslationLanguage.fromStoredCode("zh-TW"))
        assertEquals(TranslationLanguage.JAPANESE, TranslationLanguage.fromStoredCode("ja"))
        assertNull(TranslationLanguage.fromStoredCode("xx-YY"))
    }

    @Test
    fun modelEligibilityChecksEnabledEmbeddingAndDestinationLength() {
        val validDest = "a".repeat(64)
        val ok = InstanceAIModel("m1", "GPT", "c1", "OpenAI", "gpt-4o", "openai", validDest, enabled = true, mine = false)
        assertTrue(ok.isTranslationEligible)
        assertFalse(ok.copy(enabled = false).isTranslationEligible)
        assertFalse(ok.copy(isEmbedding = true).isTranslationEligible)
        assertFalse(ok.copy(destinationId = "short").isTranslationEligible)
        assertFalse(ok.copy(destinationId = null).isTranslationEligible)
    }

    @Test
    fun validateTextTrimsAndEnforcesBounds() {
        assertEquals("hello", ReaderTranslationValidator.validateText("  hello \n"))
        try {
            ReaderTranslationValidator.validateText("   ")
            fail("Expected InvalidInput")
        } catch (_: ReaderServiceException.InvalidInput) {}

        val tooLong = "x".repeat(ReaderTranslationValidator.MAX_CHARS + 1)
        try {
            ReaderTranslationValidator.validateText(tooLong)
            fail("Expected InvalidInput")
        } catch (_: ReaderServiceException.InvalidInput) {}
    }

    @Test
    fun consumeStreamAccumulatesDeltasAndIgnoresBlankLines() {
        val updates = mutableListOf<String>()
        val result = ReaderTranslationValidator.consumeStream(
            lines = sequenceOf(
                "",
                """{"type":"delta","text":"你"}""",
                "   ",
                """{"type":"delta","text":"好"}""",
                """{"type":"done"}""",
            ),
            onUpdate = { updates += it },
        )
        assertEquals("你好", result)
        assertEquals(listOf("你", "你好"), updates)
    }

    @Test
    fun consumeStreamRejectsErrorDoneWithoutTextTruncationAndOversize() {
        try {
            ReaderTranslationValidator.consumeStream(sequenceOf("""{"type":"done"}"""))
            fail("Expected InvalidResponse for empty done")
        } catch (_: ReaderServiceException.InvalidResponse) {}

        try {
            ReaderTranslationValidator.consumeStream(sequenceOf("""{"type":"delta","text":"partial"}"""))
            fail("Expected InvalidResponse for truncated stream")
        } catch (_: ReaderServiceException.InvalidResponse) {}

        try {
            ReaderTranslationValidator.consumeStream(sequenceOf("""{"type":"error","code":"RATE_LIMIT","message":"slow down"}"""))
            fail("Expected Instance error")
        } catch (e: ReaderServiceException.Instance) {
            assertEquals("RATE_LIMIT", e.code)
            assertEquals("slow down", e.serverMessage)
        }

        try {
            ReaderTranslationValidator.consumeStream(sequenceOf("not-json"))
            fail("Expected InvalidResponse for malformed JSON")
        } catch (_: ReaderServiceException.InvalidResponse) {}

        val huge = "a".repeat(ReaderTranslationValidator.MAX_STREAM_OUTPUT_BYTES + 1)
        try {
            ReaderTranslationValidator.consumeStream(sequenceOf("""{"type":"delta","text":"$huge"}"""))
            fail("Expected InvalidResponse for oversized output")
        } catch (_: ReaderServiceException.InvalidResponse) {}
    }

    @Test
    fun preferencesRoundTripPreservesExplicitNullModelId() {
        val prefs = TranslationPreferences(
            targetLang = "en",
            channel = TranslationChannel(kind = "ai", modelId = null),
        )
        val json = prefs.toJson()
        assertTrue(json.getJSONObject("channel").isNull("modelId"))
        val restored = TranslationPreferences.fromJson(JSONObject(json.toString()))
        assertEquals("en", restored.targetLang)
        assertNull(restored.channel.modelId)
    }
}
