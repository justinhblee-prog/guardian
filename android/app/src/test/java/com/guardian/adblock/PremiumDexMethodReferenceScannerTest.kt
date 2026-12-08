package com.guardian.adblock

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumDexMethodReferenceScannerTest {
    @Test fun detectsSensitiveMethodReferencesFromDexTables() {
        val result = PremiumDexMethodReferenceScanner.scanBytesForTest(
            buildDex(
                listOf("Lcom/example/App;", "Ljava/lang/Runtime;", "run", "exec"),
                listOf(0, 1),
                listOf(MethodId(0, 2), MethodId(1, 3))
            )
        )
        assertEquals(2, result.methodReferenceCount)
        assertTrue(result.indicators.any { it.contains("외부 명령 실행 API 메서드 참조") })
        assertTrue(result.indicators.any { it.contains("java.lang.Runtime#exec") })
        assertFalse(result.truncated)
    }

    @Test fun ignoresOrdinaryMethodReferences() {
        val result = PremiumDexMethodReferenceScanner.scanBytesForTest(
            buildDex(
                listOf("Lcom/example/App;", "Ljava/lang/String;", "run", "valueOf"),
                listOf(0, 1),
                listOf(MethodId(0, 2), MethodId(1, 3))
            )
        )
        assertEquals(2, result.methodReferenceCount)
        assertTrue(result.indicators.isEmpty())
        assertFalse(result.truncated)
    }

    @Test fun malformedDexHeaderIsReportedAsTruncatedWithoutThrowing() {
        val result = PremiumDexMethodReferenceScanner.scanBytesForTest(
            byteArrayOf('d'.code.toByte(), 'e'.code.toByte(), 'x'.code.toByte(), '\n'.code.toByte(), '0'.code.toByte(), '3'.code.toByte(), '5'.code.toByte(), 0)
        )
        assertTrue(result.truncated)
        assertTrue(result.indicators.isEmpty())
    }

    @Test fun methodReferencesAreIncludedWhenScanningApkArchive() {
        val apk = File.createTempFile("guardian-method-ref-", ".apk")
        try {
            ZipOutputStream(FileOutputStream(apk)).use { zip ->
                zip.putNextEntry(ZipEntry("classes.dex"))
                zip.write(
                    buildDex(
                        listOf("Lcom/example/App;", "Landroid/telephony/SmsManager;", "run", "sendTextMessage"),
                        listOf(0, 1),
                        listOf(MethodId(0, 2), MethodId(1, 3))
                    )
                )
                zip.closeEntry()
            }
            val result = PremiumDexStringScanner.scan(apk)
            assertEquals(2, result.methodReferenceCount)
            assertTrue(result.indicators.any { it.contains("SMS 전송 API 메서드 참조") })
        } finally {
            apk.delete()
        }
    }

    private data class MethodId(val ownerTypeIndex: Int, val nameStringIndex: Int)

    private fun buildDex(
        strings: List<String>,
        typeDescriptorIndices: List<Int>,
        methods: List<MethodId>
    ): ByteArray {
        val headerSize = 0x70
        val stringIdsOffset = headerSize
        val typeIdsOffset = stringIdsOffset + strings.size * 4
        val methodIdsOffset = typeIdsOffset + typeDescriptorIndices.size * 4
        val dataOffset = methodIdsOffset + methods.size * 8
        val stringData = ByteArrayOutputStream()
        val stringOffsets = mutableListOf<Int>()
        strings.forEach { value ->
            stringOffsets += dataOffset + stringData.size()
            val bytes = value.toByteArray(Charsets.UTF_8)
            writeUleb128(stringData, value.length)
            stringData.write(bytes)
            stringData.write(0)
        }
        val fileSize = dataOffset + stringData.size()
        val buffer = ByteBuffer.allocate(fileSize).order(ByteOrder.LITTLE_ENDIAN)
        buffer.position(0)
        buffer.put(byteArrayOf('d'.code.toByte(), 'e'.code.toByte(), 'x'.code.toByte(), '\n'.code.toByte(), '0'.code.toByte(), '3'.code.toByte(), '5'.code.toByte(), 0))
        buffer.putInt(0x20, fileSize)
        buffer.putInt(0x24, headerSize)
        buffer.putInt(0x28, 0x12345678)
        buffer.putInt(0x38, strings.size)
        buffer.putInt(0x3c, stringIdsOffset)
        buffer.putInt(0x40, typeDescriptorIndices.size)
        buffer.putInt(0x44, typeIdsOffset)
        buffer.putInt(0x58, methods.size)
        buffer.putInt(0x5c, methodIdsOffset)
        buffer.putInt(0x60, 0)
        buffer.putInt(0x64, 0)
        stringOffsets.forEachIndexed { index, offset ->
            buffer.putInt(stringIdsOffset + index * 4, offset)
        }
        typeDescriptorIndices.forEachIndexed { index, descriptorIndex ->
            buffer.putInt(typeIdsOffset + index * 4, descriptorIndex)
        }
        methods.forEachIndexed { index, method ->
            val offset = methodIdsOffset + index * 8
            buffer.putShort(offset, method.ownerTypeIndex.toShort())
            buffer.putShort(offset + 2, 0)
            buffer.putInt(offset + 4, method.nameStringIndex)
        }
        buffer.position(dataOffset)
        buffer.put(stringData.toByteArray())
        return buffer.array()
    }

    private fun writeUleb128(output: ByteArrayOutputStream, input: Int) {
        var value = input
        do {
            var byte = value and 0x7f
            value = value ushr 7
            if (value != 0) byte = byte or 0x80
            output.write(byte)
        } while (value != 0)
    }
}
