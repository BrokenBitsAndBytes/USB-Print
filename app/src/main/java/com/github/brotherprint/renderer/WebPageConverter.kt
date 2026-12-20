package com.github.brotherprint.renderer

import android.content.Context
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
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

                    val attributes = PrintAttributes.Builder()
                        .setMediaSize(PrintAttributes.MediaSize.NA_LETTER)
                        .setResolution(PrintAttributes.Resolution("web_print", "Web Print", 300, 300))
                        .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                        .build()

                    adapter.onLayout(
                        null,
                        attributes,
                        CancellationSignal(),
                        object : PrintDocumentAdapter.LayoutResultCallback() {
                            override fun onLayoutFinished(info: PrintDocumentInfo?, changed: Boolean) {
                                try {
                                    outputFile.delete()
                                    val pfd = ParcelFileDescriptor.open(
                                        outputFile,
                                        ParcelFileDescriptor.MODE_CREATE or
                                                ParcelFileDescriptor.MODE_READ_WRITE or
                                                ParcelFileDescriptor.MODE_TRUNCATE
                                    )

                                    adapter.onWrite(
                                        arrayOf(PageRange.ALL_PAGES),
                                        pfd,
                                        CancellationSignal(),
                                        object : PrintDocumentAdapter.WriteResultCallback() {
                                            override fun onWriteFinished(pages: Array<out PageRange>?) {
                                                pfd.close()
                                                deferred.complete(outputFile)
                                            }

                                            override fun onWriteFailed(error: CharSequence?) {
                                                pfd.close()
                                                deferred.completeExceptionally(IOException(error?.toString() ?: "Failed to write web page"))
                                            }
                                        }
                                    )
                                } catch (e: Exception) {
                                    deferred.completeExceptionally(e)
                                }
                            }

                            override fun onLayoutFailed(error: CharSequence?) {
                                deferred.completeExceptionally(IOException(error?.toString() ?: "Failed to layout web page"))
                            }
                        },
                        null
                    )
                }
            }

            webView.loadUrl(safeUrl)
        } catch (e: Exception) {
            deferred.completeExceptionally(e)
        }

        try {
            val file = deferred.await()
            Result.success(file)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
