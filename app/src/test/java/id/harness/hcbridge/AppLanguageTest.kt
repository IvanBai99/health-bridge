package id.harness.hcbridge

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLanguageTest {
    @Test fun selectsExplicitLanguageWithoutChangingValues() {
        assertEquals("步数 123", AppLanguage.choose(false, "步数 123", "Steps 123"))
        assertEquals("Steps 123", AppLanguage.choose(true, "步数 123", "Steps 123"))
    }
}
