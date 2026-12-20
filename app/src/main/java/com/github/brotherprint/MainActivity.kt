package com.github.brotherprint

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.brotherprint.model.*
import com.github.brotherprint.pcl.PclDriver
import com.github.brotherprint.renderer.DocumentRenderer
import com.github.brotherprint.renderer.MonochromeConverter
import com.github.brotherprint.usb.PrinterConnectionState
import com.github.brotherprint.usb.UsbPrinterManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {

    private lateinit var usbPrinterManager: UsbPrinterManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usbPrinterManager = UsbPrinterManager(this)

        setContent {
            MaterialTheme {
                val connectionState by usbPrinterManager.connectionState.collectAsState()
                val scope = rememberCoroutineScope()
                val context = LocalContext.current

                // Test Print State
                var isPrintingTest by remember { mutableStateOf(false) }
                var testPrintResult by remember { mutableStateOf<String?>(null) }

                // Document State
                var documentFile by remember { mutableStateOf<File?>(null) }
                var documentName by remember { mutableStateOf<String?>(null) }
                var isPdf by remember { mutableStateOf(false) }
                var totalPages by remember { mutableIntStateOf(1) }
                var currentPageIndex by remember { mutableIntStateOf(0) }
                var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
                var isRenderingPreview by remember { mutableStateOf(false) }
                var previewError by remember { mutableStateOf<String?>(null) }

                // Document Print Pipeline State
                var isPrintingDocument by remember { mutableStateOf(false) }
                var documentPrintProgress by remember { mutableStateOf<String?>(null) }
                var documentPrintResult by remember { mutableStateOf<String?>(null) }

                // Print Settings State
                var printSettings by remember { mutableStateOf(PrintSettings()) }

                val chipColors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    containerColor = MaterialTheme.colorScheme.surface,
                    labelColor = MaterialTheme.colorScheme.onSurface
                )

                val filePickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri: Uri? ->
                    uri?.let {
                        scope.launch {
                            val name = getFileName(context, it)
                            val isPdfDoc = name.endsWith(".pdf", ignoreCase = true) ||
                                    context.contentResolver.getType(it) == "application/pdf"

                            val cachedFile = withContext(Dispatchers.IO) {
                                val target = File(context.cacheDir, if (isPdfDoc) "temp_doc.pdf" else "temp_doc.txt")
                                context.contentResolver.openInputStream(it)?.use { input ->
                                    target.outputStream().use { output ->
                                        input.copyTo(output)
                                    }
                                }
                                target
                            }

                            documentFile = cachedFile
                            documentName = name
                            isPdf = isPdfDoc
                            currentPageIndex = 0
                            previewError = null
                            documentPrintResult = null
                        }
                    }
                }

                // Re-render preview on document or settings change
                LaunchedEffect(documentFile, currentPageIndex, printSettings) {
                    val file = documentFile ?: return@LaunchedEffect
                    isRenderingPreview = true
                    previewError = null

                    withContext(Dispatchers.IO) {
                        try {
                            if (isPdf) {
                                val count = DocumentRenderer.getPdfPageCount(file)
                                totalPages = count
                                val safeIndex = currentPageIndex.coerceIn(0, (count - 1).coerceAtLeast(0))
                                val bmp = DocumentRenderer.renderPdfPage(
                                    file = file,
                                    pageIndex = safeIndex,
                                    settings = printSettings,
                                    previewMode = true
                                )
                                previewBitmap = bmp
                            } else {
                                val text = file.readText()
                                val pages = DocumentRenderer.renderTextToPages(text, printSettings)
                                totalPages = pages.size
                                val safeIndex = currentPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                                previewBitmap = pages.getOrNull(safeIndex)
                            }
                        } catch (e: Exception) {
                            previewBitmap = null
                            previewError = "Preview failed: ${e.localizedMessage ?: e.message}"
                        } finally {
                            isRenderingPreview = false
                        }
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "BrotherPrint",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        // Centered USB Status Card
                        UsbStatusCard(
                            state = connectionState,
                            isPrintingTest = isPrintingTest,
                            testPrintResult = testPrintResult,
                            onFindPrinterClick = { usbPrinterManager.scanForPrinter() },
                            onRequestPermissionClick = { usbPrinterManager.requestPermission() },
                            onPrintTestClick = {
                                scope.launch {
                                    isPrintingTest = true
                                    testPrintResult = null
                                    val result = usbPrinterManager.printTestPage()
                                    isPrintingTest = false
                                    testPrintResult = if (result.isSuccess) {
                                        "Test page sent!"
                                    } else {
                                        "Error: ${result.exceptionOrNull()?.message}"
                                    }
                                }
                            }
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        // Document Selection & Controls Card
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Button(
                                    onClick = {
                                        filePickerLauncher.launch(arrayOf("application/pdf", "text/plain"))
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (documentFile == null) "Select Document (PDF or TXT)" else "Change Document")
                                }

                                documentName?.let { name ->
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = name,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        textAlign = TextAlign.Center
                                    )
                                }

                                if (documentFile != null) {
                                    Spacer(modifier = Modifier.height(16.dp))

                                    // Orientation Options
                                    Text("Page Orientation", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceEvenly
                                    ) {
                                        PageOrientation.entries.forEach { orientation ->
                                            FilterChip(
                                                selected = printSettings.orientation == orientation,
                                                onClick = { printSettings = printSettings.copy(orientation = orientation) },
                                                label = { Text(orientation.name.lowercase().replaceFirstChar { it.uppercase() }, fontSize = 12.sp) },
                                                colors = chipColors
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))

                                    // Scaling Policy Options
                                    Text("Scaling Policy", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceEvenly
                                    ) {
                                        FilterChip(
                                            selected = printSettings.scalePolicy == ScalePolicy.FIT_PAGE,
                                            onClick = { printSettings = printSettings.copy(scalePolicy = ScalePolicy.FIT_PAGE) },
                                            label = { Text("Fit Page", fontSize = 12.sp) },
                                            colors = chipColors
                                        )
                                        FilterChip(
                                            selected = printSettings.scalePolicy == ScalePolicy.FILL_PAGE,
                                            onClick = { printSettings = printSettings.copy(scalePolicy = ScalePolicy.FILL_PAGE) },
                                            label = { Text("Fill Paper", fontSize = 12.sp) },
                                            colors = chipColors
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))

                                    // Paper Size Options
                                    Text("Paper Size", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceEvenly
                                    ) {
                                        PaperSize.entries.forEach { size ->
                                            FilterChip(
                                                selected = printSettings.paperSize == size,
                                                onClick = { printSettings = printSettings.copy(paperSize = size) },
                                                label = { Text(size.name, fontSize = 12.sp) },
                                                colors = chipColors
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))

                                    // Duplex Options (Sides)
                                    Text("Sides (Duplex)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceEvenly
                                    ) {
                                        DuplexMode.entries.forEach { mode ->
                                            FilterChip(
                                                selected = printSettings.duplex == mode,
                                                onClick = { printSettings = printSettings.copy(duplex = mode) },
                                                label = { Text(mode.displayName, fontSize = 12.sp) },
                                                colors = chipColors
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))

                                    // Copies Stepper
                                    Text("Copies", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                if (printSettings.copies > 1) {
                                                    printSettings = printSettings.copy(copies = printSettings.copies - 1)
                                                }
                                            },
                                            enabled = printSettings.copies > 1 && !isPrintingDocument
                                        ) {
                                            Text("−", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                        }

                                        Spacer(modifier = Modifier.width(20.dp))

                                        Text(
                                            text = "${printSettings.copies}",
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold
                                        )

                                        Spacer(modifier = Modifier.width(20.dp))

                                        OutlinedButton(
                                            onClick = {
                                                if (printSettings.copies < 99) {
                                                    printSettings = printSettings.copy(copies = printSettings.copies + 1)
                                                }
                                            },
                                            enabled = printSettings.copies < 99 && !isPrintingDocument
                                        ) {
                                            Text("+", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(16.dp))

                                    // Live Document Preview Box
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(340.dp)
                                            .background(Color(0xFFE8E8E8), RoundedCornerShape(8.dp))
                                            .padding(12.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isRenderingPreview) {
                                            CircularProgressIndicator()
                                        } else if (previewBitmap != null) {
                                            Image(
                                                bitmap = previewBitmap!!.asImageBitmap(),
                                                contentDescription = "Page Preview",
                                                modifier = Modifier.fillMaxSize(),
                                                contentScale = ContentScale.Fit
                                            )
                                        } else {
                                            Text(
                                                text = previewError ?: "Preview unavailable",
                                                fontSize = 13.sp,
                                                color = Color.DarkGray,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))

                                    // Page Navigation Bar
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        OutlinedButton(
                                            onClick = { if (currentPageIndex > 0) currentPageIndex-- },
                                            enabled = currentPageIndex > 0 && !isPrintingDocument
                                        ) {
                                            Text("◀")
                                        }

                                        Spacer(modifier = Modifier.width(16.dp))

                                        Text(
                                            text = "Page ${currentPageIndex + 1} of $totalPages",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium
                                        )

                                        Spacer(modifier = Modifier.width(16.dp))

                                        OutlinedButton(
                                            onClick = { if (currentPageIndex < totalPages - 1) currentPageIndex++ },
                                            enabled = currentPageIndex < totalPages - 1 && !isPrintingDocument
                                        ) {
                                            Text("▶")
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(16.dp))

                                    // Main Print Document Action
                                    val isConnected = connectionState is PrinterConnectionState.Connected

                                    if (isPrintingDocument) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.padding(vertical = 8.dp)
                                        ) {
                                            CircularProgressIndicator(modifier = Modifier.size(36.dp))
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Text(
                                                text = documentPrintProgress ?: "Streaming to printer...",
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    } else {
                                        Button(
                                            onClick = {
                                                val fileToPrint = documentFile ?: return@Button
                                                scope.launch {
                                                    isPrintingDocument = true
                                                    documentPrintResult = null

                                                    val result = printFullDocument(
                                                        file = fileToPrint,
                                                        isPdf = isPdf,
                                                        settings = printSettings,
                                                        pagesCount = totalPages,
                                                        onProgress = { current, total ->
                                                            documentPrintProgress = "Streaming page $current of $total to printer..."
                                                        }
                                                    )

                                                    isPrintingDocument = false
                                                    documentPrintProgress = null
                                                    documentPrintResult = if (result.isSuccess) {
                                                        "Document sent! Check printer output."
                                                    } else {
                                                        "Print failed: ${result.exceptionOrNull()?.message}"
                                                    }
                                                }
                                            },
                                            enabled = isConnected,
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.primary
                                            )
                                        ) {
                                            val copyText = if (printSettings.copies > 1) " × ${printSettings.copies}" else ""
                                            Text(
                                                text = if (isConnected) "Print Document ($totalPages pages$copyText)" else "Connect Printer to Print",
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }

                                    documentPrintResult?.let { msg ->
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = msg,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (msg.contains("sent")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(24.dp))

                        // Bottom Version Watermark
                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        usbPrinterManager.register()
    }

    override fun onStop() {
        super.onStop()
        usbPrinterManager.unregister()
    }

    private suspend fun printFullDocument(
        file: File,
        isPdf: Boolean,
        settings: PrintSettings,
        pagesCount: Int,
        onProgress: (current: Int, total: Int) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            // 1. Send Job Initialization Header (includes Duplex & Copies)
            val header = PclDriver.generateJobHeader(settings)
            val headerResult = usbPrinterManager.sendData(header)
            if (headerResult.isFailure) return@withContext headerResult

            // 2. Stream Page by Page
            if (isPdf) {
                for (pageIndex in 0 until pagesCount) {
                    onProgress(pageIndex + 1, pagesCount)

                    val bitmap = DocumentRenderer.renderPdfPage(
                        file = file,
                        pageIndex = pageIndex,
                        settings = settings,
                        previewMode = false
                    )

                    val monoPage = MonochromeConverter.toMonochrome1Bit(bitmap)
                    val rasterData = PclDriver.generatePageRaster(monoPage)

                    val pageResult = usbPrinterManager.sendData(rasterData)
                    if (pageResult.isFailure) return@withContext pageResult
                }
            } else {
                val text = file.readText()
                val pages = DocumentRenderer.renderTextToPages(text, settings)
                for ((index, bitmap) in pages.withIndex()) {
                    onProgress(index + 1, pages.size)

                    val monoPage = MonochromeConverter.toMonochrome1Bit(bitmap)
                    val rasterData = PclDriver.generatePageRaster(monoPage)

                    val pageResult = usbPrinterManager.sendData(rasterData)
                    if (pageResult.isFailure) return@withContext pageResult
                }
            }

            // 3. Send Job Footer
            val footer = PclDriver.generateJobFooter()
            usbPrinterManager.sendData(footer)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun getFileName(context: Context, uri: Uri): String {
        var name = "Document"
        val cursor = context.contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index != -1) {
                    name = it.getString(index)
                }
            }
        }
        return name
    }
}

@Composable
fun UsbStatusCard(
    state: PrinterConnectionState,
    isPrintingTest: Boolean,
    testPrintResult: String?,
    onFindPrinterClick: () -> Unit,
    onRequestPermissionClick: () -> Unit,
    onPrintTestClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when (state) {
                is PrinterConnectionState.Disconnected -> {
                    Text("🔴 Disconnected", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Connect a supported printer via USB cable.", fontSize = 13.sp, textAlign = TextAlign.Center)
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = onFindPrinterClick) { Text("Find Printer") }
                }

                is PrinterConnectionState.DeviceDetected -> {
                    Text("🟡 Printer Detected", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(state.deviceName, fontSize = 13.sp, textAlign = TextAlign.Center)
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = onRequestPermissionClick) { Text("Grant Permission") }
                }

                is PrinterConnectionState.PermissionRequested -> {
                    Text("⏳ Requesting Permission...", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }

                is PrinterConnectionState.PermissionDenied -> {
                    Text("⚠️ Permission Denied", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = onRequestPermissionClick) { Text("Retry Permission") }
                }

                is PrinterConnectionState.Connected -> {
                    Text("🟢 ${state.deviceName}", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    Text("Ready for print jobs", fontSize = 12.sp)

                    Spacer(modifier = Modifier.height(12.dp))

                    if (isPrintingTest) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    } else {
                        OutlinedButton(onClick = onPrintTestClick) {
                            Text("Print Test Page")
                        }
                    }

                    testPrintResult?.let { msg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = msg,
                            fontSize = 13.sp,
                            color = if (msg.contains("sent")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                    }
                }

                is PrinterConnectionState.Error -> {
                    Text("❌ Connection Error", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text(state.message, fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = onFindPrinterClick) { Text("Find Printer") }
                }
            }
        }
    }
}
