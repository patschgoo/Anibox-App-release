package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.sync.QrCode

/**
 * The address dialog (0.36.1): when a device is listed under an address of its own (e.g. "192.168.178.26"), the user
 * says what that address is (home network, Tailscale or neither) instead of typing it again.
 */
enum class AddressRole {
    HOME, TAILSCALE, NEITHER;

    companion object {
        /** Whether [host] is an address the dialog can offer (a name like "SHIELD" isn't one). */
        fun offered(host: String): Boolean = QrCode.isIpv4(host.trim())

        /** What the two fields say [host] is now: the field that holds it, else NEITHER. */
        fun of(host: String, home: String, tailscale: String): AddressRole {
            val h = host.trim()
            return when {
                home.trim() == h -> HOME
                tailscale.trim() == h -> TAILSCALE
                else -> NEITHER
            }
        }

        /** The first guess when nothing is saved yet: 100.64/10 is Tailscale, other addresses home. */
        fun guess(host: String): AddressRole = if (Reach.isTailscale(host.trim())) TAILSCALE else HOME

        /** The two fields after the user picks [role] for [host]; the other field loses [host] but keeps anything else. */
        fun apply(role: AddressRole, host: String, home: String, tailscale: String): Pair<String, String> {
            val h = host.trim()
            val clearedHome = if (home.trim() == h) "" else home
            val clearedTs = if (tailscale.trim() == h) "" else tailscale
            return when (role) {
                HOME -> h to clearedTs
                TAILSCALE -> clearedHome to h
                NEITHER -> clearedHome to clearedTs
            }
        }
    }
}
