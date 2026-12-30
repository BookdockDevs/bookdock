package app.bookdock.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingGoalsContractTest {
    @Test
    fun goalsSerializeWithCanonicalServerMinutesKeys() {
        val goals = ReadingGoals(dailyMinutes = 45, weeklyMinutes = 300, yearlyBooks = 24)
        val json = goals.toJson()

        assertEquals(45, json.getInt("dailyMinutes"))
        assertEquals(300, json.getInt("weeklyMinutes"))
        assertEquals(24, json.getInt("yearlyBooks"))
        assertFalse(json.has("dailySeconds"))
        assertFalse(json.has("weeklySeconds"))
        assertFalse(json.has("yearlyBooksYear"))

        val decoded = ReadingGoals.fromJson(json)
        assertEquals(goals, decoded)
        assertEquals(45 * 60, decoded.dailySeconds)
        assertEquals(300 * 60, decoded.weeklySeconds)
        assertEquals(24, decoded.activeYearlyBooks)
        assertTrue(decoded.hasAnyGoal)
    }

    @Test
    fun nullGoalsSerializeAsExplicitJsonNullAndClearOnServer() {
        val json = ReadingGoals().toJson()
        assertTrue(json.isNull("dailyMinutes"))
        assertTrue(json.isNull("weeklyMinutes"))
        assertTrue(json.isNull("yearlyBooks"))

        val decoded = ReadingGoals.fromJson(json)
        assertNull(decoded.dailySeconds)
        assertNull(decoded.weeklySeconds)
        assertNull(decoded.activeYearlyBooks)
        assertFalse(decoded.hasAnyGoal)
    }

    @Test
    fun yearlyGoalRemainsActiveRegardlessOfCalendarYear() {
        val decoded = ReadingGoals.fromJson(
            org.json.JSONObject("""{"yearlyBooks":12,"yearlyBooksYear":2000}"""),
        )
        assertEquals(12, decoded.activeYearlyBooks)
    }
}
