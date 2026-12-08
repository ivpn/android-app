package net.ivpn.core.rest.data.model;

/*
 IVPN Android app
 https://github.com/ivpn/android-app

 Created by Oleksandr Mykhailenko.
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

import com.google.gson.annotations.Expose;
import com.google.gson.annotations.SerializedName;

public class WireGuard {

    @SerializedName("status")
    @Expose
    private Integer status;
    @SerializedName("message")
    @Expose
    private String message;
    @SerializedName("ip_address")
    @Expose
    private String ipAddress;
    @SerializedName("kem_cipher3")
    @Expose
    private String kemCipher3;
    @SerializedName("kem_cipher4")
    @Expose
    private String kemCipher4;

    public Integer getStatus() {
        return status;
    }

    public String getIpAddress() {
        return ipAddress;
    }

    public void setIpAddress(String ipAddress) {
        this.ipAddress = ipAddress;
    }

    public void setStatus(Integer status) {
        this.status = status;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    /** ML-KEM-1024 ciphertext, base64; null if the server returned none. */
    public String getKemCipher3() { return kemCipher3; }

    /** HQC-5 ciphertext, base64; null if the server returned none. */
    public String getKemCipher4() { return kemCipher4; }

    @Override
    public String toString() {
        return "WireGuard{" +
                "status=" + status +
                ", message='" + message + '\'' +
                ", ipAddress='" + ipAddress + '\'' +
                '}';
    }
}