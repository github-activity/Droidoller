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

    @Test fun startingAfterForgettingThePreviouslyConnectedHostReturnsToPairing() {
        val host = BluetoothHost(first, "Mac")
        val reconnect = BluetoothReconnect(emptyList()) {}
        reconnect.connected(host.address)
        reconnect.begin()
        val paired = emptyList<BluetoothHost>()
        val rejected = mutableListOf<BluetoothHost>()
        var status = BluetoothStatus(BluetoothState.STARTING)

        // The stack still reports the previous link when the registration callback arrives.
        finishHidRegistration(listOf(host), attach = { reported ->
            (reported in paired).also { if (!it) rejected += reported }
        }, reconnect = {
            reconnect.target(paired.map { it.address }) != null
        }, ready = {
            status = BluetoothStatus(BluetoothState.READY).withHosts(paired, reconnect.recent)
        })

        assertEquals(listOf(host), rejected)
        assertEquals(BluetoothState.READY, status.state)
        assertTrue(status.canManageHosts)
        assertTrue(status.recent.isEmpty())
        assertEquals(0, reconnect.attempt)
    }

    @Test fun registrationChecksAnotherAlreadyConnectedPeerAfterRejectingAStaleOne() {
        val checked = mutableListOf<String>()
        finishHidRegistration(listOf(first, second), attach = { address ->
            checked += address
            address == second
        }, reconnect = { error("A paired peer was already connected") }, ready = { error("Should publish Connected") })
        assertEquals(listOf(first, second), checked)
    }

    @Test fun registrationPublishesReadyOnlyWhenThereIsNoAutomaticConnectionInFlight() {
        val reconnect = BluetoothReconnect(listOf(first)) {}
        var ready = false
        finishHidRegistration(emptyList<String>(), attach = { error("No connected peer") }, reconnect = {
            reconnect.target(listOf(first)) != null
        }, ready = { ready = true })
        assertFalse(ready)
        assertEquals(1, reconnect.attempt)

        reconnect.skipForSession()
        finishHidRegistration(emptyList<String>(), attach = { error("No connected peer") }, reconnect = {
            reconnect.target(listOf(first)) != null
        }, ready = { ready = true })
        assertTrue(ready)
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
