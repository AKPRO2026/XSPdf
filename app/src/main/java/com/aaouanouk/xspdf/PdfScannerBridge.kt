package com.aaouanouk.xspdf

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.core.content.FileProvider
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

class PdfScannerBridge(
    private val activity: MainActivity,
    private val webView: WebView
) {
    private var currentPfd: ParcelFileDescriptor? = null
    private var currentRenderer: PdfRenderer? = null
    private var currentPdfFile: File? = null

    @JavascriptInterface
    fun startDocumentScan() {
        activity.runOnUiThread {
            val options = GmsDocumentScannerOptions.Builder()
                .setGalleryImportAllowed(true)
                .setPageLimit(30)
                .setResultFormats(
                    GmsDocumentScannerOptions.RESULT_FORMAT_PDF,
                    GmsDocumentScannerOptions.RESULT_FORMAT_JPEG
                )
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                .build()

            val scanner = GmsDocumentScanning.getClient(options)
            scanner.getStartScanIntent(activity)
                .addOnSuccessListener { intentSender ->
                    activity.launchScanner(intentSender)
                }
                .addOnFailureListener { err ->
                    notifyJs("onScanError", err.message ?: "Scanner indisponible")
                }
        }
    }

    fun handleScanResult(data: Intent?) {
        val result = GmsDocumentScanningResult.fromActivityResultIntent(data) ?: return
        val pdf = result.pdf ?: return
        try {
            val scansDir = File(activity.getExternalFilesDir(null), "XSPdf_Scans")
            if (!scansDir.exists()) scansDir.mkdirs()
            val outFile = File(scansDir, "Scan_XSPdf_${System.currentTimeMillis()}.pdf")
            activity.contentResolver.openInputStream(pdf.uri)?.use { input ->
                FileOutputStream(outFile).use { output -> input.copyTo(output) }
            }
            openPdfFile(outFile)
            notifyJs("onScanCompleted", outFile.absolutePath)
        } catch (e: Exception) {
            notifyJs("onScanError", e.message ?: "Erreur sauvegarde PDF")
        }
    }

    fun openPdfFromUri(uri: Uri) {
        try {
            val cacheFile = File(activity.cacheDir, "current_xspdf.pdf")
            activity.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(cacheFile).use { output -> input.copyTo(output) }
            }
            openPdfFile(cacheFile)
        } catch (e: Exception) {
            notifyJs("onPdfError", e.message ?: "Impossible d'ouvrir le PDF")
        }
    }

    private fun openPdfFile(file: File) {
        currentRenderer?.close()
        currentPfd?.close()
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(pfd)
        currentPdfFile = file
        currentPfd = pfd
        currentRenderer = renderer

        val info = JSONObject().apply {
            put("name", file.name)
            put("pageCount", renderer.pageCount)
            put("path", file.absolutePath)
        }
        notifyJs("onPdfLoaded", info.toString())
    }

    @JavascriptInterface
    fun renderPageBase64(pageIndex: Int, scale: Float): String {
        val renderer = currentRenderer ?: return ""
        if (pageIndex < 0 || pageIndex >= renderer.pageCount) return ""
        return try {
            renderer.openPage(pageIndex).use { page ->
                val clampedScale = scale.coerceIn(0.5f, 3.0f)
                val w = (page.width * clampedScale).toInt().coerceAtLeast(100)
                val h = (page.height * clampedScale).toInt().coerceAtLeast(100)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val baos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, baos)
                bmp.recycle()
                "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            }
        } catch (e: Exception) {
            ""
        }
    }

    @JavascriptInterface
    fun shareCurrentPdf() {
        val file = currentPdfFile ?: return
        activity.runOnUiThread {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(Intent.createChooser(share, "Partager le PDF via XSPdf"))
        }
    }

    private fun notifyJs(fn: String, payload: String) {
        val escaped = JSONObject.quote(payload)
        activity.runOnUiThread {
            webView.evaluateJavascript("if(window.$fn){window.$fn($escaped);}", null)
        }
    }
}
