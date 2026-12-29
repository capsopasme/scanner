package com.capsopasme.scanner.core.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Needs a font with Chinese characters, which every phone has. */
class ChineseTextTest {
    private val recognizer = DefaultTextRecognizer(VisionTestEnvironment.textModels, Dispatchers.Default)

    private fun read(draw: Canvas.(Paint) -> Unit): String {
        val picture = Bitmap.createBitmap(1240, 1754, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        Canvas(picture).draw(
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 48f
            },
        )
        val file = File(VisionTestEnvironment.temporaryFolder(), "chinese.png")
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return try {
            runBlocking { recognizer.read(file) }.text
        } finally {
            file.delete()
        }
    }

    @Test
    fun chineseAndEnglishAreReadTogether() {
        val lines = listOf("房屋租赁合同", "甲方：张三　乙方：李四", "租期自2026年1月1日起，共12个月。", "押金 deposit 为人民币3000元。")
        val text = read { paint -> lines.forEachIndexed { i, line -> drawText(line, 120f, 300f + i * 120, paint) } }
        // The width of punctuation and spaces is a matter of taste.
        fun String.plain() = java.text.Normalizer.normalize(this, java.text.Normalizer.Form.NFKC).filterNot(Char::isWhitespace)
        assertThat(text.plain()).isEqualTo(lines.joinToString("").plain())
    }

    @Test
    fun columnsAreReadFromRightToLeft() {
        val columns = listOf("床前明月光疑是地上霜", "舉頭望明月低頭思故鄉")
        val text = read { paint ->
            columns.forEachIndexed { x, column ->
                column.forEachIndexed { y, character -> drawText("$character", 900f - x * 110, 300f + y * 54, paint) }
            }
        }
        assertThat(text.filterNot(Char::isWhitespace)).isEqualTo(columns.joinToString(""))
    }
}
