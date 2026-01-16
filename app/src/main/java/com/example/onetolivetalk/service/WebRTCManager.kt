package com.example.onetolivetalk.service

import android.content.Context
import android.media.AudioManager
import android.util.Log
import com.google.gson.Gson
import org.webrtc.*
import org.webrtc.audio.AudioDeviceModule
import org.webrtc.audio.JavaAudioDeviceModule
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

class WebRTCManager(private val context: Context) {

    companion object {
        private const val TAG = "WebRTCManager"
    }

    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var audioDeviceModule: AudioDeviceModule? = null
    private var audioManager: AudioManager? = null

    private var isDisposed = false

    private val gson = Gson()

    var onIceCandidateListener: ((IceCandidate) -> Unit)? = null
    var onConnectionStateChange: ((PeerConnection.PeerConnectionState) -> Unit)? = null

    private val iceServers = listOf(
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer()
    )

    init {
        initializeAudioManager()
        initializePeerConnectionFactory()
        setupAudio()
    }

    private fun initializeAudioManager() {
        Log.d(TAG, "Initializing AudioManager...")
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        // Set audio mode for voice communication
        audioManager?.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager?.isSpeakerphoneOn = true

        Log.d(TAG, "AudioManager configured: mode=${audioManager?.mode}, speaker=${audioManager?.isSpeakerphoneOn}")
    }

    private fun initializePeerConnectionFactory() {
        Log.d(TAG, "Initializing PeerConnectionFactory...")

        val options = PeerConnectionFactory.InitializationOptions.builder(context)
            .setEnableInternalTracer(true)
            .setFieldTrials("")
            .createInitializationOptions()

        PeerConnectionFactory.initialize(options)

        // Create AudioDeviceModule for proper audio handling
        audioDeviceModule = JavaAudioDeviceModule.builder(context)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .setAudioRecordErrorCallback(object : JavaAudioDeviceModule.AudioRecordErrorCallback {
                override fun onWebRtcAudioRecordInitError(errorMessage: String?) {
                    Log.e(TAG, "Audio record init error: $errorMessage")
                }
                override fun onWebRtcAudioRecordStartError(
                    errorCode: JavaAudioDeviceModule.AudioRecordStartErrorCode?,
                    errorMessage: String?
                ) {
                    Log.e(TAG, "Audio record start error: $errorMessage")
                }
                override fun onWebRtcAudioRecordError(errorMessage: String?) {
                    Log.e(TAG, "Audio record error: $errorMessage")
                }
            })
            .setAudioTrackErrorCallback(object : JavaAudioDeviceModule.AudioTrackErrorCallback {
                override fun onWebRtcAudioTrackInitError(errorMessage: String?) {
                    Log.e(TAG, "Audio track init error: $errorMessage")
                }
                override fun onWebRtcAudioTrackStartError(
                    errorCode: JavaAudioDeviceModule.AudioTrackStartErrorCode?,
                    errorMessage: String?
                ) {
                    Log.e(TAG, "Audio track start error: $errorMessage")
                }
                override fun onWebRtcAudioTrackError(errorMessage: String?) {
                    Log.e(TAG, "Audio track error: $errorMessage")
                }
            })
            .createAudioDeviceModule()

        val encoderFactory = DefaultVideoEncoderFactory(null, false, false)
        val decoderFactory = DefaultVideoDecoderFactory(null)

        peerConnectionFactory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioDeviceModule)
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .setOptions(PeerConnectionFactory.Options().apply {
                disableEncryption = false
                disableNetworkMonitor = false
            })
            .createPeerConnectionFactory()

        Log.d(TAG, "PeerConnectionFactory created successfully")
    }

    private fun setupAudio() {
        Log.d(TAG, "Setting up audio track...")

        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
        }

        audioSource = peerConnectionFactory?.createAudioSource(constraints)
        audioTrack = peerConnectionFactory?.createAudioTrack("audio_track", audioSource)
        audioTrack?.setEnabled(true)

        Log.d(TAG, "Audio track created and enabled: ${audioTrack != null}")
    }

    fun createPeerConnection(): Boolean {
        if (isDisposed) {
            Log.d(TAG, "WebRTC was disposed, reinitializing audio...")
            isDisposed = false
            setupAudio()
        }

        Log.d(TAG, "Creating peer connection...")
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }

        peerConnection = peerConnectionFactory?.createPeerConnection(
            rtcConfig,
            object : PeerConnection.Observer {
                override fun onIceCandidate(iceCandidate: IceCandidate?) {
                    iceCandidate?.let {
                        Log.d(TAG, "ICE candidate generated: ${it.sdp}")
                        onIceCandidateListener?.invoke(it)
                    }
                }

                override fun onIceCandidatesRemoved(iceCandidates: Array<out IceCandidate>?) {
                    // Handle removed ICE candidates if needed
                    Log.d(TAG, "ICE candidates removed: ${iceCandidates?.size}")
                }

                override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
                    newState?.let {
                        Log.d(TAG, "Connection state changed to: $it")
                        onConnectionStateChange?.invoke(it)
                    }
                }

                override fun onSignalingChange(p0: PeerConnection.SignalingState?) {
                    Log.d(TAG, "Signaling state changed: $p0")
                }
                override fun onIceConnectionChange(p0: PeerConnection.IceConnectionState?) {
                    Log.d(TAG, "ICE connection state changed: $p0")
                }
                override fun onIceConnectionReceivingChange(p0: Boolean) {}
                override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {
                    Log.d(TAG, "ICE gathering state changed: $p0")
                }
                override fun onAddStream(p0: MediaStream?) {
                    Log.d(TAG, "Stream added: ${p0?.id}")
                    p0?.audioTracks?.forEach { remoteAudioTrack ->
                        Log.d(TAG, "Remote audio track found: ${remoteAudioTrack.id()}, enabled: ${remoteAudioTrack.enabled()}")
                        remoteAudioTrack.setEnabled(true)
                        Log.d(TAG, "Remote audio track enabled for playback")
                    }
                }
                override fun onRemoveStream(p0: MediaStream?) {
                    Log.d(TAG, "Stream removed: ${p0?.id}")
                }
                override fun onDataChannel(p0: DataChannel?) {}
                override fun onRenegotiationNeeded() {
                    Log.d(TAG, "Renegotiation needed")
                }
                override fun onAddTrack(p0: RtpReceiver?, p1: Array<out MediaStream>?) {
                    Log.d(TAG, "Track added via onAddTrack: ${p0?.id()}")
                    val track = p0?.track()
                    if (track is AudioTrack) {
                        Log.d(TAG, "Remote audio track received: ${track.id()}, enabled: ${track.enabled()}")
                        track.setEnabled(true)
                        Log.d(TAG, "Remote audio track enabled for playback")
                    }
                }
            }
        )

        // Add audio track to peer connection
        audioTrack?.let { track ->
            peerConnection?.addTrack(track, listOf("stream"))
            Log.d(TAG, "Audio track added to peer connection")
        }

        val success = peerConnection != null
        Log.d(TAG, "Peer connection created: $success")
        return success
    }

    suspend fun createOffer(): String? {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        }

        return try {
            Log.d(TAG, "Creating offer...")
            val offer = peerConnection?.createOfferSuspend(constraints)
            if (offer != null) {
                Log.d(TAG, "Offer created, setting local description")
                peerConnection?.setLocalDescriptionSuspend(offer)
                val offerJson = gson.toJson(offer)
                Log.d(TAG, "Offer JSON created successfully")
                offerJson
            } else {
                Log.e(TAG, "Failed to create offer - offer is null")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exception creating offer: ${e.message}", e)
            e.printStackTrace()
            null
        }
    }

    suspend fun createAnswer(): String? {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        }

        return try {
            Log.d(TAG, "Creating answer...")
            val answer = peerConnection?.createAnswerSuspend(constraints)
            if (answer != null) {
                Log.d(TAG, "Answer created, setting local description")
                peerConnection?.setLocalDescriptionSuspend(answer)
                val answerJson = gson.toJson(answer)
                Log.d(TAG, "Answer JSON created successfully")
                answerJson
            } else {
                Log.e(TAG, "Failed to create answer - answer is null")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exception creating answer: ${e.message}", e)
            e.printStackTrace()
            null
        }
    }

    fun setRemoteDescription(sdpString: String) {
        try {
            Log.d(TAG, "Setting remote description...")
            val sessionDescription = gson.fromJson(sdpString, SessionDescription::class.java)
            peerConnection?.setRemoteDescription(SimpleSdpObserver(), sessionDescription)
            Log.d(TAG, "Remote description set successfully: ${sessionDescription.type}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set remote description: ${e.message}", e)
            e.printStackTrace()
        }
    }

    fun addIceCandidate(candidateString: String) {
        try {
            Log.d(TAG, "Adding ICE candidate...")
            val iceCandidate = gson.fromJson(candidateString, IceCandidate::class.java)
            peerConnection?.addIceCandidate(iceCandidate)
            Log.d(TAG, "ICE candidate added successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add ICE candidate: ${e.message}", e)
            e.printStackTrace()
        }
    }

    fun toggleMute(isMuted: Boolean) {
        audioTrack?.setEnabled(!isMuted)
        Log.d(TAG, "Audio muted: $isMuted")
    }

    fun disconnect() {
        if (isDisposed) return

        Log.d(TAG, "Disconnecting WebRTC...")

        try {
            audioTrack?.setEnabled(false)
        } catch (e: Exception) {
            Log.e(TAG, "Error disabling audio track: ${e.message}", e)
        }

        try {
            peerConnection?.close()
            peerConnection?.dispose()
            peerConnection = null
        } catch (e: Exception) {
            Log.e(TAG, "Error closing peer connection: ${e.message}", e)
        }

        try {
            audioTrack?.dispose()
            audioTrack = null
        } catch (e: Exception) {
            Log.e(TAG, "Error disposing audio track: ${e.message}", e)
        }

        try {
            audioSource?.dispose()
            audioSource = null
        } catch (e: Exception) {
            Log.e(TAG, "Error disposing audio source: ${e.message}", e)
        }

        // Reset audio manager
        try {
            audioManager?.mode = AudioManager.MODE_NORMAL
            audioManager?.isSpeakerphoneOn = false
            Log.d(TAG, "AudioManager reset to normal mode")
        } catch (e: Exception) {
            Log.e(TAG, "Error resetting audio manager: ${e.message}", e)
        }

        isDisposed = true
        Log.d(TAG, "WebRTC disconnected successfully")
    }

    fun cleanup() {
        Log.d(TAG, "Cleaning up WebRTC resources...")
        disconnect()

        try {
            audioDeviceModule?.release()
            audioDeviceModule = null
            Log.d(TAG, "AudioDeviceModule released")
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing audio device module: ${e.message}", e)
        }

        try {
            peerConnectionFactory?.dispose()
            peerConnectionFactory = null
            Log.d(TAG, "PeerConnectionFactory disposed")
        } catch (e: Exception) {
            Log.e(TAG, "Error disposing peer connection factory: ${e.message}", e)
        }

        Log.d(TAG, "WebRTC cleanup completed")
    }
}

// Extension functions for suspending coroutines
private suspend fun PeerConnection.createOfferSuspend(constraints: MediaConstraints): SessionDescription? {
    return suspendCoroutine { continuation ->
        createOffer(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                continuation.resume(sdp)
            }
            override fun onCreateFailure(error: String?) {
                continuation.resumeWithException(Exception(error ?: "Failed to create offer"))
            }
            override fun onSetSuccess() {}
            override fun onSetFailure(error: String?) {}
        }, constraints)
    }
}

private suspend fun PeerConnection.createAnswerSuspend(constraints: MediaConstraints): SessionDescription? {
    return suspendCoroutine { continuation ->
        createAnswer(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                continuation.resume(sdp)
            }
            override fun onCreateFailure(error: String?) {
                continuation.resumeWithException(Exception(error ?: "Failed to create answer"))
            }
            override fun onSetSuccess() {}
            override fun onSetFailure(error: String?) {}
        }, constraints)
    }
}

private suspend fun PeerConnection.setLocalDescriptionSuspend(sdp: SessionDescription?) {
    return suspendCoroutine { continuation ->
        setLocalDescription(object : SdpObserver {
            override fun onSetSuccess() {
                continuation.resume(Unit)
            }
            override fun onSetFailure(error: String?) {
                continuation.resumeWithException(Exception(error ?: "Failed to set local description"))
            }
            override fun onCreateSuccess(p0: SessionDescription?) {}
            override fun onCreateFailure(p0: String?) {}
        }, sdp)
    }
}

// Simple SDP Observer
private class SimpleSdpObserver : SdpObserver {
    override fun onCreateSuccess(p0: SessionDescription?) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(p0: String?) {}
    override fun onSetFailure(p0: String?) {}
}