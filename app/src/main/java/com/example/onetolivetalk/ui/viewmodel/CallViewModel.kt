package com.example.onetolivetalk.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.onetolivetalk.data.model.CallState
import com.example.onetolivetalk.data.model.SignalType
import com.example.onetolivetalk.data.model.SignalingMessage
import com.example.onetolivetalk.service.FirebaseSignaling
import com.example.onetolivetalk.service.WebRTCManager
import com.google.gson.Gson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection

class CallViewModel(application: Application) : AndroidViewModel(application) {

    private val webRTCManager = WebRTCManager(application)
    private val firebaseSignaling = FirebaseSignaling()
    private val gson = Gson()

    private val _callState = MutableStateFlow<CallState>(CallState.Idle)
    val callState: StateFlow<CallState> = _callState.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _currentRoomId = MutableStateFlow<String?>(null)
    val currentRoomId: StateFlow<String?> = _currentRoomId.asStateFlow()

    init {
        setupWebRTCListeners()
    }

    private fun setupWebRTCListeners() {
        webRTCManager.onIceCandidateListener = { iceCandidate ->
            val roomId = _currentRoomId.value
            if (roomId != null) {
                viewModelScope.launch {
                    firebaseSignaling.sendSignal(
                        SignalingMessage.create(
                            type = SignalType.ICE_CANDIDATE,
                            roomId = roomId,
                            senderId = firebaseSignaling.userId,
                            data = gson.toJson(iceCandidate)
                        )
                    )
                }
            }
        }

        webRTCManager.onConnectionStateChange = { state ->
            when (state) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    val roomId = _currentRoomId.value
                    if (roomId != null) {
                        _callState.value = CallState.Connected(roomId)
                    }
                }
                PeerConnection.PeerConnectionState.DISCONNECTED,
                PeerConnection.PeerConnectionState.FAILED,
                PeerConnection.PeerConnectionState.CLOSED -> {
                    _callState.value = CallState.Disconnected
                }
                else -> {}
            }
        }
    }

    // Create a new room and wait for someone to join
    fun createRoom() {
        viewModelScope.launch {
            try {
                _callState.value = CallState.Connecting
                val roomId = firebaseSignaling.createRoom()
                _currentRoomId.value = roomId

                // Observe room for participant joining
                firebaseSignaling.observeRoom(roomId).collect { room ->
                    if (room != null && room.participantId.isNotEmpty()) {
                        // Participant joined, start call as creator
                        startCallAsCreator(roomId)
                    }
                }
            } catch (e: Exception) {
                _callState.value = CallState.Error(e.message ?: "Failed to create room")
            }
        }
    }

    // Join an existing room
    fun joinRoom(roomId: String) {
        viewModelScope.launch {
            try {
                _callState.value = CallState.Connecting
                val success = firebaseSignaling.joinRoom(roomId)

                if (success) {
                    _currentRoomId.value = roomId
                    startCallAsParticipant(roomId)
                } else {
                    _callState.value = CallState.Error("Room not found or full")
                }
            } catch (e: Exception) {
                _callState.value = CallState.Error(e.message ?: "Failed to join room")
            }
        }
    }

    private fun startCallAsCreator(roomId: String) {
        viewModelScope.launch {
            webRTCManager.createPeerConnection()

            // Listen for signaling messages
            firebaseSignaling.observeSignals(roomId).collect { message ->
                when (message.getSignalType()) {
                    SignalType.ANSWER -> {
                        webRTCManager.setRemoteDescription(message.data)
                    }
                    SignalType.ICE_CANDIDATE -> {
                        webRTCManager.addIceCandidate(message.data)
                    }
                    SignalType.LEAVE -> {
                        endCall()
                    }
                    else -> {}
                }
            }
        }

        // Create and send offer
        viewModelScope.launch {
            val offer = webRTCManager.createOffer()
            if (offer != null) {
                firebaseSignaling.sendSignal(
                    SignalingMessage.create(
                        type = SignalType.OFFER,
                        roomId = roomId,
                        senderId = firebaseSignaling.userId,
                        data = offer
                    )
                )
            }
        }
    }

    private fun startCallAsParticipant(roomId: String) {
        viewModelScope.launch {
            webRTCManager.createPeerConnection()

            // Listen for signaling messages
            firebaseSignaling.observeSignals(roomId).collect { message ->
                when (message.getSignalType()) {
                    SignalType.OFFER -> {
                        webRTCManager.setRemoteDescription(message.data)

                        // Create and send answer
                        val answer = webRTCManager.createAnswer()
                        if (answer != null) {
                            firebaseSignaling.sendSignal(
                                SignalingMessage.create(
                                    type = SignalType.ANSWER,
                                    roomId = roomId,
                                    senderId = firebaseSignaling.userId,
                                    data = answer
                                )
                            )
                        }
                    }
                    SignalType.ICE_CANDIDATE -> {
                        webRTCManager.addIceCandidate(message.data)
                    }
                    SignalType.LEAVE -> {
                        endCall()
                    }
                    else -> {}
                }
            }
        }
    }

    fun toggleMute() {
        _isMuted.value = !_isMuted.value
        webRTCManager.toggleMute(_isMuted.value)
    }

    fun endCall() {
        viewModelScope.launch {
            try {
                val roomId = _currentRoomId.value
                if (roomId != null) {
                    try {
                        firebaseSignaling.sendSignal(
                            SignalingMessage.create(
                                type = SignalType.LEAVE,
                                roomId = roomId,
                                senderId = firebaseSignaling.userId,
                                data = ""
                            )
                        )
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }

                    try {
                        firebaseSignaling.leaveRoom(roomId)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }

                try {
                    webRTCManager.disconnect()
                } catch (e: Exception) {
                    e.printStackTrace()
                }

                _callState.value = CallState.Idle
                _isMuted.value = false
                _currentRoomId.value = null
            } catch (e: Exception) {
                e.printStackTrace()
                // Still reset state even if errors occur
                _callState.value = CallState.Idle
                _isMuted.value = false
                _currentRoomId.value = null
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        webRTCManager.cleanup()
    }
}