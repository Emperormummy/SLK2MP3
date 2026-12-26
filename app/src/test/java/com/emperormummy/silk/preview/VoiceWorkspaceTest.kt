package com.emperormummy.silk.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Workspace 单一数据源、入队幂等、上限与状态同步单测。 */
class VoiceWorkspaceTest {

    private fun item(uri: String, decodable: Boolean = true): VoiceFileItem =
        VoiceFileItem(
            uriString = uri,
            name = uri.substringAfterLast('/'),
            sizeBytes = 10_000L,
            lastModified = 1_700_000_000_000L,
            durationMs = null,
            status = VoiceItemStatus.PendingPreview,
            decodable = decodable,
        )

    @Test
    fun `send to transcode is idempotent for repeated URIs and writes exact handoff notice`() {
        val ws = VoiceWorkspace()
        ws.addPreviewFiles(listOf(item("content://a/1"), item("content://a/2")))

        val r1 = ws.sendToTranscode(listOf("content://a/1", "content://a/1"))
        assertEquals(1, r1.added)
        assertEquals(0, r1.duplicates)
        assertEquals(1, ws.snapshot().transcodeQueue.size)
        assertEquals(VoiceItemStatus.Sent, ws.snapshot().items.first { it.uriString == "content://a/1" }.status)
        assertEquals("已添加 1 个文件，确认后开始", ws.snapshot().handoffNotice)

        // 重复发送同一 URI：幂等，不重复入队
        val r2 = ws.sendToTranscode(listOf("content://a/1"))
        assertEquals(0, r2.added)
        assertEquals(1, r2.duplicates)
        assertEquals(1, ws.snapshot().transcodeQueue.size)
        assertEquals("已在转码队列", ws.snapshot().handoffNotice)

        // 部分重复：只补入新的
        // 部分重复：单次调用内先用 distinct() 去重（a/2 只算一次新入队），已在队列的 a/1 计 1 个重复
        val r3 = ws.sendToTranscode(listOf("content://a/1", "content://a/2", "content://a/2"))
        assertEquals(1, r3.added)
        assertEquals(1, r3.duplicates)
        assertEquals(2, ws.snapshot().transcodeQueue.size)
    }

    @Test
    fun `undecodable AMR items are skipped and marked Undecodable`() {
        val ws = VoiceWorkspace()
        ws.addPreviewFiles(listOf(item("content://amr/1"), item("content://amr/bad", decodable = false)))
        ws.updateFileMetadata("content://amr/1", durationMs = 1200L, formatLabel = "AMR-NB", decodable = false, unsupportedReason = "不支持 AMR-NB")

        val res = ws.sendToTranscode(listOf("content://amr/1", "content://amr/bad"))
        assertEquals(0, res.added)
        assertEquals(2, res.skippedUndecodable)
        assertTrue(ws.snapshot().transcodeQueue.isEmpty())
        assertTrue(ws.snapshot().items.all { it.status == VoiceItemStatus.Undecodable })
    }

    @Test
    fun `queue status updates sync back to preview badges and removal keeps items in preview list`() {
        val ws = VoiceWorkspace()
        ws.addPreviewFiles(listOf(item("content://a/1")))
        ws.sendToTranscode(listOf("content://a/1"))
        val entryId = ws.snapshot().transcodeQueue.first().id

        ws.updateQueueEntry(entryId, QueueEntryState.Running, progress = 0.5f)
        assertEquals(VoiceItemStatus.Transcoding, ws.snapshot().items.single().status)

        ws.updateQueueEntry(entryId, QueueEntryState.Success, progress = 1f, message = "a.mp3")
        assertEquals(VoiceItemStatus.Done, ws.snapshot().items.single().status)

        ws.updateQueueEntry(entryId, QueueEntryState.Failed, message = "磁盘满")
        assertEquals(VoiceItemStatus.Failed, ws.snapshot().items.single().status)

        // 从转码队列移除后，文件仍保留在预览工作集里
        ws.removeQueueEntry(entryId)
        assertTrue(ws.snapshot().transcodeQueue.isEmpty())
        assertEquals(1, ws.snapshot().items.size)
        assertEquals(VoiceItemStatus.PendingPreview, ws.snapshot().items.single().status)

        // 移除后可再次入队
        val again = ws.sendToTranscode(listOf("content://a/1"))
        assertEquals(1, again.added)
    }

    @Test
    fun `batch additions are capped at 200 with overflow count and dedupe by URI`() {
        val ws = VoiceWorkspace()
        val batch = (1..250).map { item("content://file/$it") }
        val res = ws.addPreviewFiles(batch)
        assertEquals(200, res.added)
        assertEquals(50, res.overflow)
        assertEquals(200, ws.snapshot().items.size)
        assertEquals("content://file/1", ws.snapshot().previewSelection)

        // 再添加已存在的 200 个，不产生重复项
        val res2 = ws.addPreviewFiles(batch.take(200))
        assertEquals(0, res2.added)
        assertEquals(200, res2.duplicates)
        assertEquals(200, ws.snapshot().items.size)
    }

    @Test
    fun `picker enqueue from transcode page does not hijack previewSelection and focusPreview bumps token`() {
        val ws = VoiceWorkspace()
        ws.addPreviewFiles(listOf(item("content://a/1")))
        assertEquals("content://a/1", ws.snapshot().previewSelection)
        val tokenBefore = ws.snapshot().previewFocusToken

        // 在转码页直接添加文件：不改变预览页选中项
        val r = ws.enqueueDirectlyFromPicker(listOf(item("content://b/2"), item("content://b/3")))
        assertTrue(r.added >= 2)
        assertEquals("content://a/1", ws.snapshot().previewSelection)
        assertEquals(tokenBefore, ws.snapshot().previewFocusToken)

        // 转码页点「预览」聚焦同一个 URI：令牌也必须递增（保证能唤醒恢复）
        ws.focusPreview("content://a/1")
        assertEquals(tokenBefore + 1, ws.snapshot().previewFocusToken)
        assertEquals("content://a/1", ws.snapshot().previewSelection)
    }

    @Test
    fun `selection switching does not touch transcode queue`() {
        val ws = VoiceWorkspace()
        ws.addPreviewFiles(listOf(item("content://a/1"), item("content://a/2")))
        ws.sendToTranscode(listOf("content://a/2"))
        ws.selectPreview("content://a/2")
        assertEquals("content://a/2", ws.snapshot().previewSelection)
        assertEquals(1, ws.snapshot().transcodeQueue.size)
        assertNotNull(ws.state.value)
    }
}
