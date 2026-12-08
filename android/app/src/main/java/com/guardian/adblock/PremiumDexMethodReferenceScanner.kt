package com.guardian.adblock

internal data class PremiumDexMethodReferenceScanResult(
    val methodReferenceCount: Int,
    val indicators: List<String>,
    val truncated: Boolean
)

/**
 * Bounded parser for the DEX method_ids table.
 *
 * It reports sensitive API method references present in the DEX pool. A reference is
 * not proof that a method is reachable or executed; this parser does not decompile code.
 */
internal object PremiumDexMethodReferenceScanner {
    private const val HEADER_SIZE = 0x70
    private const val MAX_TABLE_ITEMS = 200_000
    private const val MAX_STRING_UTF16_LENGTH = 4_096
    private const val MAX_STRING_BYTES = 16 * 1024

    private data class Marker(
        val owner: String,
        val methodNames: Set<String>,
        val label: String
    )

    private val markers = listOf(
        Marker("Ljava/lang/Runtime;", setOf("exec"), "외부 명령 실행 API 메서드 참조"),
        Marker("Ljava/lang/ProcessBuilder;", setOf("start"), "외부 프로세스 실행 API 메서드 참조"),
        Marker("Landroid/telephony/SmsManager;", setOf("sendTextMessage", "sendMultipartTextMessage"), "SMS 전송 API 메서드 참조"),
        Marker("Ldalvik/system/DexClassLoader;", setOf("<init>", "loadClass"), "동적 코드 로딩 API 메서드 참조"),
        Marker("Ldalvik/system/PathClassLoader;", setOf("<init>", "loadClass"), "동적 코드 로딩 API 메서드 참조"),
        Marker("Ldalvik/system/InMemoryDexClassLoader;", setOf("<init>"), "메모리 기반 동적 코드 로딩 API 메서드 참조"),
        Marker("Landroid/content/pm/PackageInstaller\$Session;", setOf("commit"), "앱 설치 세션 API 메서드 참조"),
        Marker("Landroid/app/admin/DevicePolicyManager;", setOf("setDeviceOwner", "setActiveAdmin", "lockNow"), "기기 관리자 API 메서드 참조"),
        Marker("Landroid/webkit/WebView;", setOf("addJavascriptInterface"), "WebView JavaScript 브리지 API 메서드 참조"),
        Marker("Landroid/media/MediaRecorder;", setOf("start"), "미디어 녹음 API 메서드 참조"),
        Marker("Landroid/net/VpnService;", setOf("prepare", "establish", "protect"), "VPN 서비스 API 메서드 참조"),
        Marker("Landroid/location/LocationManager;", setOf("requestLocationUpdates"), "위치 추적 API 메서드 참조"),
        Marker("Landroid/telephony/TelephonyManager;", setOf("getDeviceId", "getImei"), "단말 식별정보 API 메서드 참조"),
        Marker("Landroid/accounts/AccountManager;", setOf("getAuthToken"), "계정 인증 토큰 API 메서드 참조")
    )

    fun scan(bytes: ByteArray): PremiumDexMethodReferenceScanResult {
        if (!hasDexMagic(bytes)) return PremiumDexMethodReferenceScanResult(0, emptyList(), false)
        if (bytes.size < HEADER_SIZE) return PremiumDexMethodReferenceScanResult(0, emptyList(), true)

        val declaredFileSize = readU32(bytes, 0x20).toInt()
        val headerSize = readU32(bytes, 0x24).toInt()
        val endianTag = readU32(bytes, 0x28)
        if (declaredFileSize < HEADER_SIZE || declaredFileSize > bytes.size ||
            headerSize < HEADER_SIZE || endianTag != 0x12345678L
        ) {
            return PremiumDexMethodReferenceScanResult(0, emptyList(), true)
        }
        val fileSize = declaredFileSize
        val stringCount = readU32(bytes, 0x38).toInt()
        val stringOffset = readU32(bytes, 0x3c).toInt()
        val typeCount = readU32(bytes, 0x40).toInt()
        val typeOffset = readU32(bytes, 0x44).toInt()
        val methodCount = readU32(bytes, 0x58).toInt()
        val methodOffset = readU32(bytes, 0x5c).toInt()

        if (stringCount !in 0..MAX_TABLE_ITEMS || typeCount !in 0..MAX_TABLE_ITEMS ||
            methodCount !in 0..MAX_TABLE_ITEMS ||
            !tableFits(stringOffset, stringCount, 4, fileSize) ||
            !tableFits(typeOffset, typeCount, 4, fileSize) ||
            !tableFits(methodOffset, methodCount, 8, fileSize)
        ) {
            return PremiumDexMethodReferenceScanResult(0, emptyList(), true)
        }
        if (methodCount == 0) return PremiumDexMethodReferenceScanResult(0, emptyList(), false)

        var truncated = false
        val stringOffsets = IntArray(stringCount) { index ->
            readU32(bytes, stringOffset + index * 4).toInt()
        }
        val typeDescriptors = IntArray(typeCount) { index ->
            readU32(bytes, typeOffset + index * 4).toInt()
        }
        val stringCache = arrayOfNulls<String>(stringCount)

        fun resolveString(index: Int): String? {
            if (index !in stringOffsets.indices) {
                truncated = true
                return null
            }
            stringCache[index]?.let { return it }
            val dataOffset = stringOffsets[index]
            if (dataOffset !in HEADER_SIZE until fileSize) {
                truncated = true
                return null
            }
            val lengthAndStart = readUleb128(bytes, dataOffset, fileSize)
            if (lengthAndStart == null || lengthAndStart.first > MAX_STRING_UTF16_LENGTH) {
                truncated = true
                return null
            }
            val start = lengthAndStart.second
            var end = start
            while (end < fileSize && bytes[end].toInt() != 0 && end - start <= MAX_STRING_BYTES) {
                end++
            }
            if (end >= fileSize || end - start > MAX_STRING_BYTES) {
                truncated = true
                return null
            }
            return String(bytes, start, end - start, Charsets.UTF_8).also { stringCache[index] = it }
        }

        val findings = linkedSetOf<String>()
        var validMethodReferences = 0
        for (index in 0 until methodCount) {
            val entry = methodOffset + index * 8
            val classIndex = readU16(bytes, entry)
            val nameIndex = readU32(bytes, entry + 4).toInt()
            if (classIndex !in typeDescriptors.indices || nameIndex !in stringOffsets.indices) {
                truncated = true
                continue
            }
            val owner = resolveString(typeDescriptors[classIndex]) ?: continue
            val methodName = resolveString(nameIndex) ?: continue
            validMethodReferences++
            val marker = markers.firstOrNull { it.owner == owner && methodName in it.methodNames }
            if (marker != null) {
                val readableOwner = owner.removePrefix("L").removeSuffix(";").replace('/', '.')
                findings += "${marker.label}: $readableOwner#$methodName"
            }
        }
        return PremiumDexMethodReferenceScanResult(validMethodReferences, findings.toList(), truncated)
    }

    internal fun scanBytesForTest(bytes: ByteArray): PremiumDexMethodReferenceScanResult = scan(bytes)

    private fun hasDexMagic(bytes: ByteArray): Boolean =
        bytes.size >= 8 && bytes[0] == 'd'.code.toByte() && bytes[1] == 'e'.code.toByte() &&
            bytes[2] == 'x'.code.toByte() && bytes[3] == '\n'.code.toByte() && bytes[7] == 0.toByte()

    private fun tableFits(offset: Int, count: Int, itemSize: Int, fileSize: Int): Boolean {
        if (count == 0) return true
        if (offset < HEADER_SIZE || count < 0) return false
        return offset.toLong() + count.toLong() * itemSize <= fileSize.toLong()
    }

    private fun readU16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)

    private fun readU32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xffL) or
            ((bytes[offset + 1].toLong() and 0xffL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xffL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xffL) shl 24)

    private fun readUleb128(bytes: ByteArray, offset: Int, limit: Int): Pair<Int, Int>? {
        var value = 0L
        var shift = 0
        var cursor = offset
        repeat(5) {
            if (cursor >= limit) return null
            val byte = bytes[cursor++].toInt() and 0xff
            value = value or ((byte and 0x7f).toLong() shl shift)
            if ((byte and 0x80) == 0) {
                if (value > Int.MAX_VALUE) return null
                return value.toInt() to cursor
            }
            shift += 7
        }
        return null
    }
}
