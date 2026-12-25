package com.example.gateway.security

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

enum class PairingProtocolMode(val label: String) {
    CLUSTER_ENROLL("ALO Cluster (/devices/enroll)"),
    PLATFORM_PAIRING("Independent Platform (/api/v1/pairing-sessions/claim)")
}

data class ClusterProvisioningPayload(
    val clusterUrl: String,
    val enrollmentToken: String,
    val organizationId: String = "ALO_CRM",
    val deviceName: String = "",
    val clusterFingerprint: String? = null,
    val sourceFormat: String = "URI",
    val pairingMode: PairingProtocolMode = PairingProtocolMode.CLUSTER_ENROLL
)

sealed class QrParseResult {
    data class Success(val payload: ClusterProvisioningPayload) : QrParseResult()
    data class Error(val reason: String) : QrParseResult()
}

data class QrMatrix(
    val version: Int,
    val size: Int,
    val modules: BooleanArray
) {
    fun get(x: Int, y: Int): Boolean {
        if (x !in 0 until size || y !in 0 until size) return false
        return modules[y * size + x]
    }
}

/**
 * Parses ALO Labs cluster provisioning QR codes / deep links (`alo://enroll?...`, JSON, or Base64 JSON)
 * and builds node pairing QR URIs (`alo://node?...`).
 * Supports independent platform QR URIs (`alo://enroll?token=alo_pair_...`) by falling back to the active backend URL.
 */
object QrProvisioningManager {

    private val jsonMapAdapter = Moshi.Builder().build().adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )

    fun parseClusterProvisioningPayload(
        rawInput: String,
        defaultClusterUrl: String? = null
    ): QrParseResult {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) {
            return QrParseResult.Error("Provisioning payload is empty.")
        }

        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            return parseJsonPayload(trimmed, sourceFormat = "JSON", defaultClusterUrl = defaultClusterUrl)
        }

        if (trimmed.startsWith("alo://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return parseUriPayload(trimmed, defaultClusterUrl = defaultClusterUrl)
        }

        // Try URL-safe or standard Base64-encoded JSON / URI
        val decoded = decodeBase64Utf8(trimmed)

        if (!decoded.isNullOrBlank()) {
            if (decoded.startsWith("{")) {
                return parseJsonPayload(decoded, sourceFormat = "BASE64_JSON", defaultClusterUrl = defaultClusterUrl)
            }
            if (decoded.startsWith("alo://", ignoreCase = true) || decoded.startsWith("https://", ignoreCase = true)) {
                return parseUriPayload(decoded, defaultClusterUrl = defaultClusterUrl)
            }
        }

        return QrParseResult.Error(
            "Unsupported provisioning QR format. Expected alo://enroll?... URI, HTTPS URL, or JSON payload."
        )
    }

    private fun parseJsonPayload(
        jsonText: String,
        sourceFormat: String,
        defaultClusterUrl: String?
    ): QrParseResult {
        return runCatching {
            val map = jsonMapAdapter.fromJson(jsonText)
                ?: return QrParseResult.Error("Invalid JSON provisioning payload: empty object")
            fun str(vararg keys: String): String {
                for (key in keys) {
                    val value = (map[key] as? String)?.trim()
                    if (!value.isNullOrBlank()) return value
                }
                return ""
            }

            val cluster = str("clusterUrl", "serverUrl", "cluster", "apiBaseUrl")
                .ifBlank { defaultClusterUrl.orEmpty() }
                .trimEnd('/')
            val token = str("enrollmentToken", "pairingToken", "token")
            val org = str("organizationId", "org").ifBlank { "ALO_CRM" }
            val name = str("deviceName", "name")
            val fp = str("clusterFingerprint", "fp").ifBlank { null }
            val explicitMode = str("mode", "protocol").lowercase()

            validateExtractedPayload(cluster, token, org, name, fp, sourceFormat, explicitMode)
        }.getOrElse { ex ->
            QrParseResult.Error("Invalid JSON provisioning payload: ${ex.message ?: "malformed JSON"}")
        }
    }

    private fun decodeBase64Utf8(input: String): String? = runCatching {
        val cleaned = input.filterNot { it.isWhitespace() }
            .replace('-', '+')
            .replace('_', '/')
        if (cleaned.isEmpty()) return@runCatching null
        val out = ByteArrayOutputStream()
        var buffer = 0
        var bitsLeft = 0
        for (ch in cleaned) {
            if (ch == '=') break
            val v = when (ch) {
                in 'A'..'Z' -> ch - 'A'
                in 'a'..'z' -> ch - 'a' + 26
                in '0'..'9' -> ch - '0' + 52
                '+' -> 62
                '/' -> 63
                else -> return@runCatching null
            }
            buffer = (buffer shl 6) or v
            bitsLeft += 6
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                out.write((buffer ushr bitsLeft) and 0xFF)
            }
        }
        String(out.toByteArray(), Charsets.UTF_8).trim()
    }.getOrNull()

    private fun parseUriPayload(rawUri: String, defaultClusterUrl: String?): QrParseResult {
        return runCatching {
            val uri = URI(rawUri)
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host?.lowercase().orEmpty()
            val params = parseQueryParams(uri.rawQuery.orEmpty())

            val cluster = when {
                scheme == "alo" && host == "enroll" -> {
                    params["cluster"].orEmpty()
                        .ifBlank { params["server"].orEmpty() }
                        .ifBlank { params["api"].orEmpty() }
                        .ifBlank { defaultClusterUrl.orEmpty() }
                }
                scheme == "https" -> {
                    val explicit = params["cluster"].orEmpty().ifBlank { params["server"].orEmpty() }
                    explicit.ifBlank { "https://${uri.authority}" }
                }
                else -> return QrParseResult.Error("Unrecognized URI host '$host'. Expected alo://enroll?...")
            }.trim().trimEnd('/')

            val token = params["token"].orEmpty()
                .ifBlank { params["pairingToken"].orEmpty() }
                .ifBlank { params["code"].orEmpty() }
                .trim()
            val org = params["org"].orEmpty().ifBlank { params["organizationId"].orEmpty() }.trim().ifBlank { "ALO_CRM" }
            val name = params["name"].orEmpty().ifBlank { params["deviceName"].orEmpty() }.trim()
            val fp = params["fp"].orEmpty().ifBlank { params["fingerprint"].orEmpty() }.trim().ifBlank { null }
            val explicitMode = params["mode"].orEmpty().lowercase()

            validateExtractedPayload(cluster, token, org, name, fp, sourceFormat = "QR_URI", explicitMode = explicitMode)
        }.getOrElse { ex ->
            QrParseResult.Error("Malformed provisioning URI: ${ex.message ?: "parse error"}")
        }
    }

    private fun validateExtractedPayload(
        clusterUrl: String,
        enrollmentToken: String,
        organizationId: String,
        deviceName: String,
        clusterFingerprint: String?,
        sourceFormat: String,
        explicitMode: String = ""
    ): QrParseResult {
        if (!clusterUrl.startsWith("https://")) {
            return QrParseResult.Error("Security check failed: Backend URL must use HTTPS.")
        }
        val uri = runCatching { URI(clusterUrl) }.getOrNull()
        if (uri == null || uri.host.isNullOrBlank()) {
            return QrParseResult.Error("Backend URL does not contain a valid hostname.")
        }
        if (!uri.userInfo.isNullOrBlank() || !uri.rawQuery.isNullOrBlank() || !uri.rawFragment.isNullOrBlank()) {
            return QrParseResult.Error("Security check failed: Backend URL must not include embedded credentials, query parameters, or fragments.")
        }
        if (enrollmentToken.length < 8) {
            return QrParseResult.Error("Enrollment/pairing token is missing or too short (minimum 8 characters).")
        }
        val pairingMode = when {
            explicitMode == "platform" || explicitMode == "pairing" -> PairingProtocolMode.PLATFORM_PAIRING
            explicitMode == "cluster" || explicitMode == "enroll" -> PairingProtocolMode.CLUSTER_ENROLL
            enrollmentToken.startsWith("alo_pair_", ignoreCase = true) -> PairingProtocolMode.PLATFORM_PAIRING
            else -> PairingProtocolMode.CLUSTER_ENROLL
        }
        return QrParseResult.Success(
            ClusterProvisioningPayload(
                clusterUrl = clusterUrl,
                enrollmentToken = enrollmentToken,
                organizationId = organizationId,
                deviceName = deviceName,
                clusterFingerprint = clusterFingerprint,
                sourceFormat = sourceFormat,
                pairingMode = pairingMode
            )
        )
    }

    fun buildNodePairingUri(
        deviceId: String,
        clusterUrl: String,
        organizationId: String,
        deviceName: String,
        secretFingerprint: String,
        apiSecret: String? = null
    ): String {
        val parts = mutableListOf(
            "id=${urlEncode(deviceId)}",
            "cluster=${urlEncode(clusterUrl.trimEnd('/'))}",
            "org=${urlEncode(organizationId.ifBlank { "ALO_CRM" })}",
            "name=${urlEncode(deviceName)}",
            "fp=${urlEncode(secretFingerprint)}"
        )
        if (!apiSecret.isNullOrBlank()) {
            parts.add("secret=${urlEncode(apiSecret)}")
        }
        return "alo://node?${parts.joinToString("&")}"
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        for (pair in rawQuery.split("&")) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val key = if (idx >= 0) urlDecode(pair.substring(0, idx)) else urlDecode(pair)
            val value = if (idx >= 0) urlDecode(pair.substring(idx + 1)) else ""
            if (key.isNotBlank()) {
                result[key] = value
            }
        }
        return result
    }

    private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")
    private fun urlDecode(value: String): String = URLDecoder.decode(value, "UTF-8")
}

/**
 * Pure Kotlin ISO/IEC 18004 QR Code Matrix Encoder (Byte Mode, Error Correction Level M, Versions 1..14).
 * Produces standard scannable QR matrices with zero external binary dependencies.
 */
object QrCodeEncoder {

    private data class VersionSpec(
        val version: Int,
        val totalCodewords: Int,
        val ecPerBlock: Int,
        val group1Blocks: Int,
        val group1DataPerBlock: Int,
        val group2Blocks: Int,
        val group2DataPerBlock: Int,
        val alignmentCoords: IntArray
    ) {
        val totalDataCodewords: Int
            get() = group1Blocks * group1DataPerBlock + group2Blocks * group2DataPerBlock
    }

    // EC Level M specifications for QR versions 1..14
    private val VERSION_SPECS = listOf(
        VersionSpec(1, 26, 10, 1, 16, 0, 0, intArrayOf()),
        VersionSpec(2, 44, 16, 1, 28, 0, 0, intArrayOf(6, 18)),
        VersionSpec(3, 70, 26, 1, 44, 0, 0, intArrayOf(6, 22)),
        VersionSpec(4, 100, 18, 2, 32, 0, 0, intArrayOf(6, 26)),
        VersionSpec(5, 134, 24, 2, 43, 0, 0, intArrayOf(6, 30)),
        VersionSpec(6, 172, 16, 4, 27, 0, 0, intArrayOf(6, 34)),
        VersionSpec(7, 196, 18, 4, 31, 0, 0, intArrayOf(6, 22, 38)),
        VersionSpec(8, 242, 22, 2, 38, 2, 39, intArrayOf(6, 24, 42)),
        VersionSpec(9, 292, 22, 3, 36, 2, 37, intArrayOf(6, 26, 46)),
        VersionSpec(10, 346, 26, 4, 43, 1, 44, intArrayOf(6, 28, 50)),
        VersionSpec(11, 404, 30, 1, 50, 4, 51, intArrayOf(6, 30, 54)),
        VersionSpec(12, 466, 22, 6, 36, 2, 37, intArrayOf(6, 32, 58)),
        VersionSpec(13, 532, 22, 8, 37, 1, 38, intArrayOf(6, 34, 62)),
        VersionSpec(14, 581, 24, 4, 40, 5, 41, intArrayOf(6, 26, 46, 66))
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var value = 1
        for (i in 0 until 255) {
            GF_EXP[i] = value
            GF_LOG[value] = i
            value = value shl 1
            if ((value and 0x100) != 0) {
                value = value xor 0x11D
            }
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    fun encode(text: String): QrMatrix {
        val rawBytes = text.toByteArray(Charsets.UTF_8)
        val spec = VERSION_SPECS.firstOrNull { candidate ->
            val ccBits = if (candidate.version <= 9) 8 else 16
            val neededBits = 4 + ccBits + rawBytes.size * 8
            neededBits <= candidate.totalDataCodewords * 8
        } ?: throw IllegalArgumentException(
            "QR payload (${rawBytes.size} bytes) exceeds Version 14 Level M capacity."
        )

        val size = 17 + spec.version * 4
        val dataCodewords = encodeByteDataCodewords(rawBytes, spec)
        val interleavedBits = interleaveWithReedSolomon(dataCodewords, spec)

        val functionMask = BooleanArray(size * size)
        val baseModules = BooleanArray(size * size)

        drawFinderPattern(baseModules, functionMask, size, 0, 0)
        drawFinderPattern(baseModules, functionMask, size, size - 7, 0)
        drawFinderPattern(baseModules, functionMask, size, 0, size - 7)
        drawTimingPatterns(baseModules, functionMask, size)
        drawAlignmentPatterns(baseModules, functionMask, size, spec.alignmentCoords)
        // Dark module always at (8, 4*version + 9)
        setFunctionModule(baseModules, functionMask, size, 8, size - 8, true)

        reserveFormatAndVersionAreas(functionMask, size, spec.version)
        placeDataBits(baseModules, functionMask, size, interleavedBits)

        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestModules = baseModules

        for (mask in 0 until 8) {
            val candidate = applyDataMask(baseModules, functionMask, size, mask)
            drawFormatBits(candidate, size, mask)
            if (spec.version >= 7) {
                drawVersionBits(candidate, size, spec.version)
            }
            val penalty = computePenaltyScore(candidate, size)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                bestModules = candidate
            }
        }

        // Ensure bestMask format bits are active
        if (bestMask < 0) bestMask = 0
        return QrMatrix(version = spec.version, size = size, modules = bestModules)
    }

    private fun encodeByteDataCodewords(bytes: ByteArray, spec: VersionSpec): IntArray {
        val bits = ArrayList<Int>(spec.totalDataCodewords * 8)
        fun appendBits(value: Int, bitCount: Int) {
            for (i in bitCount - 1 downTo 0) {
                bits.add((value ushr i) and 1)
            }
        }

        // Mode indicator: Byte = 0100
        appendBits(0b0100, 4)
        val ccBits = if (spec.version <= 9) 8 else 16
        appendBits(bytes.size, ccBits)
        for (b in bytes) {
            appendBits(b.toInt() and 0xFF, 8)
        }

        val maxBits = spec.totalDataCodewords * 8
        val terminator = minOf(4, maxBits - bits.size)
        repeat(terminator) { bits.add(0) }
        while (bits.size % 8 != 0) bits.add(0)

        var padToggle = true
        while (bits.size < maxBits) {
            appendBits(if (padToggle) 0xEC else 0x11, 8)
            padToggle = !padToggle
        }

        return IntArray(spec.totalDataCodewords) { byteIdx ->
            var v = 0
            for (bit in 0 until 8) {
                v = (v shl 1) or bits[byteIdx * 8 + bit]
            }
            v
        }
    }

    private fun interleaveWithReedSolomon(data: IntArray, spec: VersionSpec): BooleanArray {
        val totalBlocks = spec.group1Blocks + spec.group2Blocks
        val dataBlocks = ArrayList<IntArray>(totalBlocks)
        val ecBlocks = ArrayList<IntArray>(totalBlocks)
        val generator = reedSolomonGenerator(spec.ecPerBlock)

        var offset = 0
        repeat(spec.group1Blocks) {
            val block = data.copyOfRange(offset, offset + spec.group1DataPerBlock)
            offset += spec.group1DataPerBlock
            dataBlocks.add(block)
            ecBlocks.add(reedSolomonRemainder(block, generator))
        }
        repeat(spec.group2Blocks) {
            val block = data.copyOfRange(offset, offset + spec.group2DataPerBlock)
            offset += spec.group2DataPerBlock
            dataBlocks.add(block)
            ecBlocks.add(reedSolomonRemainder(block, generator))
        }

        val maxDataLen = maxOf(spec.group1DataPerBlock, spec.group2DataPerBlock)
        val allCodewords = ArrayList<Int>(spec.totalCodewords)
        for (i in 0 until maxDataLen) {
            for (block in dataBlocks) {
                if (i < block.size) allCodewords.add(block[i])
            }
        }
        for (i in 0 until spec.ecPerBlock) {
            for (ec in ecBlocks) {
                allCodewords.add(ec[i])
            }
        }

        val outBits = BooleanArray(allCodewords.size * 8 + remainderBitCount(spec.version))
        var bitCursor = 0
        for (cw in allCodewords) {
            for (b in 7 downTo 0) {
                outBits[bitCursor++] = ((cw ushr b) and 1) != 0
            }
        }
        return outBits
    }

    private fun remainderBitCount(version: Int): Int = when (version) {
        in 2..6 -> 7
        in 7..13 -> 0
        in 14..20 -> 3
        else -> 0
    }

    private fun gfMultiply(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return GF_EXP[GF_LOG[a] + GF_LOG[b]]
    }

    private fun reedSolomonGenerator(degree: Int): IntArray {
        var poly = IntArray(degree)
        poly[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            val next = IntArray(degree)
            for (j in 0 until degree) {
                next[j] = gfMultiply(poly[j], root)
                if (j + 1 < degree) {
                    next[j] = next[j] xor poly[j + 1]
                }
            }
            poly = next
            root = gfMultiply(root, 2)
        }
        return poly
    }

    private fun reedSolomonRemainder(data: IntArray, generator: IntArray): IntArray {
        val result = IntArray(generator.size)
        for (b in data) {
            val factor = b xor result[0]
            System.arraycopy(result, 1, result, 0, result.size - 1)
            result[result.size - 1] = 0
            for (i in generator.indices) {
                result[i] = result[i] xor gfMultiply(generator[i], factor)
            }
        }
        return result
    }

    private fun setFunctionModule(
        modules: BooleanArray,
        mask: BooleanArray,
        size: Int,
        x: Int,
        y: Int,
        dark: Boolean
    ) {
        if (x !in 0 until size || y !in 0 until size) return
        val idx = y * size + x
        modules[idx] = dark
        mask[idx] = true
    }

    private fun drawFinderPattern(
        modules: BooleanArray,
        mask: BooleanArray,
        size: Int,
        originX: Int,
        originY: Int
    ) {
        for (dy in -1..7) {
            for (dx in -1..7) {
                val x = originX + dx
                val y = originY + dy
                if (x !in 0 until size || y !in 0 until size) continue
                val inBox = dx in 0..6 && dy in 0..6
                val dist = maxOf(kotlin.math.abs(dx - 3), kotlin.math.abs(dy - 3))
                val isDark = inBox && (dist == 0 || dist == 1 || dist == 3)
                setFunctionModule(modules, mask, size, x, y, isDark)
            }
        }
    }

    private fun drawTimingPatterns(modules: BooleanArray, mask: BooleanArray, size: Int) {
        for (i in 8 until size - 8) {
            val dark = (i % 2) == 0
            if (!mask[6 * size + i]) setFunctionModule(modules, mask, size, i, 6, dark)
            if (!mask[i * size + 6]) setFunctionModule(modules, mask, size, 6, i, dark)
        }
    }

    private fun drawAlignmentPatterns(
        modules: BooleanArray,
        mask: BooleanArray,
        size: Int,
        coords: IntArray
    ) {
        if (coords.isEmpty()) return
        val min = coords.first()
        val max = coords.last()
        for (cy in coords) {
            for (cx in coords) {
                if ((cx == min && cy == min) || (cx == max && cy == min) || (cx == min && cy == max)) {
                    continue
                }
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFunctionModule(modules, mask, size, cx + dx, cy + dy, dist != 1)
                    }
                }
            }
        }
    }

    private fun reserveFormatAndVersionAreas(mask: BooleanArray, size: Int, version: Int) {
        for (i in 0..8) {
            if (i != 6) {
                mask[8 * size + i] = true
                mask[i * size + 8] = true
            }
        }
        for (i in 0 until 8) {
            mask[8 * size + (size - 1 - i)] = true
            if (i < 7) mask[(size - 1 - i) * size + 8] = true
        }
        mask[(size - 8) * size + 8] = true

        if (version >= 7) {
            for (i in 0 until 6) {
                for (j in 0 until 3) {
                    mask[i * size + (size - 11 + j)] = true
                    mask[(size - 11 + j) * size + i] = true
                }
            }
        }
    }

    private fun placeDataBits(
        modules: BooleanArray,
        mask: BooleanArray,
        size: Int,
        bits: BooleanArray
    ) {
        var bitIdx = 0
        var upward = true
        var rightCol = size - 1
        while (rightCol >= 1) {
            if (rightCol == 6) rightCol--
            for (step in 0 until size) {
                val y = if (upward) size - 1 - step else step
                for (dx in 0..1) {
                    val x = rightCol - dx
                    val idx = y * size + x
                    if (!mask[idx]) {
                        modules[idx] = if (bitIdx < bits.size) bits[bitIdx++] else false
                    }
                }
            }
            upward = !upward
            rightCol -= 2
        }
    }

    private fun applyDataMask(
        base: BooleanArray,
        functionMask: BooleanArray,
        size: Int,
        maskIndex: Int
    ): BooleanArray {
        val out = base.copyOf()
        for (y in 0 until size) {
            for (x in 0 until size) {
                val idx = y * size + x
                if (functionMask[idx]) continue
                val invert = when (maskIndex) {
                    0 -> ((x + y) % 2) == 0
                    1 -> (y % 2) == 0
                    2 -> (x % 3) == 0
                    3 -> ((x + y) % 3) == 0
                    4 -> (((y / 2) + (x / 3)) % 2) == 0
                    5 -> (((x * y) % 2) + ((x * y) % 3)) == 0
                    6 -> ((((x * y) % 2) + ((x * y) % 3)) % 2) == 0
                    7 -> ((((x + y) % 2) + ((x * y) % 3)) % 2) == 0
                    else -> false
                }
                if (invert) out[idx] = !out[idx]
            }
        }
        return out
    }

    private fun drawFormatBits(modules: BooleanArray, size: Int, maskIndex: Int) {
        // EC Level M indicator is 00 (2 bits) followed by 3-bit mask index
        val data = (0b00 shl 3) or maskIndex
        var rem = data
        repeat(10) {
            rem = (rem shl 1) xor (((rem ushr 9) and 1) * 0x537)
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        for (i in 0..5) modules[8 * size + i] = ((bits ushr i) and 1) != 0
        modules[8 * size + 7] = ((bits ushr 6) and 1) != 0
        modules[8 * size + 8] = ((bits ushr 7) and 1) != 0
        modules[7 * size + 8] = ((bits ushr 8) and 1) != 0
        for (i in 9..14) modules[(14 - i) * size + 8] = ((bits ushr i) and 1) != 0

        for (i in 0..7) modules[(size - 1 - i) * size + 8] = ((bits ushr i) and 1) != 0
        for (i in 8..14) modules[8 * size + (size - 15 + i)] = ((bits ushr i) and 1) != 0
        modules[(size - 8) * size + 8] = true
    }

    private fun drawVersionBits(modules: BooleanArray, size: Int, version: Int) {
        var rem = version
        repeat(12) {
            rem = (rem shl 1) xor (((rem ushr 11) and 1) * 0x1F25)
        }
        val bits = (version shl 12) or rem
        for (i in 0 until 18) {
            val bit = ((bits ushr i) and 1) != 0
            val a = size - 11 + (i % 3)
            val b = i / 3
            modules[b * size + a] = bit
            modules[a * size + b] = bit
        }
    }

    private fun computePenaltyScore(modules: BooleanArray, size: Int): Int {
        var score = 0
        // Rule 1: 5+ consecutive same-color modules in rows/columns
        for (y in 0 until size) {
            var runLen = 1
            for (x in 1 until size) {
                if (modules[y * size + x] == modules[y * size + x - 1]) {
                    runLen++
                    if (runLen == 5) score += 3 else if (runLen > 5) score += 1
                } else {
                    runLen = 1
                }
            }
        }
        for (x in 0 until size) {
            var runLen = 1
            for (y in 1 until size) {
                if (modules[y * size + x] == modules[(y - 1) * size + x]) {
                    runLen++
                    if (runLen == 5) score += 3 else if (runLen > 5) score += 1
                } else {
                    runLen = 1
                }
            }
        }
        // Rule 2: 2x2 blocks of same color
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = modules[y * size + x]
                if (c == modules[y * size + x + 1] &&
                    c == modules[(y + 1) * size + x] &&
                    c == modules[(y + 1) * size + x + 1]
                ) {
                    score += 3
                }
            }
        }
        // Rule 4: dark/light proportion
        var darkCount = 0
        for (m in modules) if (m) darkCount++
        val total = size * size
        val k = kotlin.math.abs((darkCount * 20 - total * 10) / total)
        score += k * 10
        return score
    }
}
