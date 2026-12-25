package com.example.gateway.otp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Pure-Kotlin self-hosted SMTP client (Gmail App Password or own domain SMTP)
 * supporting port 465 (SMTPS) and port 587 (STARTTLS + AUTH LOGIN) with zero external libraries or paid APIs.
 */
object FreeSmtpClient {

    data class SmtpConfig(
        val host: String,
        val port: Int,
        val username: String,
        val password: String,
        val fromEmail: String,
        val fromName: String = "ALO Student Verify"
    )

    suspend fun sendEmail(
        config: SmtpConfig,
        toEmail: String,
        subject: String,
        plainBody: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (config.host.isBlank() || config.username.isBlank() || config.password.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("SMTP host, username, and app password are required."))
        }

        runCatching {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val rawSocket = Socket()
            rawSocket.connect(InetSocketAddress(config.host.trim(), config.port), 8_000)
            rawSocket.soTimeout = 10_000

            val activeSocket: Socket = if (config.port == 465) {
                (factory.createSocket(rawSocket, config.host.trim(), config.port, true) as SSLSocket).apply {
                    startHandshake()
                }
            } else {
                rawSocket
            }

            activeSocket.use { sock ->
                var reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                var writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8))

                expectCode(readSmtpResponse(reader), 220, "SMTP greeting")
                sendLine(writer, "EHLO alolabs.internal")
                expectCode(readSmtpResponse(reader), 250, "EHLO")

                if (config.port != 465) {
                    sendLine(writer, "STARTTLS")
                    expectCode(readSmtpResponse(reader), 220, "STARTTLS")
                    val tlsSocket = (factory.createSocket(sock, config.host.trim(), config.port, true) as SSLSocket).apply {
                        startHandshake()
                    }
                    reader = BufferedReader(InputStreamReader(tlsSocket.getInputStream(), StandardCharsets.UTF_8))
                    writer = BufferedWriter(OutputStreamWriter(tlsSocket.getOutputStream(), StandardCharsets.UTF_8))
                    sendLine(writer, "EHLO alolabs.internal")
                    expectCode(readSmtpResponse(reader), 250, "EHLO TLS")
                }

                sendLine(writer, "AUTH LOGIN")
                expectCode(readSmtpResponse(reader), 334, "AUTH LOGIN")
                sendLine(writer, android.util.Base64.encodeToString(config.username.toByteArray(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP))
                expectCode(readSmtpResponse(reader), 334, "AUTH USER")
                sendLine(writer, android.util.Base64.encodeToString(config.password.toByteArray(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP))
                expectCode(readSmtpResponse(reader), 235, "AUTH PASS")

                val cleanFrom = config.fromEmail.ifBlank { config.username }.trim()
                sendLine(writer, "MAIL FROM:<$cleanFrom>")
                expectCode(readSmtpResponse(reader), 250, "MAIL FROM")

                sendLine(writer, "RCPT TO:<${toEmail.trim()}>")
                expectCode(readSmtpResponse(reader), 250, "RCPT TO")

                sendLine(writer, "DATA")
                expectCode(readSmtpResponse(reader), 354, "DATA")

                val safeMessage = buildRfc822Message(
                    fromName = config.fromName,
                    fromEmail = cleanFrom,
                    toEmail = toEmail.trim(),
                    subject = subject,
                    body = plainBody
                )
                writer.write(safeMessage)
                writer.write("\r\n.\r\n")
                writer.flush()
                expectCode(readSmtpResponse(reader), 250, "SMTP message commit")

                runCatching {
                    sendLine(writer, "QUIT")
                }
                "Sent via ${config.host}:${config.port} ($cleanFrom)"
            }
        }
    }

    internal fun buildRfc822Message(
        fromName: String,
        fromEmail: String,
        toEmail: String,
        subject: String,
        body: String
    ): String {
        val cleanSubject = subject.replace("\r", " ").replace("\n", " ").trim()
        val escapedBody = body.replace("\r\n", "\n").split("\n").joinToString("\r\n") { line ->
            if (line.startsWith(".")) ".$line" else line
        }
        return buildString {
            append("From: \"$fromName\" <$fromEmail>\r\n")
            append("To: <$toEmail>\r\n")
            append("Subject: $cleanSubject\r\n")
            append("MIME-Version: 1.0\r\n")
            append("Content-Type: text/plain; charset=UTF-8\r\n")
            append("\r\n")
            append(escapedBody)
        }
    }

    private fun sendLine(writer: BufferedWriter, command: String) {
        writer.write(command)
        writer.write("\r\n")
        writer.flush()
    }

    private fun readSmtpResponse(reader: BufferedReader): Pair<Int, String> {
        val sb = StringBuilder()
        var code = -1
        while (true) {
            val line = reader.readLine() ?: break
            sb.appendLine(line)
            if (line.length >= 3 && line.substring(0, 3).all { it.isDigit() }) {
                code = line.substring(0, 3).toInt()
                if (line.length == 3 || line[3] == ' ') {
                    break
                }
            } else {
                break
            }
        }
        return code to sb.toString().trim()
    }

    private fun expectCode(response: Pair<Int, String>, expected: Int, stage: String) {
        if (response.first != expected) {
            throw IllegalStateException("$stage failed (${response.first}): ${response.second}")
        }
    }
}
