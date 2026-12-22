package app.fujitone

import app.fujitone.core.Account
import app.fujitone.ui.pickAddedAccountId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountSwitchTest {
    private fun account(id: String, isDefault: Boolean = false) = Account(
        id = id,
        name = "$id@example.com",
        displayName = "Listener $id",
        avatarUrl = "",
        region = "TR",
        ready = true,
        isDefault = isDefault,
    )

    @Test
    fun newlyAddedAccountIsPicked() {
        val accounts = listOf(account("a", isDefault = true), account("b"))
        assertEquals("b", pickAddedAccountId(setOf("a"), "a", accounts))
    }

    @Test
    fun changedDefaultIsPickedWhenNoNewIdAppears() {
        val accounts = listOf(account("a"), account("b", isDefault = true))
        assertEquals("b", pickAddedAccountId(setOf("a", "b"), "a", accounts))
    }

    @Test
    fun nothingToSwitchToWhenListDidNotChange() {
        val accounts = listOf(account("a", isDefault = true))
        assertNull(pickAddedAccountId(setOf("a"), "a", accounts))
    }
}
