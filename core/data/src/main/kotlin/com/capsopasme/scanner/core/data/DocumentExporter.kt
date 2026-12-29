package com.capsopasme.scanner.core.data

import com.capsopasme.scanner.core.pdf.PdfWriter
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.ZonedDateTime
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

interface DocumentExporter {
    /**
     * Writes a document as a PDF and returns the file, which stays until the next export.
     *
     * @throws IOException if the document is gone or storage is full.
     */
    suspend fun exportPdf(documentId: String): File
}

internal class DefaultDocumentExporter @Inject constructor(
    private val dao: DocumentDao,
    private val files: PageFiles,
    @param:ExportFolder private val folder: File,
    private val clock: Clock,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : DocumentExporter {
    override suspend fun exportPdf(documentId: String): File = withContext(io) {
        val document = dao.get(documentId)?.toDocument(files) ?: throw IOException("The document no longer exists")
        if (document.pages.isEmpty()) throw IOException("The document has no pages")
        folder.deleteRecursively()
        if (!folder.mkdirs()) throw IOException("Cannot create the export folder")
        val target = File(folder, "${fileName(document.title)}.pdf")
        try {
            PdfWriter(target.outputStream().buffered(BUFFER)).use { pdf ->
                for (page in document.pages) {
                    ensureActive()
                    page.bilevel?.let(pdf::addBilevelPage) ?: pdf.addJpegPage(page.image)
                }
                pdf.finish(document.title, ZonedDateTime.ofInstant(document.createdAt, clock.zone))
            }
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
        target
    }

    companion object {
        private const val BUFFER = 1 shl 16
        private const val MAX_NAME_BYTES = 200
        private val timeSeparator = Regex("""(?<=\d):(?=\d)""")
        private val forbidden = Regex("""[\\/:*?"<>|\p{Cntrl}]+""")

        /** Keeps any script, and drops only what file systems refuse. */
        internal fun fileName(title: String): String {
            var name = title.replace(timeSeparator, ".").replace(forbidden, " ").replace(Regex("""\s+"""), " ").trim().trim('.')
            while (name.toByteArray().size > MAX_NAME_BYTES) name = name.dropLast(1)
            return name.trim().ifEmpty { "Scan" }
        }
    }
}
