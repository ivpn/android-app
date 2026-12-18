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
import net.ivpn.core.rest.data.model.KemRequest
import net.ivpn.core.rest.data.model.KemResponse
import net.ivpn.core.rest.data.session.SessionNewRequestBody
import net.ivpn.core.rest.data.session.SessionNewResponse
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
        assertEquals(KemAlgorithm.Hqc5, KemAlgorithm.fromName("HQC-5"))
        assertNull(KemAlgorithm.fromName("Kyber1024"))
        assertNull(KemAlgorithm.fromName(null))
    }

    private fun json(body: Any) = JsonParser.parseString(Gson().toJson(body)).asJsonObject

    private fun response(vararg ciphers: Pair<String?, String?>) =
        KemResponse(ciphers.map { KemResponse.Cipher(it.first, it.second) })

    private fun KEM.respond(vararg ciphers: Pair<String?, String?>) = setCiphers(response(*ciphers))

    private val mlKem = KemAlgorithm.MlKem1024.algorithmName
    private val hqc = KemAlgorithm.Hqc5.algorithmName

    @Test
    fun request() {
        val kem = KEM(backend)
        val request = kem.getRequest()!!

        assertEquals("0.16.0", request.libraryVersion)
        assertEquals(listOf(mlKem, hqc), request.publicKeys.map { it.alg })
        assertEquals(kem.getPublicKey(KemAlgorithm.MlKem1024), request.publicKeys[0].key)
        assertEquals(kem.getPublicKey(KemAlgorithm.Hqc5), request.publicKeys[1].key)
        assertArrayEquals(backend.issuedSecretKeys[0], Base64.getDecoder().decode(request.publicKeys[0].key))
        assertArrayEquals(backend.issuedSecretKeys[1], Base64.getDecoder().decode(request.publicKeys[1].key))
    }

    @Test
    fun keyPairsAreUnique() {
        val first = KEM(backend)
        val second = KEM(backend)

        assertNotEquals(first.getPublicKey(KemAlgorithm.MlKem1024), second.getPublicKey(KemAlgorithm.MlKem1024))
        assertNotEquals(first.getPublicKey(KemAlgorithm.Hqc5), second.getPublicKey(KemAlgorithm.Hqc5))
    }

    private fun assertKemJson(body: Any, request: KemRequest) {
        val json = json(body)
        val kem = json.getAsJsonObject("kem")
        assertEquals("0.16.0", kem.get("library_version").asString)
        val keys = kem.getAsJsonArray("public_keys")
        assertEquals(2, keys.size())
        assertEquals(mlKem, keys[0].asJsonObject.get("alg").asString)
        assertEquals(request.publicKeys[0].key, keys[0].asJsonObject.get("key").asString)
        assertEquals(hqc, keys[1].asJsonObject.get("alg").asString)
        assertEquals(request.publicKeys[1].key, keys[1].asJsonObject.get("key").asString)
        listOf("kem_public_key1", "kem_public_key3", "kem_public_key4", "kem_library_version").forEach {
            assertFalse(it, json.has(it))
        }
    }

    @Test
    fun sessionNewRequest_sendsKemObject() {
        val request = KEM(backend).getRequest()!!
        assertKemJson(SessionNewRequestBody("user", "wg", request, false), request)
        assertKemJson(SessionNewRequestBody("user", "wg", request, false, "2fa-token"), request)
        assertKemJson(SessionNewRequestBody("user", "wg", request, false, "captcha-id", "captcha"), request)
    }

    @Test
    fun sessionNewRequest_withoutWireGuard_omitsKem() {
        assertFalse(json(SessionNewRequestBody("user", null, null, false)).has("kem"))
    }

    @Test
    fun wgSetRequest_sendsKemObject() {
        val request = KEM(backend).getRequest()!!
        assertKemJson(AddWireGuardPublicKeyRequestBody("token", "wg", request), request)
        assertKemJson(AddWireGuardPublicKeyRequestBody("token", "wg", "old-wg", request), request)
    }

    @Test
    fun request_omitsPublicKeyThatFailedToGenerate() {
        val request = KEM(FakeKemBackend(failKeyGeneration = setOf(KemAlgorithm.Hqc5))).getRequest()!!
        assertEquals(listOf(mlKem), request.publicKeys.map { it.alg })

        assertNull(KEM(FakeKemBackend(failKeyGeneration = KemAlgorithm.entries.toSet())).getRequest())
    }

    @Test
    fun kemResponse_decodedFromApi() {
        val kemJson = """{"ciphers":[{"alg":"ML-KEM-1024","cipher":"mlkem"},{"alg":"HQC-5","cipher":"hqc"}]}"""
        val sessionNew = """{"status":200,"token":"t","wireguard":{"status":200,"ip_address":"10.0.0.1","kem":$kemJson}}"""
        val wgSet = """{"status":200,"ip_address":"10.0.0.1","kem":$kemJson}"""
        for (kem in listOf(
            Gson().fromJson(sessionNew, SessionNewResponse::class.java).wireGuard.kem,
            Gson().fromJson(wgSet, AddWireGuardPublicKeyResponse::class.java).kem,
        )) {
            assertEquals(listOf(mlKem, hqc), kem.ciphers.map { it.alg })
            assertEquals(listOf("mlkem", "hqc"), kem.ciphers.map { it.cipher })
        }

        assertNull(Gson().fromJson("""{"status":200,"wireguard":{"status":200,"kem_cipher1":"kyber"}}""", SessionNewResponse::class.java).wireGuard.kem)
        assertNull(Gson().fromJson("""{"status":200,"wireguard":{"status":200},"kem":$kemJson}""", SessionNewResponse::class.java).wireGuard.kem)
        assertNull(Gson().fromJson("""{"status":200}""", AddWireGuardPublicKeyResponse::class.java).kem)
    }

    @Test
    fun presharedKey_bothAlgorithms() {
        val kem = KEM(backend)
        val (mlKemCipher, mlKemSecret) = serverCipher(kem, KemAlgorithm.MlKem1024)
        val (hqcCipher, hqcSecret) = serverCipher(kem, KemAlgorithm.Hqc5)

        kem.respond(mlKem to mlKemCipher, hqc to hqcCipher)
        val presharedKey = kem.calculatePresharedKey()

        assertEquals(psk(mlKemSecret, hqcSecret), presharedKey)
        assertEquals(32, Base64.getDecoder().decode(presharedKey).size)
    }

    @Test
    fun presharedKey_orderIsFixed() {
        val kem = KEM(backend)
        val (mlKemCipher, mlKemSecret) = serverCipher(kem, KemAlgorithm.MlKem1024)
        val (hqcCipher, hqcSecret) = serverCipher(kem, KemAlgorithm.Hqc5)

        kem.respond(hqc to hqcCipher, mlKem to mlKemCipher)

        assertEquals(psk(mlKemSecret, hqcSecret), kem.calculatePresharedKey())
    }

    @Test
    fun presharedKey_mlKemOnly() {
        val kem = KEM(backend)
        val (cipher, secret) = serverCipher(kem, KemAlgorithm.MlKem1024)
        kem.respond(mlKem to cipher)

        assertEquals(psk(secret), kem.calculatePresharedKey())
    }

    @Test
    fun presharedKey_hqcOnly() {
        val kem = KEM(backend)
        val (cipher, secret) = serverCipher(kem, KemAlgorithm.Hqc5)
        kem.respond(hqc to cipher)

        assertEquals(psk(secret), kem.calculatePresharedKey())
    }

    @Test
    fun presharedKey_noCiphers() {
        for (response in listOf(null, KemResponse(), KemResponse(emptyList()))) {
            val kem = KEM(backend)
            kem.setCiphers(response)
            assertNull(kem.calculatePresharedKey())
        }
    }

    @Test
    fun presharedKey_unexpectedAlgorithm() {
        val kem = KEM(backend)
        val (cipher, _) = serverCipher(kem, KemAlgorithm.MlKem1024)
        kem.respond(mlKem to cipher, "Kyber1024" to cipher)
        assertNull(kem.calculatePresharedKey())

        val noAlg = KEM(backend)
        noAlg.respond(mlKem to serverCipher(noAlg, KemAlgorithm.MlKem1024).first, null to cipher)
        assertNull(noAlg.calculatePresharedKey())
    }

    @Test
    fun presharedKey_duplicateAlgorithm() {
        val kem = KEM(backend)
        val (cipher, _) = serverCipher(kem, KemAlgorithm.MlKem1024)
        kem.respond(mlKem to cipher, mlKem to cipher)

        assertNull(kem.calculatePresharedKey())
    }

    @Test
    fun presharedKey_emptyCipher() {
        val kem = KEM(backend)
        kem.respond(mlKem to serverCipher(kem, KemAlgorithm.MlKem1024).first, hqc to "")
        assertNull(kem.calculatePresharedKey())

        val nullCipher = KEM(backend)
        nullCipher.respond(mlKem to serverCipher(nullCipher, KemAlgorithm.MlKem1024).first, hqc to null)
        assertNull(nullCipher.calculatePresharedKey())
    }

    @Test
    fun presharedKey_wrappedBase64() {
        val kem = KEM(backend)
        val (cipher, secret) = serverCipher(kem, KemAlgorithm.MlKem1024)
        kem.respond(mlKem to cipher.chunked(76).joinToString("\n") + "\n")

        assertEquals(psk(secret), kem.calculatePresharedKey())
    }

    @Test
    fun presharedKey_invalidBase64() {
        val kem = KEM(backend)
        val (cipher, _) = serverCipher(kem, KemAlgorithm.MlKem1024)
        kem.respond(mlKem to cipher, hqc to "not base64!")

        assertNull(kem.calculatePresharedKey())
    }

    @Test
    fun presharedKey_wrongCipherLength() {
        val kem = KEM(backend)
        val (mlKemCipher, _) = serverCipher(kem, KemAlgorithm.MlKem1024)
        val (hqcCipher, _) = serverCipher(kem, KemAlgorithm.Hqc5)
        val truncated = Base64.getEncoder().encodeToString(Base64.getDecoder().decode(hqcCipher).copyOf(100))
        kem.respond(mlKem to mlKemCipher, hqc to truncated)
        assertNull(kem.calculatePresharedKey())

        val swapped = KEM(backend)
        swapped.respond(mlKem to serverCipher(swapped, KemAlgorithm.Hqc5).first)
        assertNull(swapped.calculatePresharedKey())
    }

    @Test
    fun presharedKey_cipherForOtherKeyPair() {
        val kem = KEM(backend)
        val other = KEM(backend)
        val (cipher, secret) = serverCipher(other, KemAlgorithm.MlKem1024)
        kem.respond(mlKem to cipher)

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

        kem.respond(mlKem to mlKemCipher, hqc to Base64.getEncoder().encodeToString(ByteArray(14421)))
        assertNull(kem.calculatePresharedKey())

        val mlKemOnly = KEM(failingBackend)
        val (cipher, secret) = failingBackend.encapsulate(KemAlgorithm.MlKem1024, mlKemOnly.getPublicKey(KemAlgorithm.MlKem1024)!!)
        mlKemOnly.respond(mlKem to cipher)
        assertEquals(psk(secret), mlKemOnly.calculatePresharedKey())
        assertNotEquals(psk(mlKemSecret), psk(secret))
    }

    @Test
    fun presharedKey_newResponseReplacesOld() {
        val kem = KEM(backend)
        val (cipher, secret) = serverCipher(kem, KemAlgorithm.MlKem1024)
        kem.respond(mlKem to cipher, mlKem to cipher)
        kem.respond(mlKem to cipher)

        assertEquals(psk(secret), kem.calculatePresharedKey())
    }

    @Test
    fun presharedKey_decapsulationError() {
        val kem = KEM(backend)
        kem.respond(mlKem to serverCipher(kem, KemAlgorithm.MlKem1024).first)
        backend.failDecapsulation = true

        assertNull(kem.calculatePresharedKey())
    }

    @Test
    fun secretKeysWipedAfterUse() {
        val kem = KEM(backend)
        kem.respond(mlKem to serverCipher(kem, KemAlgorithm.MlKem1024).first, hqc to serverCipher(kem, KemAlgorithm.Hqc5).first)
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
