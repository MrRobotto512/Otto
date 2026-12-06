package com.cardash.phone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.res.ResourcesCompat
import com.cardash.link.Report
import com.cardash.link.ReportBlock
import com.cardash.link.Snap
import java.io.OutputStream
import java.util.TimeZone

/*
 * Draws the health report (what goes in it is decided in the shared code, Report.kt) as a letter-size PDF: dark text
 * on white so it prints cleanly. The file is written only where the owner chooses to save it.
 */
object ReportPdf {
    private const val W = 612; private const val H = 792; private const val M = 54f
    private const val LABEL = 190f

    fun write(ctx: Context, s: Snap, out: OutputStream) {
        val now = System.currentTimeMillis()
        val blocks = Report.build(s, Store.historyOf(s), Store.snapAt.takeIf { it > 0 } ?: now, now, TimeZone.getDefault())
        val bold = ResourcesCompat.getFont(ctx, R.font.rajdhani_bold) ?: Typeface.DEFAULT_BOLD
        val medium = ResourcesCompat.getFont(ctx, R.font.rajdhani_medium) ?: Typeface.DEFAULT
        fun paint(size: Float, face: Typeface, color: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = face; this.color = color }
        val ink = Color.rgb(20, 24, 31); val grey = Color.rgb(95, 104, 118); val blue = Color.rgb(36, 99, 235)
        val pTitle = paint(26f, bold, ink); val pCar = paint(17f, bold, blue); val pHead = paint(13f, bold, blue)
        val pLabel = paint(12.5f, bold, grey); val pValue = paint(12.5f, medium, ink); val pStrong = paint(14.5f, bold, ink); val pText = paint(12.5f, medium, ink); val pSmall = paint(10.5f, medium, grey)
        val line = Paint().apply { color = Color.rgb(214, 220, 229); strokeWidth = 1f }
        fun lay(text: String, p: TextPaint, width: Float) = StaticLayout.Builder.obtain(text, 0, text.length, p, width.toInt()).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(1.5f, 1f).setIncludePad(false).build()

        val doc = PdfDocument()
        var n = 0; var page: PdfDocument.Page? = null; var c: Canvas? = null; var y = M
        fun close() { page?.let { p -> c!!.drawText("Otto · ${s.car} · page $n", M, H - 30f, pSmall); doc.finishPage(p) }; page = null }
        fun open() { close(); n++; page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, n).create()); c = page!!.canvas; y = M }
        /** Makes sure [need] points fit on this page, starting a new one when they do not. */
        fun room(need: Float) { if (page == null || y + need > H - 54f) open() }
        fun draw(l: StaticLayout, x: Float) { c!!.save(); c!!.translate(x, y); l.draw(c!!); c!!.restore() }
        val full = W - 2 * M

        blocks.forEachIndexed { i, b ->
            when (b.kind) {
                Report.TITLE -> {
                    room(80f)
                    c!!.drawText(b.text, M, y + 24f, pTitle); y += 34f
                    c!!.drawText(b.value, M, y + 16f, pCar); y += 28f
                }
                Report.HEAD -> {
                    // a heading is never left alone at the foot of a page
                    room(64f); y += 12f
                    c!!.drawText(b.text.uppercase(), M, y + 11f, pHead.apply { letterSpacing = 0.12f }); y += 17f
                    c!!.drawLine(M, y, W - M, y, line); y += 9f
                }
                Report.PAIR -> {
                    val v = lay(b.value, pValue, full - LABEL); val l = lay(b.text, pLabel, LABEL - 12f)
                    val h = maxOf(v.height, l.height).toFloat()
                    room(h + 5f); draw(l, M); draw(v, M + LABEL); y += h + 5f
                }
                else -> {
                    val p = when (b.kind) { Report.STRONG -> pStrong; Report.SMALL -> pSmall; else -> pText }
                    val l = lay(b.text, p, full)
                    // the closing small print gets a little air above it
                    val gap = if (b.kind == Report.SMALL && i == blocks.lastIndex) 16f else if (b.kind == Report.STRONG) 3f else 0f
                    room(l.height + gap + 6f); y += gap; draw(l, M); y += l.height + 6f
                }
            }
        }
        close()
        doc.writeTo(out); doc.close()
    }
}

/** The button that makes the report: asks where to save it, then writes it there. Nothing is sent anywhere. */
@Composable
internal fun ReportButton(s: Snap) {
    val ctx = LocalContext.current
    var said by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) said = if (runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { ReportPdf.write(ctx, s, it) } }.isSuccess) "Report saved." else "The report could not be saved there."
    }
    OutlineButton("Save a health report (PDF)") { said = null; save.launch(Report.fileName(s, System.currentTimeMillis(), TimeZone.getDefault())) }
    said?.let { Body(it, if (it == "Report saved.") Good else Warn, 15) }
}
