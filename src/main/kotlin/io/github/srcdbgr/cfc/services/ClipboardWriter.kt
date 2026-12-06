package io.github.srcdbgr.cfc.services

import com.intellij.openapi.application.EDT
import com.intellij.openapi.ide.CopyPasteManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.datatransfer.StringSelection

/**
 * Puts a document on the clipboard.
 *
 * The clipboard of the IDE is handed its contents on the UI thread, where its listeners expect to
 * be called. What happens there is kept to that one call: the document is complete and wrapped
 * before the switch, and it is never larger than the client's ceiling for a document in memory
 * (`CfcExecutor.MAX_DOCUMENT_BYTES`), so the time the call takes is bounded.
 */
object ClipboardWriter {
    suspend fun write(text: String) {
        val contents = StringSelection(text)
        withContext(Dispatchers.EDT) { CopyPasteManager.getInstance().setContents(contents) }
    }
}
