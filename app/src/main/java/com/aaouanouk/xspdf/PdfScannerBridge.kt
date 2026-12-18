package com.aaouanouk.xspdf

import android.app.Activity
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.JavascriptInterface
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

class PdfScannerBridge(
    private val activity: Activity,
    private val onRequestOpenPdf: () -> Unit,
    private val onRequestScan: () -> Unit
) {
    private var fileDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null
    private var currentFile: File? = null

    @JavascriptInterface
    fun isNativeReady(): Boolean = true

    @JavascriptInterface
    fun openPdfPicker() {
        activity.runOnUiThread { onRequestOpenPdf() }
    }

    @JavascriptInterface
    fun startDocumentScan() {
        activity.runOnUiThread { onRequestScan() }
    }

    @Synchronized
    fun openLocalPdf(file: File, isScanned: Boolean): String {
        closeCurrentPdf()
        currentFile = file
        fileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        pdfRenderer = PdfRenderer(fileDescriptor!!)
        val count = pdfRenderer?.pageCount ?: 0
        return JSONObject().apply {
            put("name", file.name)
            put("pageCount", count)
            put("sizeBytes", file.length())
            put("isScanned", isScanned)
        }.toString()
    }

    @JavascriptInterface
    @Synchronized
    fun renderPageBase64(pageIndex: Int, scalePercent: Int): String {
        val renderer = pdfRenderer ?: return ""
        if (pageIndex < 0 || pageIndex >= renderer.pageCount) return ""
        val page = renderer.openPage(pageIndex)
        return try {
            val scale = (scalePercent.coerceIn(50, 250) / 100f) * 1.6f
            val width = (page.width * scale).toInt().coerceAtLeast(1)
            val height = (page.height * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            bitmap.recycle()
            "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            page.close()
        }
    }

    @JavascriptInterface
    fun shareCurrentPdf() {
        val file = currentFile ?: return
        activity.runOnUiThread {
            try {
                val uri = FileProvider.getUriForFile(
                    activity,
                    "${activity.packageName}.fileprovider",
                    file
                )
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity.startActivity(Intent.createChooser(shareIntent, "Partager / Enregistrer le PDF"))
            } catch (e: Exception) {
                Toast.makeText(activity, "Partage impossible : ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @JavascriptInterface
    fun saveCurrentPdfToDownloads() {
        val file = currentFile ?: return
        activity.runOnUiThread {
            try {
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!downloadsDir.exists()) downloadsDir.mkdirs()
                val dest = File(downloadsDir, file.name)
                FileInputStream(file).use { input ->
                    FileOutputStream(dest).use { output ->
                        input.copyTo(output)
                    }
                }
                Toast.makeText(activity, "Enregistré dans Téléchargements : ${file.name}", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(activity, "Erreur de sauvegarde : ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun resolveDisplayName(uri: Uri): String? {
        var name: String? = null
        val cursor: Cursor? = activity.contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = it.getString(idx)
            }
        }
        return name
    }

    @Synchronized
    fun closeCurrentPdf() {
        try {
            pdfRenderer?.close()
        } catch (_: Exception) {
        }
        try {
            fileDescriptor?.close()
        } catch (_: Exception) {
        }
        pdfRenderer = null
        fileDescriptor = null
    }
}
