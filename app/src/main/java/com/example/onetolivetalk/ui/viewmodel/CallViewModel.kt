package com.example.onetolivetalk.ui.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.onetolivetalk.data.model.CallState
import com.example.onetolivetalk.data.model.SignalType
import com.example.onetolivetalk.data.model.SignalingMessage
import com.example.onetolivetalk.service.FirebaseSignaling
import com.example.onetolivetalk.service.WebRTCManager
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    private val firebaseSignaling = FirebaseSignaling()
    private val gson = Gson()

    private var roomObserverJob: Job? = null
    private var signalingJob: Job? = null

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
                        Log.d(TAG, "ICE candidate sent successfully")
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to send ICE candidate: ${e.message}", e)
                    }
                }
            }
        }

        webRTCManager.onConnectionStateChange = { state ->
            Log.d(TAG, "Connection state changed: $state")
            when (state) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    val roomId = _currentRoomId.value
                    if (roomId != null) {
                        _callState.value = CallState.Connected(roomId)
                        Log.d(TAG, "Call connected successfully for room: $roomId")
                    }
                }
                PeerConnection.PeerConnectionState.DISCONNECTED,
                PeerConnection.PeerConnectionState.FAILED,
                PeerConnection.PeerConnectionState.CLOSED -> {
                    _callState.value = CallState.Disconnected
                    Log.d(TAG, "Call disconnected with state: $state")
                }
                else -> {
                    Log.d(TAG, "Connection state: $state")
                }
            }
        }
    }

    // Create a new room and wait for someone to join
    fun createRoom() {
        // Cancel existing jobs
        roomObserverJob?.cancel()
        signalingJob?.cancel()

        roomObserverJob = viewModelScope.launch {
            try {
                Log.d(TAG, "Creating room...")
                _callState.value = CallState.Connecting
                val roomId = firebaseSignaling.createRoom()
                _currentRoomId.value = roomId
                Log.d(TAG, "Room created: $roomId")

                var callStarted = false
                // Observe room for participant joining
                firebaseSignaling.observeRoom(roomId).collect { room ->
                    if (room != null && room.participantId.isNotEmpty() && !callStarted) {
                        callStarted = true
                        Log.d(TAG, "Participant joined room: ${room.participantId}")
                        // Participant joined, start call as creator
                        startCallAsCreator(roomId)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to create room: ${e.message}", e)
                _callState.value = CallState.Error(e.message ?: "Failed to create room")
            }
        }
    }

    // Join an existing room
    fun joinRoom(roomId: String) {
        // Cancel existing jobs
        roomObserverJob?.cancel()
        signalingJob?.cancel()

        viewModelScope.launch {
            try {
                Log.d(TAG, "Joining room: $roomId")
                _callState.value = CallState.Connecting
                val success = firebaseSignaling.joinRoom(roomId)

                if (success) {
                    _currentRoomId.value = roomId
                    Log.d(TAG, "Successfully joined room: $roomId")
                    startCallAsParticipant(roomId)
                } else {
                    Log.e(TAG, "Room not found or full: $roomId")
                    _callState.value = CallState.Error("Room not found or full")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to join room: ${e.message}", e)
                _callState.value = CallState.Error(e.message ?: "Failed to join room")
            }
        }
    }

    private fun startCallAsCreator(roomId: String) {
        signalingJob = viewModelScope.launch {
            try {
                Log.d(TAG, "Starting call as creator for room: $roomId")
                // Create peer connection first
                webRTCManager.createPeerConnection()
                Log.d(TAG, "Peer connection created")

                // Create and send offer
                val offer = webRTCManager.createOffer()
                if (offer != null) {
                    Log.d(TAG, "Offer created, sending to Firebase")
                    firebaseSignaling.sendSignal(
                        SignalingMessage.create(
                            type = SignalType.OFFER,
                            roomId = roomId,
                            senderId = firebaseSignaling.userId,
                            data = offer
                        )
                    )
                    Log.d(TAG, "Offer sent successfully")
                } else {
                    Log.e(TAG, "Failed to create offer")
                }

                // Listen for signaling messages (this will run continuously)
                Log.d(TAG, "Starting to listen for signaling messages")
                firebaseSignaling.observeSignals(roomId).collect { message ->
                    Log.d(TAG, "Received signal: ${message.getSignalType()}")
                    when (message.getSignalType()) {
                        SignalType.ANSWER -> {
                            Log.d(TAG, "Processing answer from participant")
                            webRTCManager.setRemoteDescription(message.data)
                        }
                        SignalType.ICE_CANDIDATE -> {
                            Log.d(TAG, "Processing ICE candidate")
                            webRTCManager.addIceCandidate(message.data)
                        }
                        SignalType.LEAVE -> {
                            Log.d(TAG, "Participant left, ending call")
                            endCall()
                        }
                        else -> {
                            Log.d(TAG, "Unknown signal type received")
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error in startCallAsCreator: ${e.message}", e)
                _callState.value = CallState.Error(e.message ?: "Failed to start call")
            }
        }
    }

    private fun startCallAsParticipant(roomId: String) {
        signalingJob = viewModelScope.launch {
            try {
                Log.d(TAG, "Starting call as participant for room: $roomId")
                // Create peer connection first
                webRTCManager.createPeerConnection()
                Log.d(TAG, "Peer connection created")

                // Listen for signaling messages (this will run continuously)
                Log.d(TAG, "Starting to listen for signaling messages")
                firebaseSignaling.observeSignals(roomId).collect { message ->
                    Log.d(TAG, "Received signal: ${message.getSignalType()}")
                    when (message.getSignalType()) {
                        SignalType.OFFER -> {
                            Log.d(TAG, "Processing offer from creator")
                            webRTCManager.setRemoteDescription(message.data)

                            // Create and send answer
                            val answer = webRTCManager.createAnswer()
                            if (answer != null) {
                                Log.d(TAG, "Answer created, sending to Firebase")
                                firebaseSignaling.sendSignal(
                                    SignalingMessage.create(
                                        type = SignalType.ANSWER,
                                        roomId = roomId,
                                        senderId = firebaseSignaling.userId,
                                        data = answer
                                    )
                                )
                                Log.d(TAG, "Answer sent successfully")
                            } else {
                                Log.e(TAG, "Failed to create answer")
                            }
                        }
                        SignalType.ICE_CANDIDATE -> {
                            Log.d(TAG, "Processing ICE candidate")
                            webRTCManager.addIceCandidate(message.data)
                        }
                        SignalType.LEAVE -> {
                            Log.d(TAG, "Creator left, ending call")
                            endCall()
                        }
                        else -> {
                            Log.d(TAG, "Unknown signal type received")
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error in startCallAsParticipant: ${e.message}", e)
                _callState.value = CallState.Error(e.message ?: "Failed to join call")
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
                Log.d(TAG, "Ending call...")

                // Cancel all active jobs
                roomObserverJob?.cancel()
                signalingJob?.cancel()

                val roomId = _currentRoomId.value
                if (roomId != null) {
                    try {
                        Log.d(TAG, "Sending leave signal for room: $roomId")
                        firebaseSignaling.sendSignal(
                            SignalingMessage.create(
                                type = SignalType.LEAVE,
                                roomId = roomId,
                                senderId = firebaseSignaling.userId,
                                data = ""
                            )
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to send leave signal: ${e.message}", e)
                    }

                    try {
                        Log.d(TAG, "Leaving room: $roomId")
                        firebaseSignaling.leaveRoom(roomId)
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to leave room: ${e.message}", e)
                    }
                }

                try {
                    Log.d(TAG, "Disconnecting WebRTC")
                    webRTCManager.disconnect()
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to disconnect WebRTC: ${e.message}", e)
                }

                _callState.value = CallState.Idle
                _isMuted.value = false
                _currentRoomId.value = null
                Log.d(TAG, "Call ended successfully")
            } catch (e: Exception) {
                Log.e(TAG, "Error ending call: ${e.message}", e)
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