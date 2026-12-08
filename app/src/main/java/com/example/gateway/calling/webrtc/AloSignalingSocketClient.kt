package com.example.gateway.calling.webrtc

import com.example.gateway.calling.remote.SignalingSignalFrame
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * Authenticated WebSocket signaling transport for ALO WebRTC call setup, SDP offer/answer,
 * ICE candidate trickling, hold/transfer/escalation signals, and presence synchronization.
 */
class AloSignalingSocketClient(
    private val okHttpClient: OkHttpClient
) {
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val adapter = moshi.adapter(SignalingSignalFrame::class.java)

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _incomingFrames = MutableSharedFlow<SignalingSignalFrame>(extraBufferCapacity = 64)
    val incomingFrames: SharedFlow<SignalingSignalFrame> = _incomingFrames.asSharedFlow()

    @Volatile
    private var webSocket: WebSocket? = null

    fun connect(
        wssUrl: String,
        bearerToken: String,
        actorId: String,
        actorRole: String,
        branchId: String
    ) {
        val cleanUrl = wssUrl.trim()
        if (!cleanUrl.startsWith("wss://")) {
            _lastError.value = "Signaling WebSocket must use wss://"
            return
        }
        disconnect()

        val request = Request.Builder()
            .url(cleanUrl)
            .header("Authorization", "Bearer $bearerToken")
            .header("X-ALO-Actor-Id", actorId)
            .header("X-ALO-Role", actorRole)
            .header("X-ALO-Branch-Id", branchId)
            .build()

        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _connected.value = true
                _lastError.value = null
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = runCatching { adapter.fromJson(text) }.getOrNull() ?: return
                _incomingFrames.tryEmit(frame)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                _connected.value = false
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _connected.value = false
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _connected.value = false
                _lastError.value = response?.let { "HTTP ${it.code}: ${it.message}" } ?: t.message
            }
        })
    }

    fun sendFrame(frame: SignalingSignalFrame): Boolean {
        val ws = webSocket ?: return false
        val json = runCatching { adapter.toJson(frame) }.getOrNull() ?: return false
        return ws.send(json)
    }

    fun disconnect() {
        runCatching { webSocket?.close(1000, "client_disconnect") }
        webSocket = null
        _connected.value = false
    }
}
