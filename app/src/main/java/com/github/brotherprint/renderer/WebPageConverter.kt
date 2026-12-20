package com.github.brotherprint.renderer

import android.content.Context
import android.print.PdfPrintHelper
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

object WebPageConverter {

    suspend fun convertUrlToPdf(
        context: Context,
        url: String,
        outputFile: File
    ): Result<File> = withContext(Dispatchers.Main) {
        val deferred = CompletableDeferred<File>()

        try {
            val webView = WebView(context)
            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true
            webView.settings.useWideViewPort = true
            webView.settings.loadWithOverviewMode = true

            val safeUrl = if (!url.startsWith("http://") && !url.startsWith("https://")) {
                "https://$url"
            } else {
                url
            }

            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                    super.onPageFinished(view, finishedUrl)
                    val adapter = view?.createPrintDocumentAdapter("web_document")
                    if (adapter == null) {
                        deferred.completeExceptionally(IOException("Unable to create print adapter for web page"))
                        return
                    }

                    CoroutineScope(Dispatchers.Main).launch {
                        try {
                            val file = PdfPrintHelper.printAdapterToPdf(adapter, outputFile)
                            deferred.complete(file)
                        } catch (e: Exception) {
                            deferred.completeExceptionally(e)
                        }
                    }
                }
            }

            webView.loadUrl(safeUrl)
            val file = deferred.await()
            Result.success(file)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
