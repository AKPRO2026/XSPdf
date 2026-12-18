package com.aaouanouk.xspdf

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var bridge: PdfScannerBridge

    private val openPdfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            loadPdfFromUri(uri)
        }
    }

    private val scannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val pdf = scanResult?.pdf
            if (pdf != null) {
                loadPdfFromUri(pdf.uri, isScanned = true)
            } else {
                Toast.makeText(this, "Aucun document numérisé", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        setContentView(webView)

        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.builtInZoomControls = false

        bridge = PdfScannerBridge(
            activity = this,
            onRequestOpenPdf = {
                openPdfLauncher.launch(arrayOf("application/pdf"))
            },
            onRequestScan = {
                launchMlKitScanner()
            }
        )

        webView.addJavascriptInterface(bridge, "AndroidXSPdf")
        webView.webViewClient = WebViewClient()
        webView.webChromeClient = WebChromeClient()

        webView.loadUrl("file:///android_asset/index.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript(
                    "(function(){ if(typeof handleAndroidBack==='function'){ return handleAndroidBack(); } return 'EXIT'; })()"
                ) { res ->
                    if (res == null || res.contains("EXIT")) {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val dataUri = intent?.data ?: return
        if (intent.action == Intent.ACTION_VIEW) {
            webView.postDelayed({
                loadPdfFromUri(dataUri)
            }, 400)
        }
    }

    private fun launchMlKitScanner() {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(30)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()

        val scanner = GmsDocumentScanning.getClient(options)
        scanner.getStartScanIntent(this)
            .addOnSuccessListener { intentSender ->
                scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            }
            .addOnFailureListener { e ->
                Toast.makeText(
                    this,
                    "Scanner HD indisponible : ${e.localizedMessage ?: "Google Play Services requis"}",
                    Toast.LENGTH_LONG
                ).show()
            }
    }

    private fun loadPdfFromUri(uri: Uri, isScanned: Boolean = false) {
        try {
            val scansDir = File(filesDir, "xspdf_docs").apply { mkdirs() }
            val fileName = if (isScanned) {
                "Scan_XSPdf_${System.currentTimeMillis()}.pdf"
            } else {
                bridge.resolveDisplayName(uri) ?: "Document_${System.currentTimeMillis()}.pdf"
            }
            val localFile = File(scansDir, fileName)
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(localFile).use { output ->
                    input.copyTo(output)
                }
            }
            val infoJson = bridge.openLocalPdf(localFile, isScanned)
            webView.post {
                val escaped = infoJson.replace("\\", "\\\\").replace("'", "\\'")
                webView.evaluateJavascript("onNativePdfLoaded('$escaped')", null)
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Erreur d'ouverture PDF : ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        bridge.closeCurrentPdf()
        super.onDestroy()
    }
}
