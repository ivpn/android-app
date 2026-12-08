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

import com.google.gson.Gson
import com.google.gson.JsonParser
import net.ivpn.core.rest.data.model.WireGuard
import net.ivpn.core.rest.data.session.SessionNewRequestBody
import net.ivpn.core.rest.data.wireguard.AddWireGuardPublicKeyRequestBody
import net.ivpn.core.rest.data.wireguard.AddWireGuardPublicKeyResponse
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * PSK logic of [KEM], with a fake KEM backend so it runs on the JVM.
 * The real liboqs round trip is in androidTest (KemHelperInstrumentedTest).
 */
class KemHelperTest {

    /**
     * Behaves like a KEM: the shared secret is SHA-256(key || ciphertext) and the public key equals
     * the secret key, so [encapsulate] (the server side) and [decapsulate] agree only for the same key pair.
     */
    private class FakeKemBackend(private val failKeyGeneration: Set<KemAlgorithm> = emptySet()) : KemBackend {
        val issuedSecretKeys = mutableListOf<ByteArray>()
        var failDecapsulation = false

        override val libraryVersion = "0.16.0"

        override fun generateKeyPair(algorithm: KemAlgorithm): Pair<ByteArray, ByteArray> {
            if (algorithm in failKeyGeneration) throw RuntimeException("Cannot generate keypair")
            val secretKey = randomBytes(32)
            issuedSecretKeys.add(secretKey)
            return Pair(secretKey.copyOf(), secretKey)
        }

        override fun ciphertextLength(algorithm: KemAlgorithm) = when (algorithm) {
            KemAlgorithm.MlKem1024 -> 1568
            KemAlgorithm.Hqc5 -> 14421
        }

        override fun decapsulate(algorithm: KemAlgorithm, secretKey: ByteArray, ciphertext: ByteArray): ByteArray {
            if (failDecapsulation) throw RuntimeException("Cannot decapsulate secret")
            return sha256(secretKey, ciphertext)
        }

        /** Server side: returns (base64 ciphertext, shared secret). */
        fun encapsulate(algorithm: KemAlgorithm, publicKeyBase64: String): Pair<String, ByteArray> {
            val ciphertext = randomBytes(ciphertextLength(algorithm))
            val publicKey = Base64.getDecoder().decode(publicKeyBase64)
            return Pair(Base64.getEncoder().encodeToString(ciphertext), sha256(publicKey, ciphertext))
        }
    }

    private val backend = FakeKemBackend()

    private fun serverCipher(kem: KEM, algorithm: KemAlgorithm) =
        backend.encapsulate(algorithm, kem.getPublicKey(algorithm)!!)

    private fun psk(vararg secrets: ByteArray) = Base64.getEncoder().encodeToString(sha256(*secrets))

    @Test
    fun algorithmOrder() {
        assertEquals(listOf(KemAlgorithm.MlKem1024, KemAlgorithm.Hqc5), KemAlgorithm.entries)
        assertEquals("ML-KEM-1024", KemAlgorithm.MlKem1024.algorithmName)
        assertEquals("HQC-5", KemAlgorithm.Hqc5.algorithmName)
    }

    @Test
    fun publicKeys() {
        val kem = KEM(backend)
        val keys = kem.getPublicKeys()

        assertEquals(kem.getPublicKey(KemAlgorithm.MlKem1024), keys.mlKem1024)
        assertEquals(kem.getPublicKey(KemAlgorithm.Hqc5), keys.hqc5)
        assertEquals("0.16.0", keys.libraryVersion)
        assertArrayEquals(backend.issuedSecretKeys[0], Base64.getDecoder().decode(keys.mlKem1024))
        assertArrayEquals(backend.issuedSecretKeys[1], Base64.getDecoder().decode(keys.hqc5))
    }

    @Test
    fun keyPairsAreUnique() {
        val first = KEM(backend)
        val second = KEM(backend)

        assertNotEquals(first.getPublicKey(KemAlgorithm.MlKem1024), second.getPublicKey(KemAlgorithm.MlKem1024))
        assertNotEquals(first.getPublicKey(KemAlgorithm.Hqc5), second.getPublicKey(KemAlgorithm.Hqc5))
    }

    @Test
    fun sessionNewRequest_sendsNewFields() {
        val keys = KEM(backend).getPublicKeys()
        val json = JsonParser.parseString(Gson().toJson(SessionNewRequestBody("user", "wg", keys, false))).asJsonObject

        assertEquals(keys.mlKem1024, json.get("kem_public_key3").asString)
        assertEquals(keys.hqc5, json.get("kem_public_key4").asString)
        assertEquals("0.16.0", json.get("kem_library_version").asString)
        assertFalse(json.has("kem_public_key1"))
    }

    @Test
    fun sessionNewRequestWithCaptcha_sendsLibraryVersion() {
        val keys = KEM(backend).getPublicKeys()
        val body = SessionNewRequestBody("user", "wg", keys, false, "captcha-id", "captcha")
        val json = JsonParser.parseString(Gson().toJson(body)).asJsonObject

        assertEquals("0.16.0", json.get("kem_library_version").asString)
        assertTrue(json.has("kem_public_key3"))
        assertTrue(json.has("kem_public_key4"))
    }

    @Test
    fun wgSetRequest_sendsNewFields() {
        val keys = KEM(backend).getPublicKeys()
        for (body in listOf(
            AddWireGuardPublicKeyRequestBody("token", "wg", keys),
            AddWireGuardPublicKeyRequestBody("token", "wg", "old-wg", keys),
        )) {
            val json = JsonParser.parseString(Gson().toJson(body)).asJsonObject
            assertEquals(keys.mlKem1024, json.get("kem_public_key3").asString)
            assertEquals(keys.hqc5, json.get("kem_public_key4").asString)
            assertEquals("0.16.0", json.get("kem_library_version").asString)
            assertFalse(json.has("kem_public_key1"))
        }
    }

    @Test
    fun request_omitsPublicKeyThatFailedToGenerate() {
        val keys = KEM(FakeKemBackend(failKeyGeneration = setOf(KemAlgorithm.Hqc5))).getPublicKeys()
        val json = JsonParser.parseString(Gson().toJson(AddWireGuardPublicKeyRequestBody("token", "wg", keys))).asJsonObject

        assertTrue(json.has("kem_public_key3"))
        assertFalse(json.has("kem_public_key4"))
    }

    @Test
    fun kemCiphers_decodedFromApi() {
        val session = Gson().fromJson("""{"status":200,"kem_cipher3":"mlkem","kem_cipher4":"hqc"}""", WireGuard::class.java)
        assertEquals("mlkem", session.kemCipher3)
        assertEquals("hqc", session.kemCipher4)

        val wgSet = Gson().fromJson("""{"status":200,"kem_cipher3":"mlkem","kem_cipher4":"hqc"}""", AddWireGuardPublicKeyResponse::class.java)
        assertEquals("mlkem", wgSet.kemCipher3)
        assertEquals("hqc", wgSet.kemCipher4)

        val none = Gson().fromJson("""{"status":200,"kem_cipher1":"kyber"}""", WireGuard::class.java)
        assertNull(none.kemCipher3)
        assertNull(none.kemCipher4)
    }

    @Test
    fun presharedKey_bothAlgorithms() {
        val kem = KEM(backend)
        val (mlKemCipher, mlKemSecret) = serverCipher(kem, KemAlgorithm.MlKem1024)
        val (hqcCipher, hqcSecret) = serverCipher(kem, KemAlgorithm.Hqc5)

        kem.setCiphers(mlKemCipher, hqcCipher)
        val presharedKey = kem.calculatePresharedKey()

        assertEquals(psk(mlKemSecret, hqcSecret), presharedKey)
        assertEquals(32, Base64.getDecoder().decode(presharedKey).size)
    }

    @Test
    fun presharedKey_orderIsFixed() {
        val kem = KEM(backend)
        val (mlKemCipher, mlKemSecret) = serverCipher(kem, KemAlgorithm.MlKem1024)
        val (hqcCipher, hqcSecret) = serverCipher(kem, KemAlgorithm.Hqc5)

        kem.setCipher(KemAlgorithm.Hqc5, hqcCipher)
        kem.setCipher(KemAlgorithm.MlKem1024, mlKemCipher)

        assertEquals(psk(mlKemSecret, hqcSecret), kem.calculatePresharedKey())
    }

    @Test
    fun presharedKey_mlKemOnly() {
        val kem = KEM(backend)
        val (cipher, secret) = serverCipher(kem, KemAlgorithm.MlKem1024)
        kem.setCiphers(cipher, null)

        assertEquals(psk(secret), kem.calculatePresharedKey())
    }

    @Test
    fun presharedKey_hqcOnly() {
        val kem = KEM(backend)
        val (cipher, secret) = serverCipher(kem, KemAlgorithm.Hqc5)
        kem.setCiphers("", cipher)

        assertEquals(psk(secret), kem.calculatePresharedKey())
    }

    @Test
    fun presharedKey_noCiphers() {
        val kem = KEM(backend)
        kem.setCiphers(null, null)
        assertNull(kem.calculatePresharedKey())

        val blank = KEM(backend)
        blank.setCiphers("", "  ")
        assertNull(blank.calculatePresharedKey())
    }

    @Test
    fun presharedKey_wrappedBase64() {
        val kem = KEM(backend)
        val (cipher, secret) = serverCipher(kem, KemAlgorithm.MlKem1024)
        kem.setCiphers(cipher.chunked(76).joinToString("\n") + "\n", null)

        assertEquals(psk(secret), kem.calculatePresharedKey())
    }

    @Test
    fun presharedKey_invalidBase64() {
        val kem = KEM(backend)
        val (cipher, _) = serverCipher(kem, KemAlgorithm.MlKem1024)
        kem.setCiphers(cipher, "not base64!")

        assertNull(kem.calculatePresharedKey())
    }

    @Test
    fun presharedKey_wrongCipherLength() {
        val kem = KEM(backend)
        val (mlKemCipher, _) = serverCipher(kem, KemAlgorithm.MlKem1024)
        val (hqcCipher, _) = serverCipher(kem, KemAlgorithm.Hqc5)
        val truncated = Base64.getEncoder().encodeToString(Base64.getDecoder().decode(hqcCipher).copyOf(100))
        kem.setCiphers(mlKemCipher, truncated)
        assertNull(kem.calculatePresharedKey())

        val swapped = KEM(backend)
        swapped.setCiphers(serverCipher(swapped, KemAlgorithm.Hqc5).first, null)
        assertNull(swapped.calculatePresharedKey())
    }

    @Test
    fun presharedKey_cipherForOtherKeyPair() {
        val kem = KEM(backend)
        val other = KEM(backend)
        val (cipher, secret) = serverCipher(other, KemAlgorithm.MlKem1024)
        kem.setCiphers(cipher, null)

        val presharedKey = kem.calculatePresharedKey()
        assertNotNull(presharedKey)
        assertNotEquals(psk(secret), presharedKey)
    }

    @Test
    fun presharedKey_cipherWithoutKeyPair() {
        val failingBackend = FakeKemBackend(failKeyGeneration = setOf(KemAlgorithm.Hqc5))
        val kem = KEM(failingBackend)
        assertNull(kem.getPublicKey(KemAlgorithm.Hqc5))
        val (mlKemCipher, mlKemSecret) = failingBackend.encapsulate(KemAlgorithm.MlKem1024, kem.getPublicKey(KemAlgorithm.MlKem1024)!!)

        kem.setCiphers(mlKemCipher, Base64.getEncoder().encodeToString(ByteArray(14421)))
        assertNull(kem.calculatePresharedKey())

        val mlKemOnly = KEM(failingBackend)
        val (cipher, secret) = failingBackend.encapsulate(KemAlgorithm.MlKem1024, mlKemOnly.getPublicKey(KemAlgorithm.MlKem1024)!!)
        mlKemOnly.setCiphers(cipher, null)
        assertEquals(psk(secret), mlKemOnly.calculatePresharedKey())
        assertNotEquals(psk(mlKemSecret), psk(secret))
    }

    @Test
    fun presharedKey_decapsulationError() {
        val kem = KEM(backend)
        kem.setCiphers(serverCipher(kem, KemAlgorithm.MlKem1024).first, null)
        backend.failDecapsulation = true

        assertNull(kem.calculatePresharedKey())
    }

    @Test
    fun secretKeysWipedAfterUse() {
        val kem = KEM(backend)
        kem.setCiphers(serverCipher(kem, KemAlgorithm.MlKem1024).first, serverCipher(kem, KemAlgorithm.Hqc5).first)
        assertNotNull(kem.calculatePresharedKey())

        backend.issuedSecretKeys.forEach { key -> assertTrue(key.all { it == 0.toByte() }) }
        // The instance is single-use: the keys are gone.
        assertNull(kem.calculatePresharedKey())
    }

    @Test
    fun libraryVersion_failureGivesEmptyString() {
        val kem = KEM(object : KemBackend by backend {
            override val libraryVersion: String get() = throw UnsatisfiedLinkError("no liboqs")
        })
        assertEquals("", kem.libraryVersion)
    }

    companion object {
        private val random = SecureRandom()

        private fun randomBytes(size: Int) = ByteArray(size).also { random.nextBytes(it) }

        private fun sha256(vararg parts: ByteArray): ByteArray {
            val digest = MessageDigest.getInstance("SHA-256")
            parts.forEach { digest.update(it) }
            return digest.digest()
        }
    }
}
