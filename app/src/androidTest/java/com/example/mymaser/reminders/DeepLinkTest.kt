package com.example.mymaser.reminders

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mymaser.history.Prefill
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeepLinkTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val link =
        DeepLink.OpenForm(Prefill("Fund", 1_234_567.89, "USD", isDonation = true, taxCredit = true))

    @Test
    fun anEntryToAddComesBackAsItWas() {
        assertEquals(link, link.toIntent(context).toDeepLink())
        val withoutAmount = DeepLink.OpenForm(link.prefill.copy(amount = null))
        assertEquals(withoutAmount, withoutAmount.toIntent(context).toDeepLink())
    }

    /** A notification can still be up from before the app was updated. */
    @Test
    fun anAmountFromAnOlderVersionIsRead() {
        val old = DeepLink.OpenForm(link.prefill.copy(amount = null)).toIntent(context)
            .putExtra("com.example.mymaser.AMOUNT", 19.99F)
        assertEquals(DeepLink.OpenForm(link.prefill.copy(amount = 19.99)), old.toDeepLink())
    }

    /** Any app can open the form, and the form can't show these. */
    @Test
    fun anAmountTheFormCannotShowIsLeftOut() {
        val withoutAmount = DeepLink.OpenForm(link.prefill.copy(amount = null))
        listOf(Double.POSITIVE_INFINITY, Double.NaN, -5.0, 1e300).forEach {
            val exact = withoutAmount.toIntent(context)
                .putExtra("com.example.mymaser.EXACT_AMOUNT", it)
            assertEquals("$it", withoutAmount, exact.toDeepLink())
            val old = withoutAmount.toIntent(context)
                .putExtra("com.example.mymaser.AMOUNT", it.toFloat())
            assertEquals("$it", withoutAmount, old.toDeepLink())
        }
    }
}
