package app.momently.media

import kotlin.test.Test
import kotlin.test.assertFailsWith

class MovieValidationTest {
    @Test
    fun aTitleIsEnough() {
        validateMovie("远岸", null, null)
        assertFailsWith<IllegalArgumentException> { validateMovie(" \t\u3000", 2026, 8) }
    }

    @Test
    fun aKnownYearMustFitFourDigitsAndBePositive() {
        for (year in listOf(1, 9999)) validateMovie("Film", year, null)
        for (year in listOf(0, -1, 10000)) {
            assertFailsWith<IllegalArgumentException> { validateMovie("Film", year, null) }
        }
    }

    @Test
    fun editsAndCreationShareTheSameRatingScale() {
        validateRating(null)
        for (rating in 0..20) validateRating(rating)
        for (rating in listOf(-1, 21)) {
            assertFailsWith<IllegalArgumentException> { validateRating(rating) }
            assertFailsWith<IllegalArgumentException> { validateMovie("Film", null, rating) }
        }
    }
}
