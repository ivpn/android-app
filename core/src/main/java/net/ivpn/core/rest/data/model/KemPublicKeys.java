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

/**
 * Post-quantum KEM public keys sent with a WireGuard key to session/new and session/wg/set.
 * A null key is left out of the request.
 */
public class KemPublicKeys {

    private final String mlKem1024;
    private final String hqc5;
    private final String libraryVersion;

    public KemPublicKeys(String mlKem1024, String hqc5, String libraryVersion) {
        this.mlKem1024 = mlKem1024;
        this.hqc5 = hqc5;
        this.libraryVersion = libraryVersion;
    }

    /** ML-KEM-1024 public key, base64. Sent as kem_public_key3. */
    public String getMlKem1024() {
        return mlKem1024;
    }

    /** HQC-5 public key, base64. Sent as kem_public_key4. */
    public String getHqc5() {
        return hqc5;
    }

    /** liboqs version. Sent as kem_library_version. */
    public String getLibraryVersion() {
        return libraryVersion;
    }
}
