package com.capsopasme.scanner.core.data

import com.capsopasme.scanner.core.model.Document
import com.capsopasme.scanner.core.model.Page
import com.capsopasme.scanner.core.model.PageText
import com.capsopasme.scanner.core.pdf.PdfPageSize
import com.capsopasme.scanner.core.pdf.PdfWriter
import com.capsopasme.scanner.core.vision.PageCopies
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.ZonedDateTime
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** What an export is doing, and how many pages of it are done. */
data class ExportProgress(val step: Step, val done: Int, val total: Int) {
    enum class Step { ReadingText, WritingPages }
}

interface DocumentExporter {
    /**
     * Writes documents as [options] say and returns the files, which stay for at least a day: the app they are
     * handed to may take its time. Text that is needed and has not been read yet is read first.
     *
     * @throws IOException if there is nothing to export, or storage is full.
     */
    suspend fun export(documentIds: List<String>, options: ExportOptions, onProgress: (ExportProgress) -> Unit = {}): List<File>

    /** About how many bytes [export] would write. Takes a moment, because it tries a page or two. */
    suspend fun estimateSize(documentIds: List<String>, options: ExportOptions): Long
}

internal class DefaultDocumentExporter @Inject constructor(
    private val dao: DocumentDao,
    private val files: PageFiles,
    private val copies: PageCopies,
    private val texts: PageTexts,
    @param:ExportFolder private val folder: File,
    private val clock: Clock,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : DocumentExporter {
    override suspend fun export(
        documentIds: List<String>, options: ExportOptions, onProgress: (ExportProgress) -> Unit,
    ): List<File> = withContext(io) {
        if (options.format == ExportFormat.Pdf && options.withText) {
            texts.readNow(documentIds.toSet()) { done, total -> onProgress(ExportProgress(ExportProgress.Step.ReadingText, done, total)) }
        }
        val documents = documents(documentIds)
        if (documents.isEmpty()) throw IOException("The documents no longer exist")
        removeOldExports()
        val target = File(folder, UUID.randomUUID().toString())
        if (!target.mkdirs()) throw IOException("Cannot create the export folder")
        val total = documents.sumOf { it.pages.size }
        var done = 0
        val step = {
            ensureActive()
            onProgress(ExportProgress(ExportProgress.Step.WritingPages, done++, total))
        }
        try {
            val names = FileNames()
            documents.flatMap { document ->
                if (options.format == ExportFormat.Pdf) {
                    listOf(File(target, names.next(document.title, "pdf")).also { writePdf(document, it, options, step) })
                } else {
                    writeImages(document, target, names, options, step)
                }
            }
        } catch (e: Throwable) {
            target.deleteRecursively()
            throw e
        }
    }

    private suspend fun documents(ids: List<String>): List<Document> =
        ids.mapNotNull { dao.get(it)?.toDocument(files) }.filter { it.pages.isNotEmpty() }

    private suspend fun writePdf(document: Document, target: File, options: ExportOptions, step: () -> Unit) {
        val text = if (options.withText) texts.ofDocument(document.id).first() else emptyMap()
        val smaller = File(target.parentFile, "page.tmp")
        PdfWriter(target.outputStream().buffered(BUFFER)).use { pdf ->
            for (page in document.pages) {
                step()
                val size = options.paper.sizeFor(page)
                val itsText = text[page.id] ?: PageText.Empty
                val bilevel = page.bilevel
                if (bilevel != null) {
                    pdf.addBilevelPage(bilevel, size, itsText)
                } else {
                    pdf.addJpegPage(if (shrink(page.image, smaller, options.quality)) smaller else page.image, size, itsText)
                }
            }
            pdf.finish(document.title, ZonedDateTime.ofInstant(document.createdAt, clock.zone))
        }
        smaller.delete()
    }

    /** Returns false when the page is best left as it is. */
    private suspend fun shrink(image: File, target: File, quality: ExportQuality): Boolean {
        if (quality == ExportQuality.High) return false
        copies.jpeg(image, target, quality.longSide, quality.jpegQuality)
        return target.length() < image.length()
    }

    private suspend fun writeImages(
        document: Document, folder: File, names: FileNames, options: ExportOptions, step: () -> Unit,
    ): List<File> {
        val digits = maxOf(2, document.pages.size.toString().length)
        return document.pages.mapIndexed { index, page ->
            step()
            val name = if (document.pages.size == 1) document.title else "${document.title} ${(index + 1).toString().padStart(digits, '0')}"
            File(folder, names.next(name, options.format.extension)).also { writeImage(page, it, options) }
        }
    }

    private suspend fun writeImage(page: Page, target: File, options: ExportOptions) {
        val bilevel = page.bilevel
        when {
            options.format == ExportFormat.Png && bilevel != null -> bilevel.copyTo(target, overwrite = true)
            options.format == ExportFormat.Png -> copies.png(page.image, target, options.quality.longSide)
            !shrink(page.image, target, options.quality) -> page.image.copyTo(target, overwrite = true)
        }
    }

    override suspend fun estimateSize(documentIds: List<String>, options: ExportOptions): Long = withContext(io) {
        val pages = documents(documentIds).flatMap(Document::pages)
        val (ready, others) = pages.partition { page ->
            when (options.format) {
                ExportFormat.Pdf -> page.bilevel != null || options.quality == ExportQuality.High
                ExportFormat.Jpeg -> options.quality == ExportQuality.High
                ExportFormat.Png -> page.bilevel != null
            }
        }
        val known = ready.sumOf { page -> (page.bilevel.takeIf { options.format != ExportFormat.Jpeg } ?: page.image).length() }
        if (others.isEmpty()) return@withContext known
        // Pages of a document are much alike, so a few of them tell how the rest will turn out.
        val samples = List(minOf(SAMPLES, others.size)) { others[it * others.size / minOf(SAMPLES, others.size)] }
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create the export folder")
        val trial = File(folder, "${UUID.randomUUID()}.${options.format.extension}")
        try {
            var before = 0L
            var after = 0L
            for (page in samples) {
                ensureActive()
                writeImage(page, trial, options)
                before += page.image.length()
                after += trial.length()
            }
            known + (others.sumOf { it.image.length() } * (after / before.coerceAtLeast(1).toDouble())).toLong()
        } finally {
            trial.delete()
        }
    }

    private fun removeOldExports() {
        val limit = clock.instant().minus(KEPT_FOR).toEpochMilli()
        folder.listFiles().orEmpty().filter { it.lastModified() < limit }.forEach(File::deleteRecursively)
    }

    private fun PaperSize.sizeFor(page: Page): PdfPageSize? = when (this) {
        PaperSize.AsScanned -> null
        PaperSize.A4 -> PdfPageSize.A4.orientedLike(page.width, page.height)
        PaperSize.Letter -> PdfPageSize.Letter.orientedLike(page.width, page.height)
    }

    /** Gives no name twice, however alike the titles are. */
    private class FileNames {
        private val used = HashSet<String>()

        fun next(title: String, extension: String): String {
            val name = fileName(title)
            return generateSequence(1) { it + 1 }.map { if (it == 1) "$name.$extension" else "$name ($it).$extension" }
                .first { used.add(it.lowercase()) }
        }
    }

    companion object {
        private const val BUFFER = 1 shl 16
        private const val MAX_NAME_BYTES = 200
        private const val SAMPLES = 2
        private val KEPT_FOR: Duration = Duration.ofDays(1)
        private val timeSeparator = Regex("""(?<=\d):(?=\d)""")
        private val forbidden = Regex("""[\\/:*?"<>|\p{Cntrl}]+""")

        /** Keeps any script, and drops only what file systems refuse. */
        internal fun fileName(title: String): String {
            var name = title.replace(timeSeparator, ".").replace(forbidden, " ").replace(Regex("""\s+"""), " ").trim().trim('.')
            while (name.toByteArray().size > MAX_NAME_BYTES || name.lastOrNull()?.isHighSurrogate() == true) name = name.dropLast(1)
            return name.trim().ifEmpty { "Scan" }
        }
    }
}
