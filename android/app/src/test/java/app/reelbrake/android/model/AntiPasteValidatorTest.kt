package app.reelbrake.android.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AntiPasteValidatorTest {

    @Test
    fun rejectsMultiCharacterClipboardPasteButAllowsTypingAndSpaces() {
        // Single character and spacebar inputs pass
        assertFalse(AntiPasteValidator.isBulkPaste(1))
        assertFalse(AntiPasteValidator.isBulkPaste(2))

        // Clipboard chip or Ctrl+V bulk paste rejected
        assertTrue(AntiPasteValidator.isBulkPaste(3))
        assertTrue(AntiPasteValidator.isBulkPaste(58))
    }

    @Test
    fun matchesFullSentenceCaseInsensitivelyWithSpaces() {
        val phrase = "I am choosing to keep scrolling instead of my real priorities"
        assertTrue(AntiPasteValidator.isPrefixMatch("I am choosing ", phrase))
        assertFalse(AntiPasteValidator.matchesPhrase("I am choosing ", phrase))
        assertTrue(AntiPasteValidator.matchesPhrase(phrase.lowercase(), phrase))
        assertFalse(AntiPasteValidator.isPrefixMatch("I am chosing", phrase))
    }
}
