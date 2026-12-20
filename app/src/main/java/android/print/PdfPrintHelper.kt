package android.print

import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CompletableDeferred
import java.io.File
import java.io.IOException

object PdfPrintHelper {

    suspend fun printAdapterToPdf(
        adapter: PrintDocumentAdapter,
        outputFile: File
    ): File {
        val deferred = CompletableDeferred<File>()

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

        return deferred.await()
    }
}
