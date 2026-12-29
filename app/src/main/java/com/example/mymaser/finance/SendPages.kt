package com.example.mymaser.finance

import com.example.mymaser.ai.gemini.AiError
import com.example.mymaser.ai.gemini.AiInput
import com.example.mymaser.ai.gemini.AiResult
import com.example.mymaser.ai.gemini.MAX_FILE_BYTES
import com.example.mymaser.finance.scan.PageCover
import com.example.mymaser.finance.scan.ScanPage
import com.example.mymaser.finance.statement.StatementTable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * The table in the pages the user agreed to send, without those they left out, of which not even a
 * picture is made. [send] gets only what [cover] made of them, and
 * nothing at all when AI is off or one of the pages can't be made: the rest wouldn't add up.
 */
internal suspend fun readCovered(
    asked: StatementImport.Covering,
    isAiOn: suspend () -> Boolean,
    cover: (ScanPage, List<PageCover>, limit: Int) -> ByteArray?,
    send: suspend (List<AiInput.File>) -> AiResult<List<List<String>>>
): AiResult<StatementTable> {
    // It may have been turned off since.
    if (!isAiOn()) return AiResult.Error(AiError.Disabled)
    val pages = asked.toSend
    if (pages.isEmpty()) return AiResult.Error(AiError.Failed)
    val pictures = withContext(Dispatchers.Default) {
        pages.map { [page, covers] ->
            ensureActive()
            cover(page, covers, MAX_FILE_BYTES / pages.size)
        }
    }
    if (null in pictures) return AiResult.Error(AiError.Failed)
    // Making them takes a while.
    if (!isAiOn()) return AiResult.Error(AiError.Disabled)
    val reply = send(pictures.filterNotNull().map { AiInput.File(it, "image/jpeg") })
    return when (reply) {
        is AiResult.Error -> reply

        is AiResult.Success -> StatementTable(
            reply.value,
            isFromPictures = true,
            mayOverlap = pages.size > 1,
            leftOut = asked.leftOut
        )
            .takeIf { it.hasCells }?.let { AiResult.Success(it) }
            ?: AiResult.Error(AiError.Failed)
    }
}
