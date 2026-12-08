package net.ivpn.core.common.utils

/*
 IVPN Android app
 https://github.com/ivpn/android-app

 Created by Juraj Hilje.
 Copyright (c) 2026 IVPN Limited.

 This file is part of the IVPN Android app.

 The IVPN Android app is free software: you can redistribute it and/or
 modify it under the terms of the GNU General Public License as published by the Free
 Software Foundation, either version 3 of the License, or (at your option) any later version.

 The IVPN Android app is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License for more
 details.

 You should have received a copy of the GNU General Public License
 along with the IVPN Android app. If not, see <https://www.gnu.org/licenses/>.
*/

/**
 * Decides when to warn that a WireGuard connection came up without a pre-shared key, which means
 * the post-quantum key exchange did not complete (Quantum Resistance disabled).
 *
 * The warning is shown at most once per WireGuard public key, so it is not repeated on every
 * reconnect; a new key (Regenerate or rotation) that again ends up without a PSK warns again.
 * State is kept in memory only, like the iOS app.
 */
class QuantumResistanceWarning {

    private var warnedPublicKey: String? = null

    /**
     * Returns true if the warning should be shown now. Call [markShown] once it has been shown.
     */
    fun shouldWarn(isWireGuard: Boolean, presharedKey: String?, publicKey: String?): Boolean {
        if (!isWireGuard) return false
        if (!presharedKey.isNullOrEmpty()) return false
        if (publicKey.isNullOrEmpty()) return false
        return publicKey != warnedPublicKey
    }

    fun markShown(publicKey: String?) {
        warnedPublicKey = publicKey
    }
}
