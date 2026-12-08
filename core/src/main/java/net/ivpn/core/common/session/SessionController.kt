package net.ivpn.core.common.session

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

import com.google.gson.Gson
import com.wireguard.android.crypto.Keypair
import net.ivpn.core.IVPNApplication
import net.ivpn.core.common.Mapper
import net.ivpn.core.common.prefs.EncryptedUserPreference
import net.ivpn.core.common.prefs.ServersRepository
import net.ivpn.core.common.prefs.Settings
import net.ivpn.core.common.utils.KEM
import net.ivpn.core.rest.HttpClientFactory
import net.ivpn.core.rest.IVPNApi
import net.ivpn.core.rest.RequestListener
import net.ivpn.core.rest.Responses
import net.ivpn.core.rest.data.model.KemRequest
import net.ivpn.core.rest.data.model.KemResponse
import net.ivpn.core.rest.data.model.ServicePlan
import net.ivpn.core.rest.data.model.ServiceStatus
import net.ivpn.core.rest.data.model.WireGuard
import net.ivpn.core.rest.data.session.*
import net.ivpn.core.rest.requests.common.Request
import net.ivpn.core.rest.requests.common.RequestWrapper
import net.ivpn.core.v2.login.LoginViewModel
import net.ivpn.core.v2.viewmodel.AccountViewModel
import net.ivpn.core.v2.viewmodel.ViewModelCleaner
import net.ivpn.core.vpn.Protocol
import net.ivpn.core.vpn.ProtocolController
import net.ivpn.core.vpn.controller.VpnBehaviorController
import org.slf4j.LoggerFactory
import javax.inject.Inject

class SessionController @Inject constructor(
        private val userPreference: EncryptedUserPreference,
        private val settings: Settings,
        private val vpnBehaviorController: VpnBehaviorController,
        private val protocolController: ProtocolController,
        private val clientFactory: HttpClientFactory,
        private val serversRepository: ServersRepository
) {
    companion object {
        private val LOGGER = LoggerFactory.getLogger(LoginViewModel::class.java)
    }

    private var deleteSessionRequest: Request<DeleteSessionResponse>? = null
    private var sessionStatusRequest: Request<SessionStatusResponse>? = null
    private var sessionNewRequest: Request<SessionNewResponse>? = null

    private val listeners = arrayListOf<SessionListener>()

    // Key pairs of the last session/new request, kept until its response arrives.
    private var kem: KEM? = null

    fun subscribe(listener: SessionListener) {
        listeners.add(listener)
    }

    fun unSubscribe(listener: SessionListener) {
        listeners.remove(listener)
    }

    fun createSessionWith2FAToken(
            force: Boolean,
            username: String? = getUsername(),
            token: String
    ) {
        val keys = getKeypair()
        val kemRequest = getKemRequest(keys)
        val body = SessionNewRequestBody(username, keys?.publicKey, kemRequest, force, token)

        innerCreateSession(body, keys)
    }

    fun createSessionWithCaptcha(
            force: Boolean,
            username: String? = getUsername(),
            captchaId: String, captchaValue: String
    ) {
        val keys = getKeypair()
        val kemRequest = getKemRequest(keys)
        val body = SessionNewRequestBody(username, keys?.publicKey, kemRequest, force, captchaId, captchaValue)

        innerCreateSession(body, keys)
    }

    fun createSession(force: Boolean, username: String? = getUsername()) {
        val keys = getKeypair()
        val kemRequest = getKemRequest(keys)
        val body = SessionNewRequestBody(username, keys?.publicKey, kemRequest, force)

        innerCreateSession(body, keys)
    }

    private fun innerCreateSession(body: SessionNewRequestBody, keys: Keypair?) {
        sessionNewRequest = Request(settings, clientFactory, serversRepository, Request.Duration.LONG, RequestWrapper.IpMode.IPv4)

        sessionNewRequest?.start({ api: IVPNApi -> api.newSession(body) },
                object : RequestListener<SessionNewResponse> {
                    override fun onSuccess(response: SessionNewResponse) {
                        LOGGER.info(response.toString())
                        onCreateSuccess(response, keys)
                    }

                    override fun onError(throwable: Throwable) {
                        LOGGER.error("On create session throwable = $throwable")
                        onCreateError(throwable, null)
                    }

                    override fun onError(error: String) {
                        LOGGER.error("On create session error = $error")
                        val errorResponse = Mapper.sessionErrorResponseFrom(error)
                        if (errorResponse != null) {
                            errorResponse.isAccountNewStyle = AccountViewModel.isNewStyleAccount(body.username)
                        }
                        onCreateError(null, errorResponse)
                    }
                })
    }

    fun updateSessionStatus() {
        val sessionToken = getSessionToken()
        if (sessionToken.isEmpty()) {
            return
        }

        val body = SessionStatusRequestBody(getSessionToken())
        sessionStatusRequest = Request(settings, clientFactory, serversRepository, Request.Duration.SHORT, RequestWrapper.IpMode.IPv4)

        sessionStatusRequest?.start({ api: IVPNApi -> api.sessionStatus(body) },
                object : RequestListener<SessionStatusResponse> {
                    override fun onSuccess(response: SessionStatusResponse) {
                        if (response.status != null && response.status == Responses.SUCCESS) {
                            LOGGER.info("Session status response received successfully")
                            LOGGER.info(response.toString())
                            userPreference.putDeviceName(response.deviceName)
                            saveSessionStatus(response.serviceStatus)
                            onUpdateSuccess()
                        }
                    }

                    override fun onError(throwable: Throwable) {
                        LOGGER.error("Failed updating session status throwable = $throwable")
                        onUpdateError(throwable, null)
                    }

                    override fun onError(error: String) {
                        LOGGER.error("Error while getting account status to see the confirmation$error")
                        val errorResponse = Mapper.sessionErrorResponseFrom(error)
                        errorResponse?.let {
                            if (it.status == Responses.SERVICE_IS_NOT_ACTIVE) {
                                userPreference.putIsActive(false)
                            }
                            if ((it.status == Responses.SESSION_NOT_FOUND)) {
                                clearSessionData()
                                onDeviceLoggedOut()
                            }
                        }
                        onUpdateError(null, errorResponse)
                    }
                })
    }

    fun logOut() {
        vpnBehaviorController.disconnect()
        vpnBehaviorController.stopActionByUser()

        val token = userPreference.getSessionToken()
        val requestBody = DeleteSessionRequestBody(token)
        deleteSessionRequest = Request(settings, clientFactory, serversRepository, Request.Duration.LONG, RequestWrapper.IpMode.IPv4)

        deleteSessionRequest?.start({ api: IVPNApi -> api.deleteSession(requestBody) },
                object : RequestListener<DeleteSessionResponse?> {
                    override fun onSuccess(response: DeleteSessionResponse?) {
                        LOGGER.info("Deleting session from server state: SUCCESS")
                        LOGGER.info(response.toString())
                        onRemoveSuccess()
                    }

                    override fun onError(throwable: Throwable) {
                        LOGGER.error("Error while deleting session from server", throwable)
                        onRemoveError()
                    }

                    override fun onError(error: String) {
                        LOGGER.error("Error while deleting session from server", error)
                        onRemoveError()
                    }
                })
    }

    fun cancel() {
        deleteSessionRequest?.cancel()
        sessionNewRequest?.cancel()
        sessionStatusRequest?.cancel()
    }

    private fun onRemoveSuccess() {
        for (listener in listeners) {
            listener.onRemoveSuccess()
        }
    }

    private fun onRemoveError() {
        for (listener in listeners) {
            listener.onRemoveError()
        }
    }

    private fun onCreateSuccess(response: SessionNewResponse, keys: Keypair?) {
        if (response.status == null) {
            return
        }

        if (response.status == Responses.SUCCESS) {
            putUserData(response)
            handleWireGuardResponse(response.wireGuard, response.kem, keys)
        }

        for (listener in listeners) {
            listener.onCreateSuccess(response)
        }
    }

    private fun onCreateError(throwable: Throwable?, errorResponse: SessionErrorResponse?) {
        for (listener in listeners) {
            listener.onCreateError(throwable, errorResponse)
        }
    }

    private fun onUpdateSuccess() {
        for (listener in listeners) {
            listener.onUpdateSuccess()
        }
    }

    private fun onUpdateError(throwable: Throwable?, errorResponse: SessionErrorResponse?) {
        for (listener in listeners) {
            listener.onUpdateError(throwable, errorResponse)
        }
    }

    private fun onDeviceLoggedOut() {
        for (listener in listeners) {
            listener.onDeviceLoggedOut()
        }
    }

    fun clearData() {
        IVPNApplication.appComponent.provideComponentUtil().resetComponents()
        ViewModelCleaner().fullClean()
    }

    fun clearSessionData() {
        IVPNApplication.appComponent.provideComponentUtil().resetSessionData()
        ViewModelCleaner().sessionClean()
    }

    private fun getProtocol(): Protocol {
        return protocolController.currentProtocol
    }

    private fun getKeypair(): Keypair? {
        return if (getProtocol() == Protocol.WIREGUARD) {
            settings.generateWireGuardKeys()
        } else {
            null
        }
    }

    // The kem object goes only with a WireGuard public key.
    private fun getKemRequest(keys: Keypair?): KemRequest? {
        if (keys == null) {
            kem = null
            return null
        }
        val newKem = KEM()
        kem = newKem
        return newKem.getRequest()
    }

    private fun getUsername(): String? {
        return userPreference.getUserLogin()
    }

    private fun getSessionToken(): String {
        return userPreference.getSessionToken()
    }

    private fun putUserData(response: SessionNewResponse) {
        LOGGER.info("Save account data")
        userPreference.putSessionToken(response.token)
        userPreference.putSessionUsername(response.vpnUsername)
        userPreference.putSessionPassword(response.vpnPassword)
        userPreference.putDeviceName(response.deviceName)
        saveSessionStatus(response.serviceStatus)
    }

    private fun saveSessionStatus(serviceStatus: ServiceStatus) {
        if (serviceStatus.isOnFreeTrial == null) {
            return
        }
        userPreference.putIsUserOnTrial(java.lang.Boolean.valueOf(serviceStatus.isOnFreeTrial))
        userPreference.putAvailableUntil(serviceStatus.activeUntil)
        userPreference.putCurrentPlan(serviceStatus.currentPlan)
        userPreference.putPaymentMethod(serviceStatus.paymentMethod)
        userPreference.putIsActive(serviceStatus.isActive)
        serviceStatus.deviceManagement?.let {
            userPreference.putDeviceManagement(it)
        }
        if (serviceStatus.capabilities != null) {
            userPreference.putIsUserOnPrivateEmailBeta(serviceStatus.capabilities.contains(Responses.PRIVATE_EMAILS))
            val multiHopCapabilities = serviceStatus.capabilities.contains(Responses.MULTI_HOP)
            userPreference.putCapabilityMultiHop(serviceStatus.capabilities.contains(Responses.MULTI_HOP))
            if (!multiHopCapabilities) {
                settings.isMultiHopEnabled = false
            }
        }
        serviceStatus.availablePlans?.let {
            userPreference.putAvailablePlans(Gson().toJson(it))
        }
    }

    private fun handleWireGuardResponse(wireGuard: WireGuard?, kemResponse: KemResponse?, keys: Keypair?) {
        LOGGER.info("Handle WireGuard response: $wireGuard")
        if (wireGuard == null || wireGuard.status == null) {
            resetWireGuard()
            return
        }

        if (wireGuard.status == Responses.SUCCESS) {
            putWireGuardData(wireGuard, kemResponse)
            settings.saveWireGuardKeypair(keys)
        } else {
            LOGGER.error("Error received: ${wireGuard.status} ${wireGuard.message}")
            resetWireGuard()
        }
    }

    private fun putWireGuardData(wireGuard: WireGuard, kemResponse: KemResponse?) {
        LOGGER.info("Save WireGuard data")
        settings.wireGuardIpAddress = wireGuard.ipAddress
        val presharedKey = kem?.let {
            it.setCiphers(kemResponse)
            it.calculatePresharedKey()
        }
        kem = null
        settings.saveWireGuardPresharedKey(presharedKey)
    }

    private fun resetWireGuard() {
        LOGGER.info("Reset WireGuard protocol")
        protocolController.currentProtocol = Protocol.OPENVPN
    }

    interface SessionListener {
        fun onRemoveSuccess()
        fun onRemoveError()
        fun onCreateSuccess(response: SessionNewResponse)
        fun onCreateError(throwable: Throwable?, errorResponse: SessionErrorResponse?)
        fun onUpdateSuccess()
        fun onUpdateError(throwable: Throwable?, errorResponse: SessionErrorResponse?)
        fun onDeviceLoggedOut()
    }
}