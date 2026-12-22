package app.fujitone

import app.fujitone.ui.components.accountInitials
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountAvatarTest {
    @Test
    fun firstAndLastWordInitials() {
        assertEquals("AL", accountInitials("Ada Lovelace"))
        assertEquals("AG", accountInitials("  ada   byron  gordon "))
    }

    @Test
    fun singleWordUsesOneLetter() {
        assertEquals("A", accountInitials("ada"))
        assertEquals("", accountInitials("   "))
    }
}
