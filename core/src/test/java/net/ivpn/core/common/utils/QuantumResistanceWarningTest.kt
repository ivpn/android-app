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

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuantumResistanceWarningTest {

    @Test
    fun warnsWhenWireGuardHasNoPresharedKey() {
        val warning = QuantumResistanceWarning()
        assertTrue(warning.shouldWarn(true, null, "pub1"))
        assertTrue(warning.shouldWarn(true, "", "pub1"))
    }

    @Test
    fun noWarningWithPresharedKey() {
        assertFalse(QuantumResistanceWarning().shouldWarn(true, "psk", "pub1"))
    }

    @Test
    fun noWarningForOtherProtocols() {
        assertFalse(QuantumResistanceWarning().shouldWarn(false, null, "pub1"))
    }

    @Test
    fun noWarningWithoutPublicKey() {
        val warning = QuantumResistanceWarning()
        assertFalse(warning.shouldWarn(true, null, null))
        assertFalse(warning.shouldWarn(true, null, ""))
    }

    @Test
    fun warnsOncePerPublicKey() {
        val warning = QuantumResistanceWarning()
        assertTrue(warning.shouldWarn(true, null, "pub1"))
        warning.markShown("pub1")
        assertFalse(warning.shouldWarn(true, null, "pub1"))
        assertTrue(warning.shouldWarn(true, null, "pub2"))
        warning.markShown("pub2")
        assertFalse(warning.shouldWarn(true, null, "pub2"))
    }

    @Test
    fun notMarkedUntilShown() {
        val warning = QuantumResistanceWarning()
        assertTrue(warning.shouldWarn(true, null, "pub1"))
        assertTrue(warning.shouldWarn(true, null, "pub1"))
    }
}
