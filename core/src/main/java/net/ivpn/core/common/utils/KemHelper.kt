package net.ivpn.core.common.utils

/*
 IVPN Android app
 https://github.com/ivpn/android-app

 Created by Juraj Hilje.
 Copyright (c) 2023 IVPN Limited.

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

import net.ivpn.core.rest.data.model.KemPublicKeys
import net.ivpn.liboqs.KEMs
import net.ivpn.liboqs.KeyEncapsulation
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.util.Base64
import java.util.EnumMap

/**
 * Post-quantum KEMs used to agree the WireGuard pre-shared key (PSK).
 *
 * Declaration order is the PSK hash order: PSK = SHA-256(ML-KEM secret || HQC secret),
 * the same order the server uses. [algorithmName] is the liboqs name.
 */
enum class KemAlgorithm(val algorithmName: String) {
    /** ML-KEM-1024 (FIPS 203). API fields `kem_public_key3` / `kem_cipher3`. */
    MlKem1024("ML-KEM-1024"),

    /** HQC-5 (HQC-256). API fields `kem_public_key4` / `kem_cipher4`. */
    Hqc5("HQC-5"),
}

/**
 * Crypto operations behind [KEM]. [LiboqsKemBackend] in the app; a fake in unit tests.
 */
interface KemBackend {
    val libraryVersion: String

    /** Returns (public key, secret key). Throws on failure. */
    fun generateKeyPair(algorithm: KemAlgorithm): Pair<ByteArray, ByteArray>

    fun ciphertextLength(algorithm: KemAlgorithm): Int

    /** Returns the shared secret. Throws on failure. */
    fun decapsulate(algorithm: KemAlgorithm, secretKey: ByteArray, ciphertext: ByteArray): ByteArray
}

object LiboqsKemBackend : KemBackend {

    override val libraryVersion: String by lazy { KEMs.get_liboqs_version() }

    override fun generateKeyPair(algorithm: KemAlgorithm): Pair<ByteArray, ByteArray> {
        return withKem(algorithm, null) { kem ->
            val publicKey = kem.generate_keypair().copyOf()
            // export_secret_key() returns the internal array, which dispose_KEM() wipes.
            val secretKey = kem.export_secret_key().copyOf()
            Pair(publicKey, secretKey)
        }
    }

    override fun ciphertextLength(algorithm: KemAlgorithm): Int {
        return withKem(algorithm, null) { kem -> kem.ciphertext_length().toInt() }
    }

    override fun decapsulate(algorithm: KemAlgorithm, secretKey: ByteArray, ciphertext: ByteArray): ByteArray {
        return withKem(algorithm, secretKey) { kem -> kem.decap_secret(ciphertext) }
    }

    private fun <T> withKem(algorithm: KemAlgorithm, secretKey: ByteArray?, block: (KeyEncapsulation) -> T): T {
        val kem = KeyEncapsulation(algorithm.algorithmName, secretKey)
        try {
            return block(kem)
        } finally {
            // Wipes the wrapper's copy of the secret key and frees the native OQS_KEM.
            kem.dispose_KEM()
        }
    }
}

/**
 * One post-quantum key exchange for a WireGuard key upload (`session/new` or `session/wg/set`).
 *
 * The constructor generates a key pair for each [KemAlgorithm]. Send [getPublicKey] and
 * [libraryVersion] to the API, pass the returned ciphertexts to [setCipher], then call
 * [calculatePresharedKey] once. Secret keys are wiped after that call.
 */
class KEM @JvmOverloads constructor(private val backend: KemBackend = LiboqsKemBackend) {

    private val secretKeys = EnumMap<KemAlgorithm, ByteArray>(KemAlgorithm::class.java)
    private val publicKeys = EnumMap<KemAlgorithm, String>(KemAlgorithm::class.java)
    private val ciphers = EnumMap<KemAlgorithm, String>(KemAlgorithm::class.java)

    init {
        for (algorithm in KemAlgorithm.entries) {
            try {
                val (publicKey, secretKey) = backend.generateKeyPair(algorithm)
                publicKeys[algorithm] = Base64.getEncoder().encodeToString(publicKey)
                secretKeys[algorithm] = secretKey
            } catch (e: Throwable) {
                // Without this key pair the server returns no ciphertext for it, and the PSK uses the others.
                LOGGER.error("KEM: ${algorithm.algorithmName} key generation failed: $e")
            }
        }
    }

    /** liboqs version, sent as `kem_library_version`. */
    val libraryVersion: String
        get() = try {
            backend.libraryVersion
        } catch (e: Throwable) {
            LOGGER.error("KEM: cannot read liboqs version: $e")
            ""
        }

    /** Base64 public key, or null if key generation failed for [algorithm]. */
    fun getPublicKey(algorithm: KemAlgorithm): String? = publicKeys[algorithm]

    /** Public keys and library version for the API request. */
    fun getPublicKeys(): KemPublicKeys = KemPublicKeys(
        getPublicKey(KemAlgorithm.MlKem1024),
        getPublicKey(KemAlgorithm.Hqc5),
        libraryVersion,
    )

    /** Stores the ciphertexts from the API response: `kem_cipher3` (ML-KEM-1024) and `kem_cipher4` (HQC-5). */
    fun setCiphers(kemCipher3: String?, kemCipher4: String?) {
        setCipher(KemAlgorithm.MlKem1024, kemCipher3)
        setCipher(KemAlgorithm.Hqc5, kemCipher4)
    }

    /** Stores the server's base64 ciphertext for [algorithm]. Null or blank means none was returned. */
    fun setCipher(algorithm: KemAlgorithm, cipher: String?) {
        if (cipher.isNullOrBlank()) {
            ciphers.remove(algorithm)
        } else {
            ciphers[algorithm] = cipher
        }
    }

    /**
     * Returns the base64 PSK, SHA-256 of the shared secrets of every algorithm that has a
     * ciphertext, in [KemAlgorithm] order. Returns null if there is no ciphertext, or if any
     * ciphertext can't be decapsulated: a PSK built from fewer secrets than the server used
     * would not match the server's and would break the tunnel.
     */
    fun calculatePresharedKey(): String? {
        val sharedSecrets = mutableListOf<ByteArray>()
        try {
            for (algorithm in KemAlgorithm.entries) {
                val cipher = ciphers[algorithm] ?: continue
                sharedSecrets.add(decapsulate(algorithm, cipher) ?: return null)
            }
            if (sharedSecrets.isEmpty()) {
                return null
            }
            val digest = MessageDigest.getInstance("SHA-256")
            sharedSecrets.forEach { digest.update(it) }
            val hash = digest.digest()
            return Base64.getEncoder().encodeToString(hash).also { hash.fill(0) }
        } catch (e: Exception) {
            LOGGER.error("KEM: cannot calculate pre-shared key: $e")
            return null
        } finally {
            sharedSecrets.forEach { it.fill(0) }
            wipeSecretKeys()
        }
    }

    private fun decapsulate(algorithm: KemAlgorithm, cipherBase64: String): ByteArray? {
        val name = algorithm.algorithmName
        val secretKey = secretKeys[algorithm]
        if (secretKey == null) {
            LOGGER.error("KEM: received $name ciphertext without a $name key pair")
            return null
        }
        val ciphertext = try {
            Base64.getDecoder().decode(cipherBase64.filterNot { it.isWhitespace() })
        } catch (e: IllegalArgumentException) {
            LOGGER.error("KEM: $name ciphertext is not valid base64")
            return null
        }
        val expectedLength = backend.ciphertextLength(algorithm)
        if (ciphertext.size != expectedLength) {
            LOGGER.error("KEM: $name ciphertext is ${ciphertext.size} bytes, expected $expectedLength")
            return null
        }
        return try {
            backend.decapsulate(algorithm, secretKey, ciphertext)
        } catch (e: Exception) {
            LOGGER.error("KEM: $name decapsulation failed: $e")
            null
        }
    }

    private fun wipeSecretKeys() {
        secretKeys.values.forEach { it.fill(0) }
        secretKeys.clear()
    }

    companion object {
        private val LOGGER = LoggerFactory.getLogger(KEM::class.java)
    }
}
