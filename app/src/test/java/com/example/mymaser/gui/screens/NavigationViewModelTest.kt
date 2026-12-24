package com.example.mymaser.gui.screens

import com.example.mymaser.reminders.AppDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationViewModelTest {

    private val navigation = NavigationViewModel()

    @Test
    fun `asking for an entry opens History on it`() {
        navigation.requestEntry(7)

        assertEquals(7, navigation.entry.value)
        assertEquals(AppDestination.History, navigation.destinationRequest.value)
        assertNull(navigation.historyFilter.value)
    }

    @Test
    fun `an entry is only opened once`() {
        navigation.requestEntry(7)
        navigation.consumeEntry()

        assertNull(navigation.entry.value)
    }
}
