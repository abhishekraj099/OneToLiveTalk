package com.example.onetolivetalk.service

import android.content.Context
import com.google.gson.Gson
import org.webrtc.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

class WebRTCManager(private val context: Context) {

    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null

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
        initializePeerConnectionFactory()
        setupAudio()
    }

    private fun initializePeerConnectionFactory() {
        val options = PeerConnectionFactory.InitializationOptions.builder(context)
            .setEnableInternalTracer(true)
            .setFieldTrials("")
            .createInitializationOptions()

        PeerConnectionFactory.initialize(options)

        val encoderFactory = DefaultVideoEncoderFactory(null, false, false)
        val decoderFactory = DefaultVideoDecoderFactory(null)

        peerConnectionFactory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .setOptions(PeerConnectionFactory.Options().apply {
                disableEncryption = false
                disableNetworkMonitor = false
            })
            .createPeerConnectionFactory()
    }

    private fun setupAudio() {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
        }

        audioSource = peerConnectionFactory?.createAudioSource(constraints)
        audioTrack = peerConnectionFactory?.createAudioTrack("audio_track", audioSource)
        audioTrack?.setEnabled(true)
    }

    fun createPeerConnection(): Boolean {
        if (isDisposed) {
            isDisposed = false
            setupAudio()
        }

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
                    iceCandidate?.let { onIceCandidateListener?.invoke(it) }
                }

                override fun onIceCandidatesRemoved(iceCandidates: Array<out IceCandidate>?) {
                    // Handle removed ICE candidates if needed
                }

                override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
                    newState?.let { onConnectionStateChange?.invoke(it) }
                }

                override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
                override fun onIceConnectionChange(p0: PeerConnection.IceConnectionState?) {}
                override fun onIceConnectionReceivingChange(p0: Boolean) {}
                override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
                override fun onAddStream(p0: MediaStream?) {}
                override fun onRemoveStream(p0: MediaStream?) {}
                override fun onDataChannel(p0: DataChannel?) {}
                override fun onRenegotiationNeeded() {}
                override fun onAddTrack(p0: RtpReceiver?, p1: Array<out MediaStream>?) {}
            }
        )

        // Add audio track to peer connection
        audioTrack?.let { track ->
            peerConnection?.addTrack(track, listOf("stream"))
        }

        return peerConnection != null
    }

    suspend fun createOffer(): String? {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        }

        return try {
            val offer = peerConnection?.createOfferSuspend(constraints)
            if (offer != null) {
                peerConnection?.setLocalDescriptionSuspend(offer)
                gson.toJson(offer)
            } else {
                null
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    suspend fun createAnswer(): String? {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        }

        return try {
            val answer = peerConnection?.createAnswerSuspend(constraints)
            if (answer != null) {
                peerConnection?.setLocalDescriptionSuspend(answer)
                gson.toJson(answer)
            } else {
                null
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun setRemoteDescription(sdpString: String) {
        try {
            val sessionDescription = gson.fromJson(sdpString, SessionDescription::class.java)
            peerConnection?.setRemoteDescription(SimpleSdpObserver(), sessionDescription)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun addIceCandidate(candidateString: String) {
        try {
            val iceCandidate = gson.fromJson(candidateString, IceCandidate::class.java)
            peerConnection?.addIceCandidate(iceCandidate)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun toggleMute(isMuted: Boolean) {
        audioTrack?.setEnabled(!isMuted)
    }

    fun disconnect() {
        if (isDisposed) return

        try {
            audioTrack?.setEnabled(false)
        } catch (e: Exception) {
            e.printStackTrace()
        }

        try {
            peerConnection?.close()
            peerConnection?.dispose()
            peerConnection = null
        } catch (e: Exception) {
            e.printStackTrace()
        }

        try {
            audioTrack?.dispose()
            audioTrack = null
        } catch (e: Exception) {
            e.printStackTrace()
        }

        try {
            audioSource?.dispose()
            audioSource = null
        } catch (e: Exception) {
            e.printStackTrace()
        }

        isDisposed = true
    }

    fun cleanup() {
        disconnect()
        try {
            peerConnectionFactory?.dispose()
            peerConnectionFactory = null
        } catch (e: Exception) {
            e.printStackTrace()
        }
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