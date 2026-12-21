package com.github.brotherprint

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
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
import com.github.brotherprint.renderer.WebPageConverter
import com.github.brotherprint.usb.PrinterConnectionState
import com.github.brotherprint.usb.UsbPrinterManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class PageRangeMode(val displayName: String) {
    ALL("All Pages"),
    CURRENT("Current"),
    CUSTOM("Custom")
}

class MainActivity : ComponentActivity() {

    private lateinit var usbPrinterManager: UsbPrinterManager
    private val incomingUriState = mutableStateOf<Uri?>(null)
    private val incomingUrlState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usbPrinterManager = UsbPrinterManager(this)

        handleIncomingIntent(intent)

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

                // Web Page Loading State
                var showUrlDialog by remember { mutableStateOf(false) }
                var urlInputText by remember { mutableStateOf("") }
                var isConvertingWeb by remember { mutableStateOf(false) }

                // Page Range Selection State
                var pageRangeMode by remember { mutableStateOf(PageRangeMode.ALL) }
                var customRangeText by remember { mutableStateOf("") }

                // Document Print Pipeline & Cancellation State
                var isPrintingDocument by remember { mutableStateOf(false) }
                var documentPrintProgress by remember { mutableStateOf<String?>(null) }
                var documentPrintResult by remember { mutableStateOf<String?>(null) }
                var currentPrintJob by remember { mutableStateOf<Job?>(null) }

                // Print Settings State
                var printSettings by remember { mutableStateOf(PrintSettings()) }

                val chipColors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    containerColor = MaterialTheme.colorScheme.surface,
                    labelColor = MaterialTheme.colorScheme.onSurface
                )

                val targetPageIndices = remember(pageRangeMode, customRangeText, currentPageIndex, totalPages) {
                    when (pageRangeMode) {
                        PageRangeMode.ALL -> (0 until totalPages).toList()
                        PageRangeMode.CURRENT -> listOf(currentPageIndex)
                        PageRangeMode.CUSTOM -> parsePageRange(customRangeText, totalPages)
                    }
                }

                // Ingestion helper for files
                fun ingestUri(uri: Uri) {
                    scope.launch {
                        val name = getFileName(context, uri)
                        val isPdfDoc = name.endsWith(".pdf", ignoreCase = true) ||
                                context.contentResolver.getType(uri) == "application/pdf"

                        val cachedFile = withContext(Dispatchers.IO) {
                            val target = File(context.cacheDir, if (isPdfDoc) "temp_doc.pdf" else "temp_doc.txt")
                            context.contentResolver.openInputStream(uri)?.use { input ->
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
                        pageRangeMode = PageRangeMode.ALL
                        customRangeText = ""
                        previewError = null
                        documentPrintResult = null
                    }
                }

                // Ingestion helper for web URLs
                fun ingestUrl(url: String) {
                    scope.launch {
                        isConvertingWeb = true
                        previewError = null
                        val target = File(context.cacheDir, "temp_doc.pdf")
                        val result = WebPageConverter.convertUrlToPdf(context, url, target)
                        isConvertingWeb = false

                        if (result.isSuccess) {
                            documentFile = target
                            val cleanName = url.removePrefix("https://").removePrefix("http://").take(30)
                            documentName = "Web: $cleanName"
                            isPdf = true
                            currentPageIndex = 0
                            pageRangeMode = PageRangeMode.ALL
                            customRangeText = ""
                            previewError = null
                            documentPrintResult = null
                        } else {
                            previewError = "Failed to load webpage: ${result.exceptionOrNull()?.message}"
                        }
                    }
                }

                // File Picker Launcher
                val filePickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri: Uri? ->
                    uri?.let { ingestUri(it) }
                }

                // Watch for shared incoming URIs from external apps
                val sharedUri by incomingUriState
                LaunchedEffect(sharedUri) {
                    sharedUri?.let {
                        ingestUri(it)
                        incomingUriState.value = null
                    }
                }

                // Watch for shared incoming URLs from browsers
                val sharedUrl by incomingUrlState
                LaunchedEffect(sharedUrl) {
                    sharedUrl?.let {
                        ingestUrl(it)
                        incomingUrlState.value = null
                    }
                }

                // Disconnect safety: abort in-flight job if cable is unplugged
                LaunchedEffect(connectionState) {
                    if (connectionState is PrinterConnectionState.Disconnected && isPrintingDocument) {
                        currentPrintJob?.cancel()
                        currentPrintJob = null
                        isPrintingDocument = false
                        documentPrintProgress = null
                        documentPrintResult = "Printer was disconnected mid-job."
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

                // URL Input Dialog
                if (showUrlDialog) {
                    AlertDialog(
                        onDismissRequest = { showUrlDialog = false },
                        title = { Text("Print Web Page") },
                        text = {
                            Column {
                                Text("Enter the full URL of the webpage you wish to print:", fontSize = 14.sp)
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = urlInputText,
                                    onValueChange = { urlInputText = it },
                                    label = { Text("https://example.com") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    if (urlInputText.isNotBlank()) {
                                        showUrlDialog = false
                                        ingestUrl(urlInputText.trim())
                                    }
                                }
                            ) {
                                Text("Load Page")
                            }
                        },
                        dismissButton = {
                            OutlinedButton(onClick = { showUrlDialog = false }) {
                                Text("Cancel")
                            }
                        }
                    )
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
                                // Action Buttons (Choose File vs Web URL)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            filePickerLauncher.launch(arrayOf("application/pdf", "text/plain"))
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(if (documentFile == null) "Select File" else "Change File", fontSize = 13.sp)
                                    }

                                    OutlinedButton(
                                        onClick = { showUrlDialog = true },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Print Webpage", fontSize = 13.sp)
                                    }
                                }

                                if (isConvertingWeb) {
                                    Spacer(modifier = Modifier.height(12.dp))
                                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text("Formatting web page for printing...", fontSize = 13.sp)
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

                                    Spacer(modifier = Modifier.height(8.dp))

                                    // Page Range Selection
                                    Text("Pages to Print", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceEvenly
                                    ) {
                                        PageRangeMode.entries.forEach { mode ->
                                            FilterChip(
                                                selected = pageRangeMode == mode,
                                                onClick = { pageRangeMode = mode },
                                                label = { Text(mode.displayName, fontSize = 12.sp) },
                                                colors = chipColors
                                            )
                                        }
                                    }

                                    if (pageRangeMode == PageRangeMode.CUSTOM) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        OutlinedTextField(
                                            value = customRangeText,
                                            onValueChange = { customRangeText = it },
                                            label = { Text("Page numbers (e.g., 1-2, 4)") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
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

                                    // Main Print Document Action & Emergency Cancel Button
                                    val isConnected = connectionState is PrinterConnectionState.Connected
                                    val printCount = targetPageIndices.size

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
                                            Spacer(modifier = Modifier.height(12.dp))
                                            OutlinedButton(
                                                onClick = {
                                                    currentPrintJob?.cancel()
                                                    currentPrintJob = null
                                                    scope.launch {
                                                        usbPrinterManager.cancelJobAndReset()
                                                    }
                                                    isPrintingDocument = false
                                                    documentPrintProgress = null
                                                    documentPrintResult = "Print job cancelled."
                                                },
                                                colors = ButtonDefaults.outlinedButtonColors(
                                                    contentColor = MaterialTheme.colorScheme.error
                                                )
                                            ) {
                                                Text("Cancel Print")
                                            }
                                        }
                                    } else {
                                        Button(
                                            onClick = {
                                                val fileToPrint = documentFile ?: return@Button
                                                currentPrintJob = scope.launch {
                                                    isPrintingDocument = true
                                                    documentPrintResult = null

                                                    val result = printSelectedPages(
                                                        file = fileToPrint,
                                                        isPdf = isPdf,
                                                        settings = printSettings,
                                                        pageIndices = targetPageIndices,
                                                        onProgress = { current, total ->
                                                            documentPrintProgress = "Streaming page $current of $total to printer..."
                                                        }
                                                    )

                                                    isPrintingDocument = false
                                                    documentPrintProgress = null
                                                    currentPrintJob = null
                                                    documentPrintResult = if (result.isSuccess) {
                                                        "Document sent! Check printer output."
                                                    } else {
                                                        val err = result.exceptionOrNull()
                                                        if (err is java.util.concurrent.CancellationException) {
                                                            "Print job cancelled."
                                                        } else {
                                                            "Print failed: ${err?.message}"
                                                        }
                                                    }
                                                }
                                            },
                                            enabled = isConnected && printCount > 0,
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.primary
                                            )
                                        ) {
                                            val copyText = if (printSettings.copies > 1) " × ${printSettings.copies}" else ""
                                            val pagesLabel = when {
                                                !isConnected -> "Connect Printer to Print"
                                                printCount == 0 -> "No pages selected"
                                                printCount == 1 -> "Print Page (${targetPageIndices.first() + 1}$copyText)"
                                                else -> "Print Document ($printCount pages$copyText)"
                                            }
                                            Text(
                                                text = pagesLabel,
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        usbPrinterManager.register()
    }

    override fun onStop() {
        super.onStop()
        usbPrinterManager.unregister()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return

        // 1. Check for shared URL text from browsers
        if (intent.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!text.isNullOrBlank()) {
                val foundUrl = text.split("\\s+".toRegex()).firstOrNull {
                    it.startsWith("http://") || it.startsWith("https://")
                }
                if (foundUrl != null) {
                    incomingUrlState.value = foundUrl
                    return
                }
            }
        }

        // 2. Check for shared File URI
        extractUriFromIntent(intent)?.let {
            incomingUriState.value = it
        }
    }

    private fun extractUriFromIntent(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            }
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
    }

    private suspend fun printSelectedPages(
        file: File,
        isPdf: Boolean,
        settings: PrintSettings,
        pageIndices: List<Int>,
        onProgress: (current: Int, total: Int) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val header = PclDriver.generateJobHeader(settings)
            val headerResult = usbPrinterManager.sendData(header)
            if (headerResult.isFailure) return@withContext headerResult

            if (isPdf) {
                for ((stepIndex, pageIndex) in pageIndices.withIndex()) {
                    onProgress(stepIndex + 1, pageIndices.size)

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
                val allPages = DocumentRenderer.renderTextToPages(text, settings)
                for ((stepIndex, pageIndex) in pageIndices.withIndex()) {
                    val bitmap = allPages.getOrNull(pageIndex) ?: continue
                    onProgress(stepIndex + 1, pageIndices.size)

                    val monoPage = MonochromeConverter.toMonochrome1Bit(bitmap)
                    val rasterData = PclDriver.generatePageRaster(monoPage)

                    val pageResult = usbPrinterManager.sendData(rasterData)
                    if (pageResult.isFailure) return@withContext pageResult
                }
            }

            val footer = PclDriver.generateJobFooter()
            usbPrinterManager.sendData(footer)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parsePageRange(rangeStr: String, maxPages: Int): List<Int> {
        val result = mutableSetOf<Int>()
        val parts = rangeStr.split(",", " ")
        for (part in parts) {
            val trimmed = part.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.contains("-")) {
                val bounds = trimmed.split("-")
                if (bounds.size == 2) {
                    val start = bounds[0].trim().toIntOrNull()
                    val end = bounds[1].trim().toIntOrNull()
                    if (start != null && end != null) {
                        val s = maxOf(1, minOf(start, end))
                        val e = minOf(maxPages, maxOf(start, end))
                        for (p in s..e) {
                            result.add(p - 1)
                        }
                    }
                }
            } else {
                val page = trimmed.toIntOrNull()
                if (page != null && page in 1..maxPages) {
                    result.add(page - 1)
                }
            }
        }
        return result.sorted()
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
