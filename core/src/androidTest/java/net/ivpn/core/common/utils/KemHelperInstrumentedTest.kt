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

import android.util.Log
import net.ivpn.core.rest.data.model.KemResponse
import net.ivpn.liboqs.KEMs
import net.ivpn.liboqs.KeyEncapsulation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

/**
 * [KEM] with the real liboqs build: ML-KEM-1024 + HQC-5 round trip, sizes and version.
 * The test encapsulates to the app's public keys the way the server does.
 *
 * Run: ./gradlew :core:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=net.ivpn.core.common.utils.KemHelperInstrumentedTest
 */
class KemHelperInstrumentedTest {

    /** Server side: returns (base64 ciphertext, shared secret). */
    private fun encapsulate(algorithm: KemAlgorithm, publicKeyBase64: String): Pair<String, ByteArray> {
        val server = KeyEncapsulation(algorithm.algorithmName)
        try {
            val result = server.encap_secret(Base64.getDecoder().decode(publicKeyBase64))
            return Pair(Base64.getEncoder().encodeToString(result.left), result.right)
        } finally {
            server.dispose_KEM()
        }
    }

    private fun response(vararg ciphers: Pair<KemAlgorithm, String>) =
        KemResponse(ciphers.map { KemResponse.Cipher(it.first.algorithmName, it.second) })

    private fun psk(vararg secrets: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        secrets.forEach { digest.update(it) }
        return Base64.getEncoder().encodeToString(digest.digest())
    }

    @Test
    fun liboqsVersionAndAlgorithms() {
        assertEquals("0.16.0", LiboqsKemBackend.libraryVersion)
        assertTrue(KEMs.is_KEM_enabled("ML-KEM-1024"))
        assertTrue(KEMs.is_KEM_enabled("HQC-5"))
        assertFalse(KEMs.is_KEM_enabled("Kyber1024"))
        KemAlgorithm.entries.forEach { assertTrue(it.algorithmName, KEMs.is_KEM_enabled(it.algorithmName)) }
    }

    @Test
    fun keyAndCiphertextSizes() {
        val kem = KEM()
        assertEquals(1568, Base64.getDecoder().decode(kem.getPublicKey(KemAlgorithm.MlKem1024)).size)
        assertEquals(7237, Base64.getDecoder().decode(kem.getPublicKey(KemAlgorithm.Hqc5)).size)
        assertEquals(1568, LiboqsKemBackend.ciphertextLength(KemAlgorithm.MlKem1024))
        assertEquals(14421, LiboqsKemBackend.ciphertextLength(KemAlgorithm.Hqc5))
        assertEquals("0.16.0", kem.getRequest()!!.libraryVersion)
    }

    @Test
    fun presharedKey_bothAlgorithms() {
        val start = System.nanoTime()
        val kem = KEM()
        Log.i("KemHelperTest", "KEM key generation: ${(System.nanoTime() - start) / 1_000_000} ms")

        val (mlKemCipher, mlKemSecret) = encapsulate(KemAlgorithm.MlKem1024, kem.getPublicKey(KemAlgorithm.MlKem1024)!!)
        val (hqcCipher, hqcSecret) = encapsulate(KemAlgorithm.Hqc5, kem.getPublicKey(KemAlgorithm.Hqc5)!!)
        kem.setCiphers(response(KemAlgorithm.Hqc5 to hqcCipher, KemAlgorithm.MlKem1024 to mlKemCipher))

        val decapsStart = System.nanoTime()
        assertEquals(psk(mlKemSecret, hqcSecret), kem.calculatePresharedKey())
        Log.i("KemHelperTest", "KEM decapsulation + PSK: ${(System.nanoTime() - decapsStart) / 1_000_000} ms")
    }

    @Test
    fun presharedKey_singleAlgorithm() {
        val mlKemOnly = KEM()
        val (mlKemCipher, mlKemSecret) = encapsulate(KemAlgorithm.MlKem1024, mlKemOnly.getPublicKey(KemAlgorithm.MlKem1024)!!)
        mlKemOnly.setCiphers(response(KemAlgorithm.MlKem1024 to mlKemCipher))
        assertEquals(psk(mlKemSecret), mlKemOnly.calculatePresharedKey())

        val hqcOnly = KEM()
        val (hqcCipher, hqcSecret) = encapsulate(KemAlgorithm.Hqc5, hqcOnly.getPublicKey(KemAlgorithm.Hqc5)!!)
        hqcOnly.setCiphers(response(KemAlgorithm.Hqc5 to hqcCipher))
        assertEquals(psk(hqcSecret), hqcOnly.calculatePresharedKey())
    }

    @Test
    fun presharedKey_cipherForOtherKeyPair() {
        val kem = KEM()
        val other = KEM()
        val (mlKemCipher, mlKemSecret) = encapsulate(KemAlgorithm.MlKem1024, other.getPublicKey(KemAlgorithm.MlKem1024)!!)
        val (hqcCipher, hqcSecret) = encapsulate(KemAlgorithm.Hqc5, other.getPublicKey(KemAlgorithm.Hqc5)!!)
        kem.setCiphers(response(KemAlgorithm.MlKem1024 to mlKemCipher, KemAlgorithm.Hqc5 to hqcCipher))

        val presharedKey = kem.calculatePresharedKey()
        assertNotNull(presharedKey)
        assertNotEquals(psk(mlKemSecret, hqcSecret), presharedKey)
    }

    @Test
    fun presharedKey_wrongCipherLength() {
        val kem = KEM()
        val (mlKemCipher, _) = encapsulate(KemAlgorithm.MlKem1024, kem.getPublicKey(KemAlgorithm.MlKem1024)!!)
        val truncated = Base64.getEncoder().encodeToString(Base64.getDecoder().decode(mlKemCipher).copyOf(1567))
        kem.setCiphers(response(KemAlgorithm.MlKem1024 to truncated))

        assertNull(kem.calculatePresharedKey())
    }
}
