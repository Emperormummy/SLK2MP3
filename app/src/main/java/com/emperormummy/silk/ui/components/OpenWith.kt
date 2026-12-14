package com.emperormummy.silk.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import com.emperormummy.silk.core.OutputItem
import java.io.File
import java.io.FileInputStream

/**
 * 用系统选择器打开一个产物文件（"用什么应用打开"）。
 *
 * 因为 targetSdk 早就不能直接暴露 `file://`，这里统一走 FileProvider：
 * 每次只对这一个文件授予临时读权限，不做任何全局暴露。
 */
fun openOutputWith(context: Context, item: OutputItem) {
    val file = File(item.path)
    if (!file.exists()) {
        Toast.makeText(context, "文件已不存在：${item.name}", Toast.LENGTH_SHORT).show()
        return
    }

    val uri = runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()

    if (uri == null) {
        Toast.makeText(context, "无法共享该文件：${item.name}", Toast.LENGTH_SHORT).show()
        return
    }

    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, detectMimeType(file, item))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(view, "选择打开方式")
    try {
        context.startActivity(chooser)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "没有找到可以打开 ${item.name} 的应用", Toast.LENGTH_SHORT).show()
    }
}

/**
 * 把产物分享给别的应用（系统分享面板），走同一套 FileProvider 临时授权。
 *
 * 与 [openOutputWith] 的区别只在 Intent action：分享面板列出的是"接收方"，
 * 打开方式列出的是"能播放/查看它的应用"。
 */
fun shareOutput(context: Context, item: OutputItem) {
    val file = File(item.path)
    if (!file.exists()) {
        Toast.makeText(context, "文件已不存在：${item.name}", Toast.LENGTH_SHORT).show()
        return
    }

    val uri = runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()

    if (uri == null) {
        Toast.makeText(context, "无法分享该文件：${item.name}", Toast.LENGTH_SHORT).show()
        return
    }

    val send = Intent(Intent.ACTION_SEND).apply {
        type = detectMimeType(file, item)
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TITLE, item.name)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(send, "分享 ${item.name}"))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "没有可以接收该文件的应用", Toast.LENGTH_SHORT).show()
    }
}

/**
 * 产物后缀不一定可靠（例如 .amr 里装的其实是 Silk 流，解码产物也可能是 WAV 或 MP3），
 * 所以先看文件头，实在认不出来再退回扩展名推断的 MIME。
 */
private fun detectMimeType(file: File, item: OutputItem): String {
    val head = ByteArray(12)
    val read = runCatching { FileInputStream(file).use { it.read(head) } }.getOrDefault(0)
    if (read >= 12) {
        val tag = String(head, 0, 4, Charsets.US_ASCII)
        val sub = String(head, 8, 4, Charsets.US_ASCII)
        if (tag == "RIFF" && sub == "WAVE") return "audio/x-wav"
        if (tag == "#!AM") return "audio/amr"
        if (tag == "fLaC") return "audio/flac"
        if (tag == "OggS") return "audio/ogg"
        if (tag == "ID3\u0003" || tag == "ID3\u0004") return "audio/mpeg"
    }
    return item.mimeType
}
