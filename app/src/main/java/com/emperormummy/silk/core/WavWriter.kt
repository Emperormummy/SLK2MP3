package com.emperormummy.silk.core

import java.io.File
import java.io.FileOutputStream

/**
 * 把裸 PCM（16-bit 小端、无头）封成标准 44 字节头的 WAV。
 *
 * 旧的 PCM 转 WAV 实现把采样率硬编码成 25000，
 * 而 native 解码实际输出 24000Hz，导致播放速度整体偏快约 4%。
 * 这里改成按真实参数写头，文件内容与解码结果逐字节一致。
 */
internal object WavWriter {

    private const val HEADER_SIZE = 44

    fun write(
        pcmFile: File,
        target: File,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int = 16,
        onProgress: (Float) -> Unit = {},
    ) {
        val dataSize = pcmFile.length()
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8

        FileOutputStream(target).buffered(64 * 1024).use { out ->
            val header = ByteArray(HEADER_SIZE)
            writeAscii(header, 0, "RIFF")
            writeIntLE(header, 4, (dataSize + HEADER_SIZE - 8).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            writeAscii(header, 8, "WAVE")
            writeAscii(header, 12, "fmt ")
            writeIntLE(header, 16, 16)                 // fmt 块长度
            writeShortLE(header, 20, 1)                // 1 = PCM
            writeShortLE(header, 22, channels)
            writeIntLE(header, 24, sampleRate)
            writeIntLE(header, 28, byteRate)
            writeShortLE(header, 32, blockAlign)
            writeShortLE(header, 34, bitsPerSample)
            writeAscii(header, 36, "data")
            writeIntLE(header, 40, dataSize.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            out.write(header)

            val total = dataSize.coerceAtLeast(1L)
            var copied = 0L
            val buffer = ByteArray(64 * 1024)
            pcmFile.inputStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    copied += read
                    onProgress((copied.toFloat() / total).coerceIn(0f, 1f))
                }
            }
        }
    }

    private fun writeAscii(target: ByteArray, offset: Int, value: String) {
        value.forEachIndexed { index, c -> target[offset + index] = c.code.toByte() }
    }

    private fun writeIntLE(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        target[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        target[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun writeShortLE(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }
}
