package com.example.gateway.webhook

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class MqttPublishConfig(
    val host: String,
    val port: Int,
    val useTls: Boolean,
    val clientId: String,
    val username: String = "",
    val password: String = "",
    val keepAliveSeconds: Int = 30,
    val connectTimeoutMs: Int = 8_000,
    val readTimeoutMs: Int = 8_000
)

object MqttTopicBuilder {
    fun normalizePrefix(prefix: String): String {
        return prefix.trim().trim('/').ifBlank { "alo/gateway" }
    }

    fun simTelemetryTopic(prefix: String, deviceId: String): String {
        val cleanDevice = deviceId.trim().ifBlank { "local" }
        return "${normalizePrefix(prefix)}/$cleanDevice/telemetry"
    }

    fun deliveryReportTopic(prefix: String, deviceId: String): String {
        val cleanDevice = deviceId.trim().ifBlank { "local" }
        return "${normalizePrefix(prefix)}/$cleanDevice/delivery"
    }

    fun heartbeatTopic(prefix: String, deviceId: String): String {
        val cleanDevice = deviceId.trim().ifBlank { "local" }
        return "${normalizePrefix(prefix)}/$cleanDevice/heartbeat"
    }
}

/**
 * Pure-Kotlin MQTT v3.1.1 wire-protocol publisher using standard Java Socket / SSLSocket.
 * Enables zero-dependency telemetry and delivery-status streaming to Mosquitto, EMQX,
 * HiveMQ, or any internal ALO Labs MQTT broker over TLS (8883) or LAN TCP (1883).
 */
class MqttTelemetryClient {

    suspend fun publish(
        config: MqttPublishConfig,
        topic: String,
        payloadJson: String,
        qos: Int = 1,
        retain: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanHost = config.host.trim()
        if (cleanHost.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("MQTT broker host is empty."))
        }
        if (config.port !in 1..65535) {
            return@withContext Result.failure(IllegalArgumentException("MQTT port must be between 1 and 65535."))
        }
        if (topic.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("MQTT topic cannot be empty."))
        }

        val effectiveQos = qos.coerceIn(0, 1)
        var socket: Socket? = null
        try {
            socket = openSocket(cleanHost, config.port, config.useTls, config.connectTimeoutMs, config.readTimeoutMs)
            val out: OutputStream = socket.getOutputStream()
            val input = DataInputStream(socket.getInputStream())

            val connectFrame = encodeConnect(
                clientId = config.clientId.ifBlank { "alo-gw-client" },
                username = config.username,
                password = config.password,
                keepAliveSeconds = config.keepAliveSeconds
            )
            out.write(connectFrame)
            out.flush()

            val connAckCode = readConnAck(input)
            if (connAckCode != 0) {
                return@withContext Result.failure(
                    IllegalStateException("MQTT CONNACK rejected: ${describeConnAck(connAckCode)} (code $connAckCode)")
                )
            }

            val packetId = if (effectiveQos == 1) 1 else null
            val publishFrame = encodePublish(
                topic = topic,
                payload = payloadJson.toByteArray(StandardCharsets.UTF_8),
                qos = effectiveQos,
                retain = retain,
                packetId = packetId
            )
            out.write(publishFrame)
            out.flush()

            if (effectiveQos == 1 && packetId != null) {
                readPubAck(input, packetId)
            }

            runCatching {
                out.write(encodeDisconnect())
                out.flush()
            }
            Result.success(Unit)
        } catch (ex: Exception) {
            Result.failure(ex)
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun openSocket(
        host: String,
        port: Int,
        useTls: Boolean,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): Socket {
        val rawSocket = Socket()
        rawSocket.soTimeout = readTimeoutMs
        rawSocket.connect(InetSocketAddress(host, port), connectTimeoutMs)
        if (!useTls) return rawSocket
        val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val sslSocket = sslFactory.createSocket(rawSocket, host, port, true) as SSLSocket
        sslSocket.soTimeout = readTimeoutMs
        sslSocket.startHandshake()
        return sslSocket
    }

    private fun readConnAck(input: DataInputStream): Int {
        val header = input.readUnsignedByte()
        if (header != 0x20) {
            throw IllegalStateException("Unexpected MQTT packet type while waiting for CONNACK: 0x${header.toString(16)}")
        }
        val remainingLen = input.readUnsignedByte()
        if (remainingLen < 2) {
            throw IllegalStateException("Invalid MQTT CONNACK remaining length: $remainingLen")
        }
        input.readUnsignedByte() // session present flags
        val returnCode = input.readUnsignedByte()
        repeat((remainingLen - 2).coerceAtLeast(0)) { input.readUnsignedByte() }
        return returnCode
    }

    private fun readPubAck(input: DataInputStream, expectedPacketId: Int) {
        val header = input.readUnsignedByte()
        if (header != 0x40) {
            throw IllegalStateException("Unexpected MQTT packet type while waiting for PUBACK: 0x${header.toString(16)}")
        }
        val remainingLen = input.readUnsignedByte()
        if (remainingLen != 2) {
            throw IllegalStateException("Invalid MQTT PUBACK remaining length: $remainingLen")
        }
        val ackId = input.readUnsignedShort()
        if (ackId != expectedPacketId) {
            throw IllegalStateException("MQTT PUBACK packet ID mismatch (expected $expectedPacketId, got $ackId)")
        }
    }

    companion object {
        fun encodeConnect(
            clientId: String,
            username: String = "",
            password: String = "",
            keepAliveSeconds: Int = 30
        ): ByteArray {
            val variableHeader = ByteArrayOutputStream().apply {
                writeUtf8String("MQTT")
                write(0x04) // MQTT v3.1.1 protocol level
                var connectFlags = 0x02 // Clean Session
                val hasUser = username.isNotBlank()
                val hasPass = hasUser && password.isNotEmpty()
                if (hasUser) connectFlags = connectFlags or 0x80
                if (hasPass) connectFlags = connectFlags or 0x40
                write(connectFlags)
                val clampedKeepAlive = keepAliveSeconds.coerceIn(5, 3600)
                write((clampedKeepAlive ushr 8) and 0xFF)
                write(clampedKeepAlive and 0xFF)
            }

            val payload = ByteArrayOutputStream().apply {
                writeUtf8String(clientId)
                if (username.isNotBlank()) {
                    writeUtf8String(username)
                    if (password.isNotEmpty()) {
                        writeUtf8String(password)
                    }
                }
            }

            val body = ByteArrayOutputStream().apply {
                write(variableHeader.toByteArray())
                write(payload.toByteArray())
            }.toByteArray()

            return ByteArrayOutputStream().apply {
                write(0x10) // CONNECT
                writeRemainingLength(body.size)
                write(body)
            }.toByteArray()
        }

        fun encodePublish(
            topic: String,
            payload: ByteArray,
            qos: Int = 0,
            retain: Boolean = false,
            packetId: Int? = null
        ): ByteArray {
            val effectiveQos = qos.coerceIn(0, 1)
            val fixedHeaderByte = 0x30 or (effectiveQos shl 1) or (if (retain) 0x01 else 0x00)
            val body = ByteArrayOutputStream().apply {
                writeUtf8String(topic)
                if (effectiveQos == 1) {
                    val id = (packetId ?: 1) and 0xFFFF
                    write((id ushr 8) and 0xFF)
                    write(id and 0xFF)
                }
                write(payload)
            }.toByteArray()

            return ByteArrayOutputStream().apply {
                write(fixedHeaderByte)
                writeRemainingLength(body.size)
                write(body)
            }.toByteArray()
        }

        fun encodeDisconnect(): ByteArray = byteArrayOf(0xE0.toByte(), 0x00)

        fun encodeRemainingLength(length: Int): ByteArray {
            var x = length.coerceAtLeast(0)
            val out = ByteArrayOutputStream()
            do {
                var encodedByte = x % 128
                x /= 128
                if (x > 0) encodedByte = encodedByte or 128
                out.write(encodedByte)
            } while (x > 0)
            return out.toByteArray()
        }

        fun describeConnAck(code: Int): String = when (code) {
            0 -> "Accepted"
            1 -> "Unacceptable protocol version"
            2 -> "Identifier rejected"
            3 -> "Server unavailable"
            4 -> "Bad username or password"
            5 -> "Not authorized"
            else -> "Unknown error"
        }

        private fun ByteArrayOutputStream.writeUtf8String(value: String) {
            val bytes = value.toByteArray(StandardCharsets.UTF_8)
            write((bytes.size ushr 8) and 0xFF)
            write(bytes.size and 0xFF)
            write(bytes)
        }

        private fun ByteArrayOutputStream.writeRemainingLength(length: Int) {
            write(encodeRemainingLength(length))
        }
    }
}
