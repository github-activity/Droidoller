package dev.droidoller

/** Recent successful hosts and the attempt budget for a foreground reconnect. */
internal class BluetoothReconnect(saved: List<String>, private val save: (List<String>) -> Unit) {
    var enabled = true
    var recent = saved.filter { ADDRESS.matches(it) }.distinct().take(MAX_HOSTS)
        private set
    private var reconnectHost: String? = null
    var attempt = 0
        private set

    fun begin() {
        reconnectHost = null
        attempt = 0
    }

    fun skipForSession() { attempt = MAX_ATTEMPTS }

    fun connected(address: String) {
        if (attempt != 0) skipForSession()
        val next = (listOf(address) + recent.filterNot { it == address }).take(MAX_HOSTS)
        if (next == recent) return
        recent = next
        save(next)
    }

    fun target(paired: List<String>): String? {
        if (!enabled || attempt >= MAX_ATTEMPTS) return null
        val host = reconnectHost ?: recent.firstOrNull { it in paired } ?: return null
        if (host !in paired) return null
        reconnectHost = host
        attempt++
        return host
    }

    fun canRetry(address: String) = enabled && reconnectHost == address && attempt in 1 until MAX_ATTEMPTS

    companion object {
        const val MAX_ATTEMPTS = 2
        private const val MAX_HOSTS = 5
        private val ADDRESS = Regex("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}", RegexOption.IGNORE_CASE)
    }
}

/** A manual selection takes precedence over reconnects and callbacks from another host. */
internal class BluetoothHostSelection {
    var target: String? = null
        private set
    var allowsAutomaticConnection = true
        private set

    fun select(address: String?) {
        target = address
        allowsAutomaticConnection = false
    }

    fun allowConnections() {
        target = null
        allowsAutomaticConnection = true
    }

    fun accepts(address: String) = allowsAutomaticConnection || address == target
}

/** Android can report a connected peer that has already been forgotten. Only an accepted peer ends startup. */
internal inline fun <Peer> finishHidRegistration(
    connectedPeers: Iterable<Peer>,
    attach: (Peer) -> Boolean,
    reconnect: () -> Boolean,
    ready: () -> Unit,
) {
    if (connectedPeers.none(attach) && !reconnect()) ready()
}
