package com.example.onetolivetalk.ui.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.onetolivetalk.data.model.CallState
import com.example.onetolivetalk.data.model.SignalType
import com.example.onetolivetalk.data.model.SignalingMessage
import com.example.onetolivetalk.service.FirebaseSignaling
import com.example.onetolivetalk.service.VoiceService // Import your new Service
import com.example.onetolivetalk.service.WebRTCManager
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.webrtc.PeerConnection

class CallViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "CallViewModel"
    }

    private val webRTCManager = WebRTCManager(application)
    private val firebaseSignaling = FirebaseSignaling(application)
    private val gson = Gson()

    private var roomObserverJob: Job? = null
    private var signalingJob: Job? = null
    private var connectionTimeoutJob: Job? = null

    private val _callState = MutableStateFlow<CallState>(CallState.Idle)
    val callState: StateFlow<CallState> = _callState.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _currentRoomId = MutableStateFlow<String?>(null)
    val currentRoomId: StateFlow<String?> = _currentRoomId.asStateFlow()

    // Track if we were ever connected to avoid false disconnects during connection
    private var wasConnected = false

    init {
        setupWebRTCListeners()
        // Clean up old rooms on app start to keep DB healthy
        viewModelScope.launch(Dispatchers.IO) {
            try {
                firebaseSignaling.cleanupOldRooms()
                Log.d(TAG, "Old rooms cleaned up on init")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to cleanup old rooms: ${e.message}", e)
            }
        }
    }

    private fun setupWebRTCListeners() {
        // 1. Handle ICE Candidates (Network Paths)
        webRTCManager.onIceCandidateListener = { iceCandidate ->
            val roomId = _currentRoomId.value
            if (roomId != null) {
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        firebaseSignaling.sendSignal(
                            SignalingMessage.create(
                                type = SignalType.ICE_CANDIDATE,
                                roomId = roomId,
                                senderId = firebaseSignaling.userId,
                                data = gson.toJson(iceCandidate)
                            )
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to send ICE candidate: ${e.message}", e)
                    }
                }
            }
        }

        // 2. Handle Connection State Changes
        webRTCManager.onConnectionStateChange = { state ->
            Log.d(TAG, "WebRTC State: $state")
            when (state) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    val roomId = _currentRoomId.value
                    if (roomId != null) {
                        wasConnected = true
                        connectionTimeoutJob?.cancel()
                        _callState.value = CallState.Connected(roomId)

                        // --- NEW: Start Foreground Service ---
                        // This keeps the microphone alive when screen is off
                        try {
                            Log.d(TAG, "Starting Voice Foreground Service")
                            VoiceService.startService(getApplication(), roomId)
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to start Voice Service", e)
                        }
                        // -------------------------------------
                    }
                }
                PeerConnection.PeerConnectionState.DISCONNECTED,
                PeerConnection.PeerConnectionState.FAILED,
                PeerConnection.PeerConnectionState.CLOSED -> {
                    if (wasConnected) {
                        _callState.value = CallState.Disconnected
                    }
                }
                else -> { /* Ignore connecting states */ }
            }
        }
    }

    // INDUSTRY STANDARD: Robust Room Creation with Error Handling
    fun createRoom() {
        // Cancel existing jobs to prevent state leaks
        roomObserverJob?.cancel()
        signalingJob?.cancel()

        roomObserverJob = viewModelScope.launch {
            try {
                _callState.value = CallState.Connecting

                // Try to create room (handles collisions internally)
                val result = firebaseSignaling.createRoom()

                result.onSuccess { roomId ->
                    _currentRoomId.value = roomId
                    Log.d(TAG, "Room created: $roomId")

                    var callStarted = false

                    // Start observing the room immediately
                    firebaseSignaling.observeRoom(roomId).collect { room ->
                        if (room == null) {
                            // Room deleted externally
                            _callState.value = CallState.Idle
                            return@collect
                        }

                        // Check if a participant has joined
                        if (room.participantId.isNotEmpty() && !callStarted) {
                            // Ensure the participant isn't us (phantom join)
                            if (room.participantId != firebaseSignaling.userId) {
                                callStarted = true
                                Log.d(TAG, "Participant joined! Starting call handshake.")
                                startCallAsCreator(roomId)
                            }
                        }
                    }
                }.onFailure { error ->
                    Log.e(TAG, "Creation failed", error)
                    _callState.value = CallState.Error("Could not create room: ${error.message}")
                }
            } catch (e: Exception) {
                _callState.value = CallState.Error("Unexpected error: ${e.message}")
            }
        }
    }

    // INDUSTRY STANDARD: Robust Join Logic
    fun joinRoom(inputRoomId: String) {
        roomObserverJob?.cancel()
        signalingJob?.cancel()

        viewModelScope.launch {
            try {
                _callState.value = CallState.Connecting

                val result = firebaseSignaling.joinRoom(inputRoomId)

                result.onSuccess { roomId ->
                    _currentRoomId.value = roomId
                    Log.d(TAG, "Joined room: $roomId")
                    startCallAsParticipant(roomId)
                }.onFailure { error ->
                    Log.e(TAG, "Join failed", error)
                    _callState.value = CallState.Error(error.message ?: "Failed to join")
                }
            } catch (e: Exception) {
                _callState.value = CallState.Error("Unexpected error: ${e.message}")
            }
        }
    }

    private fun startCallAsCreator(roomId: String) {
        signalingJob = viewModelScope.launch {
            try {
                Log.d(TAG, "Starting call as CREATOR")
                startConnectionTimeout()

                // 1. Create Peer Connection
                webRTCManager.createPeerConnection()

                // 2. Create Offer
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

                // 3. Listen for Answer/ICE
                firebaseSignaling.observeSignals(roomId).collect { message ->
                    when (message.getSignalType()) {
                        SignalType.ANSWER -> webRTCManager.setRemoteDescription(message.data)
                        SignalType.ICE_CANDIDATE -> webRTCManager.addIceCandidate(message.data)
                        SignalType.LEAVE -> endCall() // Remote user left
                        else -> {}
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Creator Error", e)
                _callState.value = CallState.Error("Failed to start call")
            }
        }
    }

    private fun startCallAsParticipant(roomId: String) {
        signalingJob = viewModelScope.launch {
            try {
                Log.d(TAG, "Starting call as PARTICIPANT")
                startConnectionTimeout()

                // 1. Create Peer Connection
                webRTCManager.createPeerConnection()

                // 2. Listen for Offer
                firebaseSignaling.observeSignals(roomId).collect { message ->
                    when (message.getSignalType()) {
                        SignalType.OFFER -> {
                            webRTCManager.setRemoteDescription(message.data)
                            // Create Answer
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
                        SignalType.ICE_CANDIDATE -> webRTCManager.addIceCandidate(message.data)
                        SignalType.LEAVE -> endCall() // Remote user left
                        else -> {}
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Participant Error", e)
                _callState.value = CallState.Error("Failed to join call")
            }
        }
    }

    fun toggleMute() {
        _isMuted.value = !_isMuted.value
        webRTCManager.toggleMute(_isMuted.value)
    }

    private fun startConnectionTimeout() {
        connectionTimeoutJob?.cancel()
        connectionTimeoutJob = viewModelScope.launch {
            delay(30000) // 30 seconds
            if (!wasConnected && _callState.value is CallState.Connecting) {
                _callState.value = CallState.Error("Connection timeout. Check internet.")
            }
        }
    }

    fun endCall() {
        viewModelScope.launch {
            try {
                // --- NEW: Stop Foreground Service ---
                // This removes the notification
                try {
                    Log.d(TAG, "Stopping Voice Foreground Service")
                    VoiceService.stopService(getApplication())
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to stop Voice Service", e)
                }
                // ------------------------------------

                // Cleanup Jobs
                roomObserverJob?.cancel()
                signalingJob?.cancel()
                connectionTimeoutJob?.cancel()

                val roomId = _currentRoomId.value

                // Cleanup WebRTC
                webRTCManager.disconnect()

                // Cleanup Firebase
                if (roomId != null) {
                    try {
                        // Send LEAVE signal so other user knows
                        firebaseSignaling.sendSignal(
                            SignalingMessage.create(
                                type = SignalType.LEAVE,
                                roomId = roomId,
                                senderId = firebaseSignaling.userId,
                                data = ""
                            )
                        )
                        firebaseSignaling.leaveRoom(roomId)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error leaving room", e)
                    }
                }

                // Reset State
                _callState.value = CallState.Idle
                _isMuted.value = false
                _currentRoomId.value = null
                wasConnected = false

            } catch (e: Exception) {
                Log.e(TAG, "Error ending call", e)
                _callState.value = CallState.Idle
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        webRTCManager.cleanup()
    }
}