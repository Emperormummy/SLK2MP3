package com.emperormummy.silk.core

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import androidx.core.content.edit
import java.io.File
import java.util.Locale

/**
 * 输出目录与输出文件的描述。
 *
 * 这里只依赖 `java.io.File` 与系统外部存储根目录，**不涉及任何解码实现**，
 * 方便被 ViewModel / Compose 页面复用。
 *
 * 输出根目录可以被用户改成任意本机文件夹（通过 SAF 选择后解析成真实路径），
 * 配置存在 SharedPreferences 里，重启后仍然生效。无论根目录在哪，
 * 解码产物进 `根目录/解码`，编码产物进 `根目录/编码`。
 */
object SilkStorage {

    private const val PREFS = "silk_settings"
    private const val KEY_OUTPUT_ROOT = "output_root_path"

    @Volatile
    private var customRoot: File? = null

    @Volatile
    private var prefs: android.content.SharedPreferences? = null

    /** 在 Application / Activity 启动时调用一次，读回上次选择的输出目录。 */
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        val saved = p.getString(KEY_OUTPUT_ROOT, null)
        if (!saved.isNullOrBlank()) {
            val dir = File(saved)
            if (dir.isDirectory) customRoot = dir
        }
    }

    /** 默认根目录：/storage/emulated/0/Silk解码器 */
    @Suppress("DEPRECATION")
    val defaultRootDir: File
        get() = File(Environment.getExternalStorageDirectory(), "Silk解码器")

    /** 当前生效的输出根目录（用户自定义优先）。 */
    val rootDir: File
        get() = customRoot ?: defaultRootDir

    val isCustomRoot: Boolean get() = customRoot != null

    /** 解码输出目录：`根目录/解码` */
    val decodeDir: File
        get() = File(rootDir, "解码")

    /** 编码输出目录：`根目录/编码` */
    val encodeDir: File
        get() = File(rootDir, "编码")

    fun ensureDirs() {
        listOf(rootDir, decodeDir, encodeDir).forEach { dir ->
            if (!dir.exists()) dir.mkdirs()
        }
    }

    /**
     * 设置输出根目录。[dir] 传 null 表示恢复默认。
     * @return 目录可用（已存在或创建成功）时返回 true
     */
    fun setOutputRoot(context: Context, dir: File?): Boolean {
        init(context)
        if (dir == null) {
            customRoot = null
            prefs?.edit { remove(KEY_OUTPUT_ROOT) }
            ensureDirs()
            return true
        }
        if (!dir.exists() && !dir.mkdirs()) return false
        if (!dir.isDirectory || !dir.canWrite()) return false
        customRoot = dir
        prefs?.edit { putString(KEY_OUTPUT_ROOT, dir.absolutePath) }
        ensureDirs()
        return true
    }

    /**
     * 把 SAF 选中的文件夹（`content://.../tree/...`）解析成本机真实路径。
     *
     * 只支持本机 / SD 卡这类 external storage 文档提供方；网盘、云盘会因为
     * 没有真实路径而返回 null，此时 UI 会提示换一个本机文件夹。
     */
    @Suppress("DEPRECATION")
    fun resolveTreePath(treeUri: Uri): File? = runCatching {
        if (treeUri.authority != "com.android.externalstorage.documents") return null
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val parts = docId.split(":", limit = 2)
        if (parts.isEmpty()) return null
        val volume = parts[0]
        val relative = if (parts.size > 1) parts[1] else ""
        val base = when (volume.lowercase()) {
            "primary" -> Environment.getExternalStorageDirectory()
            "home" -> Environment.getExternalStorageDirectory()
            else -> File("/storage/$volume")
        }
        val target = if (relative.isBlank()) base else File(base, relative)
        if (target.isDirectory) target else null
    }.getOrNull()

    /** 列出解码目录里的产物，按修改时间倒序 */
    fun listDecoded(): List<OutputItem> =
        listOutputs(decodeDir, setOf("mp3", "wav"))

    /** 列出编码目录里的产物，按修改时间倒序（.slk / .silk / .amr 一视同仁） */
    fun listEncoded(): List<OutputItem> =
        listOutputs(encodeDir, setOf("slk", "silk", "amr"))

    /**
     * 为一次转换挑选输出文件。
     *
     * [reserved] 是**本次批量任务已经用过**的文件名，用来避免同一批里
     * `a.slk`、`a.wav` 两个不同输入撞出同一个产物而互相覆盖；
     * 已在磁盘上的同名文件仍然按旧行为直接覆盖（重新转换同一首歌是合理操作）。
     */
    fun pickOutputFile(
        dir: File,
        baseName: String,
        extension: String,
        reserved: Set<String> = emptySet(),
    ): File {
        val safeBase = baseName.trim().ifBlank { "output" }
        var candidate = File(dir, "$safeBase.$extension")
        var index = 2
        while (candidate.name in reserved) {
            candidate = File(dir, "$safeBase ($index).$extension")
            index++
        }
        return candidate
    }

    private fun listOutputs(dir: File, extensions: Set<String>): List<OutputItem> {
        val files = dir.listFiles() ?: return emptyList()
        return files.asSequence()
            .filter { it.isFile && it.extension.lowercase() in extensions }
            .sortedByDescending { it.lastModified() }
            .mapNotNull { OutputItem.fromFile(it) }
            .toList()
    }
}

/** 一个已经落盘的产物文件（解码得到的音频 / 编码得到的 silk）。 */
data class OutputItem(
    val path: String,
    val name: String,
    val sizeBytes: Long,
    val lastModified: Long,
) {
    val sizeText: String get() = formatSize(sizeBytes)

    /** 按扩展名猜测的 MIME（真正打开前还会做一次文件头嗅探，见 openOutputWith）。 */
    val mimeType: String
        get() = when (name.substringAfterLast('.', "").lowercase()) {
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/x-wav"
            "m4a", "mp4" -> "audio/mp4"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "ogg", "opus" -> "audio/ogg"
            "amr" -> "audio/amr"
            // Silk 流没有注册 MIME，给通用二进制类型
            else -> "application/octet-stream"
        }

    companion object {
        fun fromFile(file: File): OutputItem? =
            if (file.exists()) {
                OutputItem(
                    path = file.absolutePath,
                    name = file.name,
                    sizeBytes = file.length(),
                    lastModified = file.lastModified(),
                )
            } else {
                null
            }

        fun formatSize(bytes: Long): String = when {
            bytes >= 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", bytes / 1024f / 1024f)
            bytes >= 1024L -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024f)
            else -> "$bytes B"
        }
    }
}
