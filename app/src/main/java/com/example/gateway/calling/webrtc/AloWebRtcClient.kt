package com.example.gateway.calling.webrtc

import android.content.Context
import com.example.gateway.calling.domain.AloCallingEngine
import com.example.gateway.calling.domain.CallQualitySnapshot
import com.example.gateway.calling.domain.TurnIceServerConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule

interface WebRtcCallbacks {
    fun onLocalSdpCreated(sdp: SessionDescription)
    fun onIceCandidateGenerated(candidate: IceCandidate)
    fun onPeerConnectionStateChanged(newState: PeerConnection.PeerConnectionState)
    fun onRemoteVideoTrackReceived(track: VideoTrack?)
    fun onError(message: String)
}

/**
 * Wraps real org.webrtc.* PeerConnectionFactory, Audio/Video tracks, Camera2Enumerator,
 * dynamic STUN + short-lived TURN ICE configuration, ICE restart, and RTCStats quality polling.
 */
class AloWebRtcClient(
    private val context: Context
) {
    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null

    private val _localVideoTrackFlow = MutableStateFlow<VideoTrack?>(null)
    val localVideoTrackFlow: StateFlow<VideoTrack?> = _localVideoTrackFlow.asStateFlow()

    private val _remoteVideoTrackFlow = MutableStateFlow<VideoTrack?>(null)
    val remoteVideoTrackFlow: StateFlow<VideoTrack?> = _remoteVideoTrackFlow.asStateFlow()

    private val _qualityFlow = MutableStateFlow(CallQualitySnapshot())
    val qualityFlow: StateFlow<CallQualitySnapshot> = _qualityFlow.asStateFlow()

    fun getEglContext(): EglBase.Context? {
        ensureInitialized()
        return eglBase?.eglBaseContext
    }

    @Synchronized
    private fun ensureInitialized() {
        if (factory != null) return
        val egl = EglBase.create()
        eglBase = egl
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
        )
        val audioDeviceModule = JavaAudioDeviceModule.builder(context.applicationContext)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .createAudioDeviceModule()

        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioDeviceModule)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        audioDeviceModule.release()
    }

    fun startPeerSession(
        iceConfigs: List<TurnIceServerConfig>,
        enableVideo: Boolean,
        hasMicPermission: Boolean,
        hasCameraPermission: Boolean,
        callbacks: WebRtcCallbacks
    ) {
        ensureInitialized()
        closeSession()

        val webRtcIceServers = iceConfigs.mapNotNull { cfg ->
            if (cfg.urls.isEmpty()) return@mapNotNull null
            val builder = PeerConnection.IceServer.builder(cfg.urls)
            if (!cfg.username.isNullOrBlank()) builder.setUsername(cfg.username)
            if (!cfg.credential.isNullOrBlank()) builder.setPassword(cfg.credential)
            builder.createIceServer()
        }

        val rtcConfig = PeerConnection.RTCConfiguration(webRtcIceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        val pcFactory = factory ?: run {
            callbacks.onError("WebRTC factory initialization failed.")
            return
        }

        val pc = pcFactory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit
            override fun onIceCandidate(candidate: IceCandidate?) {
                if (candidate != null) callbacks.onIceCandidateGenerated(candidate)
            }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
            override fun onAddStream(stream: MediaStream?) = Unit
            override fun onRemoveStream(stream: MediaStream?) = Unit
            override fun onDataChannel(dc: DataChannel?) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
                if (newState != null) callbacks.onPeerConnectionStateChanged(newState)
            }
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                val track = receiver?.track()
                if (track is VideoTrack) {
                    _remoteVideoTrackFlow.value = track
                    callbacks.onRemoteVideoTrackReceived(track)
                }
            }
        })

        if (pc == null) {
            callbacks.onError("Failed to create WebRTC PeerConnection.")
            return
        }
        peerConnection = pc

        if (hasMicPermission) {
            val audioConstraints = MediaConstraints()
            val aSrc = pcFactory.createAudioSource(audioConstraints)
            audioSource = aSrc
            val aTrack = pcFactory.createAudioTrack("alo-audio-0", aSrc)
            aTrack.setEnabled(true)
            localAudioTrack = aTrack
            pc.addTrack(aTrack, listOf("alo-stream"))
        }

        if (enableVideo && hasCameraPermission) {
            startLocalVideoTrack(pcFactory, pc)
        }
    }

    private fun startLocalVideoTrack(pcFactory: PeerConnectionFactory, pc: PeerConnection) {
        val enumerator = Camera2Enumerator(context)
        val deviceNames = enumerator.deviceNames
        val chosen = deviceNames.firstOrNull { enumerator.isFrontFacing(it) } ?: deviceNames.firstOrNull()
            ?: return
        val capturer = enumerator.createCapturer(chosen, null) ?: return
        videoCapturer = capturer
        val egl = eglBase ?: return
        val helper = SurfaceTextureHelper.create("AloVideoCapture", egl.eglBaseContext)
        surfaceTextureHelper = helper
        val vSrc = pcFactory.createVideoSource(capturer.isScreencast)
        videoSource = vSrc
        capturer.initialize(helper, context.applicationContext, vSrc.capturerObserver)
        runCatching { capturer.startCapture(640, 480, 24) }
        val vTrack = pcFactory.createVideoTrack("alo-video-0", vSrc)
        vTrack.setEnabled(true)
        localVideoTrack = vTrack
        _localVideoTrackFlow.value = vTrack
        pc.addTrack(vTrack, listOf("alo-stream"))
    }

    fun createOffer(callbacks: WebRtcCallbacks, iceRestart: Boolean = false) {
        val pc = peerConnection ?: return
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
            if (iceRestart) {
                mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
            }
        }
        pc.createOffer(simpleSdpObserver(
            onCreated = { sdp ->
                pc.setLocalDescription(simpleSdpObserver(), sdp)
                callbacks.onLocalSdpCreated(sdp)
            },
            onFail = callbacks::onError
        ), constraints)
    }

    fun applyRemoteOfferAndCreateAnswer(remoteSdp: String, callbacks: WebRtcCallbacks) {
        val pc = peerConnection ?: return
        val offer = SessionDescription(SessionDescription.Type.OFFER, remoteSdp)
        pc.setRemoteDescription(simpleSdpObserver(
            onSuccess = {
                val constraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
                }
                pc.createAnswer(simpleSdpObserver(
                    onCreated = { answer ->
                        pc.setLocalDescription(simpleSdpObserver(), answer)
                        callbacks.onLocalSdpCreated(answer)
                    },
                    onFail = callbacks::onError
                ), constraints)
            },
            onFail = callbacks::onError
        ), offer)
    }

    fun applyRemoteAnswer(remoteSdp: String, callbacks: WebRtcCallbacks) {
        val pc = peerConnection ?: return
        val answer = SessionDescription(SessionDescription.Type.ANSWER, remoteSdp)
        pc.setRemoteDescription(simpleSdpObserver(onFail = callbacks::onError), answer)
    }

    fun addRemoteIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
        peerConnection?.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidate))
    }

    fun setMicMuted(muted: Boolean) {
        localAudioTrack?.setEnabled(!muted)
    }

    fun setHoldState(onHold: Boolean, wasMicMuted: Boolean, wasCameraEnabled: Boolean) {
        localAudioTrack?.setEnabled(!onHold && !wasMicMuted)
        localVideoTrack?.setEnabled(!onHold && wasCameraEnabled)
    }

    fun setCameraEnabled(enabled: Boolean) {
        localVideoTrack?.setEnabled(enabled)
    }

    fun switchCamera(onSwitched: (Boolean) -> Unit) {
        val capturer = videoCapturer ?: return
        capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) = onSwitched(isFrontCamera)
            override fun onCameraSwitchError(errorDescription: String?) = Unit
        })
    }

    fun sampleConnectionQuality() {
        val pc = peerConnection ?: return
        pc.getStats { report ->
            var rttMs: Int? = null
            var lossPct: Double? = null
            var usingRelay = false

            report.statsMap.values.forEach { stats ->
                when (stats.type) {
                    "candidate-pair" -> {
                        val nominated = stats.members["nominated"] as? Boolean ?: false
                        val state = stats.members["state"] as? String
                        if (nominated || state == "succeeded") {
                            val rttSec = (stats.members["currentRoundTripTime"] as? Number)?.toDouble()
                            if (rttSec != null) {
                                rttMs = (rttSec * 1000.0).toInt()
                            }
                            val localCandId = stats.members["localCandidateId"] as? String
                            val localCand = localCandId?.let { report.statsMap[it] }
                            if (localCand?.members?.get("candidateType") == "relay") {
                                usingRelay = true
                            }
                        }
                    }
                    "inbound-rtp" -> {
                        val lost = (stats.members["packetsLost"] as? Number)?.toLong() ?: 0L
                        val recv = (stats.members["packetsReceived"] as? Number)?.toLong() ?: 0L
                        val total = lost + recv
                        if (total > 0) {
                            lossPct = (lost.toDouble() / total.toDouble()) * 100.0
                        }
                    }
                }
            }

            _qualityFlow.value = CallQualitySnapshot(
                quality = AloCallingEngine.classifyNetworkQuality(rttMs, lossPct),
                rttMs = rttMs,
                packetLossPercent = lossPct,
                usingTurnRelay = usingRelay
            )
        }
    }

    fun closeSession() {
        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        videoCapturer = null
        runCatching { surfaceTextureHelper?.dispose() }
        surfaceTextureHelper = null
        runCatching { localVideoTrack?.dispose() }
        localVideoTrack = null
        _localVideoTrackFlow.value = null
        _remoteVideoTrackFlow.value = null
        runCatching { videoSource?.dispose() }
        videoSource = null
        runCatching { localAudioTrack?.dispose() }
        localAudioTrack = null
        runCatching { audioSource?.dispose() }
        audioSource = null
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null
        _qualityFlow.value = CallQualitySnapshot()
    }

    private fun simpleSdpObserver(
        onCreated: (SessionDescription) -> Unit = {},
        onSuccess: () -> Unit = {},
        onFail: (String) -> Unit = {}
    ): SdpObserver = object : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) {
            if (sdp != null) onCreated(sdp)
        }
        override fun onSetSuccess() = onSuccess()
        override fun onCreateFailure(error: String?) = onFail(error ?: "SDP create failed")
        override fun onSetFailure(error: String?) = onFail(error ?: "SDP set failed")
    }
}
