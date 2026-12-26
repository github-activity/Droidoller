package dev.droidoller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothReconnectTest {
    private val first = "00:00:00:00:00:01"
    private val second = "00:00:00:00:00:02"

    @Test fun triesTheLastSuccessfulHostTwicePerForegroundSession() {
        val reconnect = BluetoothReconnect(listOf(first, second)) {}
        assertEquals(first, reconnect.target(listOf(second, first)))
        assertTrue(reconnect.canRetry(first))
        assertFalse(reconnect.canRetry(second))
        assertEquals(first, reconnect.target(listOf(first, second)))
        assertFalse(reconnect.canRetry(first))
        assertNull(reconnect.target(listOf(first, second)))
        reconnect.begin()
        assertEquals(first, reconnect.target(listOf(first, second)))
    }

    @Test fun stopsRetryingAfterSuccessOrIfTheTargetIsUnpaired() {
        val reconnect = BluetoothReconnect(listOf(first, second)) {}
        assertEquals(first, reconnect.target(listOf(first, second)))
        assertNull(reconnect.target(listOf(second)))
        reconnect.connected(first)
        assertFalse(reconnect.canRetry(first))
        assertNull(reconnect.target(listOf(first, second)))
    }

    @Test fun skipsUnpairedHistoryAndDoesNotConsumeAnAttemptWhenDisabled() {
        val reconnect = BluetoothReconnect(listOf(first, second)) {}
        reconnect.enabled = false
        assertNull(reconnect.target(listOf(first, second)))
        reconnect.enabled = true
        assertNull(reconnect.target(emptyList()))
        assertEquals(second, reconnect.target(listOf(second)))
    }

    @Test fun manualDisconnectSuppressesAutomaticReconnectUntilNextSession() {
        val reconnect = BluetoothReconnect(listOf(first, second)) {}
        assertEquals(first, reconnect.target(listOf(first, second)))
        reconnect.skipForSession()
        assertFalse(reconnect.canRetry(first))
        assertNull(reconnect.target(listOf(first, second)))
        reconnect.connected(second)
        assertNull(reconnect.target(listOf(first, second)))
        reconnect.begin()
        assertEquals(second, reconnect.target(listOf(first, second)))
    }

    @Test fun savesOnlyUniqueSuccessfulHostsInMostRecentOrder() {
        var saved = emptyList<String>()
        val reconnect = BluetoothReconnect(listOf("invalid", first, first)) { saved = it }
        assertEquals(listOf(first), reconnect.recent)
        for (index in 2..7) reconnect.connected("00:00:00:00:00:0$index")
        reconnect.connected(second)
        assertEquals(listOf(second, "00:00:00:00:00:07", "00:00:00:00:00:06",
            "00:00:00:00:00:05", "00:00:00:00:00:04"), saved)
        assertEquals(saved, BluetoothReconnect(saved) {}.recent)
    }

    @Test fun manualSelectionSupersedesAnAutomaticOrEarlierManualConnection() {
        val selection = BluetoothHostSelection()
        assertTrue(selection.accepts(first))
        selection.select(second)
        assertEquals(second, selection.target)
        assertFalse(selection.allowsAutomaticConnection)
        assertFalse(selection.accepts(first))
        assertTrue(selection.accepts(second))
        selection.select(first)
        assertTrue(selection.accepts(first))
        assertFalse(selection.accepts(second))
    }

    @Test fun manualDisconnectRejectsLateCallbacksUntilNewConnectionsAreAllowed() {
        val selection = BluetoothHostSelection()
        selection.select(null)
        assertNull(selection.target)
        assertFalse(selection.allowsAutomaticConnection)
        assertFalse(selection.accepts(first))
        selection.allowConnections()
        assertTrue(selection.accepts(first))
        assertTrue(selection.allowsAutomaticConnection)
    }
}
