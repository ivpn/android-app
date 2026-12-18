package net.ivpn.core.rest.data.model;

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

import com.google.gson.annotations.Expose;
import com.google.gson.annotations.SerializedName;

import java.util.List;

/**
 * The "kem" object sent to /v5/session/new and /v5/session/wg/set with a WireGuard public key.
 */
public class KemRequest {

    @SerializedName("library_version")
    @Expose
    private final String libraryVersion;
    @SerializedName("public_keys")
    @Expose
    private final List<PublicKey> publicKeys;

    public KemRequest(String libraryVersion, List<PublicKey> publicKeys) {
        this.libraryVersion = libraryVersion;
        this.publicKeys = publicKeys;
    }

    /** liboqs version, e.g. "0.16.0". */
    public String getLibraryVersion() {
        return libraryVersion;
    }

    /** One entry per algorithm, in PSK hash order. */
    public List<PublicKey> getPublicKeys() {
        return publicKeys;
    }

    @Override
    public String toString() {
        StringBuilder algorithms = new StringBuilder();
        for (PublicKey publicKey : publicKeys) {
            if (algorithms.length() > 0) algorithms.append(", ");
            algorithms.append(publicKey.getAlg());
        }
        return "KemRequest{libraryVersion='" + libraryVersion + "', publicKeys=[" + algorithms + "]}";
    }

    public static class PublicKey {

        @SerializedName("alg")
        @Expose
        private final String alg;
        @SerializedName("key")
        @Expose
        private final String key;

        public PublicKey(String alg, String key) {
            this.alg = alg;
            this.key = key;
        }

        /** liboqs algorithm name, e.g. "ML-KEM-1024". */
        public String getAlg() {
            return alg;
        }

        /** Public key, base64. */
        public String getKey() {
            return key;
        }
    }
}
