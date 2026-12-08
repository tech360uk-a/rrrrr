package com.example.gateway.calling.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapCalls
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.gateway.calling.domain.ActiveCallUiState
import com.example.gateway.calling.domain.AudioOutputRoute
import com.example.gateway.calling.domain.CallSessionState
import com.example.gateway.calling.domain.CallType
import com.example.gateway.calling.domain.CallingRole
import com.example.gateway.calling.domain.CounselorDirectoryItem
import com.example.gateway.ui.components.StatusPill
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldSignal
import com.example.ui.theme.MonoLabelStyle
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

@Composable
fun ActiveCallOverlay(
    call: ActiveCallUiState,
    activeRole: CallingRole,
    eglContext: EglBase.Context?,
    localVideoTrack: VideoTrack?,
    remoteVideoTrack: VideoTrack?,
    counselors: List<CounselorDirectoryItem>,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onEndCall: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleCamera: () -> Unit,
    onSwitchCamera: () -> Unit,
    onToggleHold: () -> Unit,
    onSelectAudioRoute: (AudioOutputRoute) -> Unit,
    onReconnectIce: () -> Unit,
    onTransfer: (CounselorDirectoryItem) -> Unit,
    onDismiss: () -> Unit
) {
    if (call.sessionState == CallSessionState.IDLE) return

    val statusColor = when (call.sessionState) {
        CallSessionState.CONNECTED -> EmeraldSignal
        CallSessionState.RECONNECTING, CallSessionState.ON_HOLD, CallSessionState.RINGING_INCOMING,
        CallSessionState.RINGING_OUTGOING, CallSessionState.DIALING, CallSessionState.CONNECTING -> AmberTelemetry
        CallSessionState.FAILED, CallSessionState.ENDED -> CoralAlert
        else -> CyanElectric
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = Color(0xFF0E1726),
        border = BorderStroke(1.5.dp, statusColor.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = call.peerName.ifBlank { "ALO Consultation" },
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White
                    )
                    Text(
                        text = call.peerSubtitle.ifBlank { call.callId },
                        style = MonoLabelStyle,
                        color = Color(0xFF94A3B8)
                    )
                }
                StatusPill(label = call.sessionState.label, toneColor = statusColor)
            }

            if (!call.statusBanner.isNullOrBlank()) {
                Text(
                    text = call.statusBanner,
                    style = MaterialTheme.typography.bodyMedium,
                    color = CyanElectric
                )
            }

            // Quality + Transport Telemetry Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(
                    label = "QUALITY: ${call.quality.quality.label}",
                    toneColor = CyanElectric
                )
                if (call.quality.rttMs != null) {
                    Text(
                        text = "RTT ${call.quality.rttMs}ms",
                        style = MonoLabelStyle,
                        color = Color.White
                    )
                }
                if (call.quality.usingTurnRelay) {
                    StatusPill(label = "TURN RELAY", toneColor = AmberTelemetry)
                }
            }

            // Video Stage when active Video call & EGL is ready
            if (call.callType == CallType.VIDEO && eglContext != null &&
                (remoteVideoTrack != null || localVideoTrack != null)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black)
                ) {
                    if (remoteVideoTrack != null) {
                        WebRtcSurfaceView(
                            eglContext = eglContext,
                            videoTrack = remoteVideoTrack,
                            mirror = false,
                            modifier = Modifier.matchParentSize()
                        )
                    } else {
                        Text(
                            text = "Awaiting remote video stream...",
                            color = Color(0xFF94A3B8),
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }

                    if (localVideoTrack != null && call.isCameraEnabled) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(10.dp)
                                .size(width = 88.dp, height = 116.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF1E293B))
                        ) {
                            WebRtcSurfaceView(
                                eglContext = eglContext,
                                videoTrack = localVideoTrack,
                                mirror = call.isFrontCamera,
                                modifier = Modifier.matchParentSize()
                            )
                        }
                    }
                }
            }

            // Audio Route Selection
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                call.availableAudioRoutes.forEach { route ->
                    FilterChip(
                        selected = call.audioRoute == route,
                        onClick = { onSelectAudioRoute(route) },
                        label = { Text(route.label) }
                    )
                }
            }

            // Controls based on session phase
            when (call.sessionState) {
                CallSessionState.RINGING_INCOMING -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onAccept,
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldSignal),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("accept_call_button")
                        ) {
                            Icon(Icons.Default.Call, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Accept")
                        }
                        Button(
                            onClick = onReject,
                            colors = ButtonDefaults.buttonColors(containerColor = CoralAlert),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("reject_call_button")
                        ) {
                            Icon(Icons.Default.CallEnd, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Reject")
                        }
                    }
                }

                CallSessionState.ENDED, CallSessionState.FAILED -> {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("dismiss_call_button")
                    ) {
                        Text("Close Call Summary")
                    }
                }

                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onToggleMute,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("mute_call_button")
                        ) {
                            Icon(
                                imageVector = if (call.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                                contentDescription = null
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (call.isMuted) "Unmute" else "Mute")
                        }

                        if (call.callType == CallType.VIDEO) {
                            OutlinedButton(
                                onClick = onToggleCamera,
                                enabled = call.hasCameraPermission,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Icon(
                                    imageVector = if (call.isCameraEnabled) Icons.Default.Videocam else Icons.Default.VideocamOff,
                                    contentDescription = null
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (call.isCameraEnabled) "Cam Off" else "Cam On")
                            }
                            OutlinedButton(
                                onClick = onSwitchCamera,
                                modifier = Modifier.height(48.dp)
                            ) {
                                Icon(Icons.Default.Cameraswitch, contentDescription = "Switch camera")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onToggleHold,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(
                                imageVector = if (call.isOnHold) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = null
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (call.isOnHold) "Resume" else "Hold")
                        }
                        OutlinedButton(
                            onClick = onReconnectIce,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Reconnect")
                        }
                    }

                    if (activeRole != CallingRole.STUDENT && counselors.isNotEmpty()) {
                        Text(
                            text = "Transfer Call (Same Branch / Overflow):",
                            style = MonoLabelStyle,
                            color = Color(0xFF94A3B8)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            counselors.take(5).forEach { target ->
                                OutlinedButton(
                                    onClick = { onTransfer(target) },
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Icon(Icons.Default.SwapCalls, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(target.displayName)
                                }
                            }
                        }
                    }

                    Button(
                        onClick = onEndCall,
                        colors = ButtonDefaults.buttonColors(containerColor = CoralAlert),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("end_call_button")
                    ) {
                        Icon(Icons.Default.CallEnd, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (call.sessionState == CallSessionState.DIALING || call.sessionState == CallSessionState.RINGING_OUTGOING) "Cancel Call" else "End Call")
                    }
                }
            }
        }
    }
}

@Composable
private fun WebRtcSurfaceView(
    eglContext: EglBase.Context,
    videoTrack: VideoTrack,
    mirror: Boolean,
    modifier: Modifier = Modifier
) {
    DisposableEffect(videoTrack) {
        onDispose { }
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                init(eglContext, null)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                setEnableHardwareScaler(true)
                setMirror(mirror)
                videoTrack.addSink(this)
            }
        },
        update = { view ->
            view.setMirror(mirror)
        },
        onRelease = { view ->
            runCatching { videoTrack.removeSink(view) }
            runCatching { view.release() }
        }
    )
}
