package dev.pidesk.app

import dev.pidesk.app.data.UpdateChecker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun comparesSemanticVersionsCorrectly() {
        assertTrue(UpdateChecker.isNewer("v0.2.0", "0.1.0"))
        assertTrue(UpdateChecker.isNewer("0.1.1", "0.1.0"))
        assertTrue(UpdateChecker.isNewer("1.0.0", "0.9.9"))
        assertFalse(UpdateChecker.isNewer("0.1.0", "0.1.0"))
        assertFalse(UpdateChecker.isNewer("v0.1.0", "0.2.0"))
        assertFalse(UpdateChecker.isNewer("0.1.0-beta.1", "0.1.0"))
        assertTrue(UpdateChecker.isNewer("0.1.0", "0.1.0-beta.2"))
        assertTrue(UpdateChecker.isNewer("0.1.0-beta.2", "0.1.0-beta.1"))
        assertFalse(UpdateChecker.isNewer("0.1.0-beta.2", "0.1.0"))
        assertFalse(UpdateChecker.isNewer("1.0.0+build-1", "1.0.0"))
        assertFalse(UpdateChecker.isNewer("1.0.0", "1.0.0+build-1"))
    }
}
