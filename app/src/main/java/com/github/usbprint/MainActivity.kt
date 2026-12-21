package com.github.usbprint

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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.usbprint.model.*
import com.github.usbprint.pcl.PclDriver
import com.github.usbprint.renderer.DocumentRenderer
import com.github.usbprint.renderer.MonochromeConverter
import com.github.usbprint.renderer.WebPageConverter
import com.github.usbprint.usb.PrinterConnectionState
import com.github.usbprint.usb.UsbPrinterManager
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
                var showMoreOptions by remember { mutableStateOf(false) }
                var isPaperDropdownExpanded by remember { mutableStateOf(false) }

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

                fun clearCurrentDocument() {
                    documentFile = null
                    documentName = null
                    previewBitmap = null
                    currentPageIndex = 0
                    totalPages = 1
                    documentPrintResult = null
                    previewError = null
                }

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

                val filePickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri: Uri? ->
                    uri?.let { ingestUri(it) }
                }

                val sharedUri by incomingUriState
                LaunchedEffect(sharedUri) {
                    sharedUri?.let {
                        ingestUri(it)
                        incomingUriState.value = null
                    }
                }

                val sharedUrl by incomingUrlState
                LaunchedEffect(sharedUrl) {
                    sharedUrl?.let {
                        ingestUrl(it)
                        incomingUrlState.value = null
                    }
                }

                LaunchedEffect(connectionState) {
                    if (connectionState is PrinterConnectionState.Disconnected && isPrintingDocument) {
                        currentPrintJob?.cancel()
                        currentPrintJob = null
                        isPrintingDocument = false
                        documentPrintProgress = null
                        documentPrintResult = "Printer disconnected mid-job."
                    }
                }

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
                            .padding(horizontal = 16.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // App Title & Tagline
                        Text(
                            text = "USB Print",
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Direct USB printing for laser printers",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        // Compact Printer Status Header
                        CompactPrinterStatus(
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

                        Spacer(modifier = Modifier.height(16.dp))

                        // MAIN WORKSPACE
                        if (documentFile == null) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text("Select Content to Print", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(modifier = Modifier.height(16.dp))

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Button(
                                            onClick = { filePickerLauncher.launch(arrayOf("application/pdf", "text/plain")) },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("📁 Choose File", fontSize = 13.sp)
                                        }

                                        OutlinedButton(
                                            onClick = { showUrlDialog = true },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("🌐 Webpage", fontSize = 13.sp)
                                        }
                                    }

                                    if (isConvertingWeb) {
                                        Spacer(modifier = Modifier.height(14.dp))
                                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text("Formatting web page for printing...", fontSize = 13.sp)
                                    }
                                }
                            }
                        } else {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    // 1. Document Title Bar with Dismiss [✕]
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(text = if (isPdf) "📄" else "📝", fontSize = 16.sp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = documentName ?: "Document",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "✕",
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .clickable { clearCurrentDocument() }
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))

                                    // 2. LIVE PREVIEW (TOP & CENTER)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(290.dp)
                                            .background(Color(0xFFE2E2E2), RoundedCornerShape(10.dp))
                                            .padding(8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isRenderingPreview) {
                                            CircularProgressIndicator()
                                        } else if (previewBitmap != null) {
                                            Card(
                                                modifier = Modifier.fillMaxHeight(),
                                                shape = RoundedCornerShape(4.dp),
                                                border = BorderStroke(1.dp, Color(0xFFCCCCCC)),
                                                elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
                                            ) {
                                                Image(
                                                    bitmap = previewBitmap!!.asImageBitmap(),
                                                    contentDescription = "Page Preview",
                                                    modifier = Modifier
                                                        .fillMaxHeight()
                                                        .background(Color.White),
                                                    contentScale = ContentScale.Fit
                                                )
                                            }
                                        } else {
                                            Text(
                                                text = previewError ?: "Preview unavailable",
                                                fontSize = 13.sp,
                                                color = Color.DarkGray,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))

                                    // 3. Page Navigation Bar
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        OutlinedButton(
                                            onClick = { if (currentPageIndex > 0) currentPageIndex-- },
                                            enabled = currentPageIndex > 0 && !isPrintingDocument,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                        ) {
                                            Text("◀", fontSize = 12.sp)
                                        }

                                        Spacer(modifier = Modifier.width(14.dp))

                                        Text(
                                            text = "Page ${currentPageIndex + 1} of $totalPages",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium
                                        )

                                        Spacer(modifier = Modifier.width(14.dp))

                                        OutlinedButton(
                                            onClick = { if (currentPageIndex < totalPages - 1) currentPageIndex++ },
                                            enabled = currentPageIndex < totalPages - 1 && !isPrintingDocument,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                        ) {
                                            Text("▶", fontSize = 12.sp)
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))

                                    // 4. QUICK TOGGLES
                                    // Row 1: Orientation
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Orientation", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(76.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            PageOrientation.entries.forEach { orientation ->
                                                FilterChip(
                                                    selected = printSettings.orientation == orientation,
                                                    onClick = { printSettings = printSettings.copy(orientation = orientation) },
                                                    label = { Text(orientation.name.lowercase().replaceFirstChar { it.uppercase() }, fontSize = 11.sp) },
                                                    colors = chipColors
                                                )
                                            }
                                        }
                                    }

                                    // Row 2: Scaling
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Scaling", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(76.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            FilterChip(
                                                selected = printSettings.scalePolicy == ScalePolicy.FIT_PAGE,
                                                onClick = { printSettings = printSettings.copy(scalePolicy = ScalePolicy.FIT_PAGE) },
                                                label = { Text("Fit Page", fontSize = 11.sp) },
                                                colors = chipColors
                                            )
                                            FilterChip(
                                                selected = printSettings.scalePolicy == ScalePolicy.FILL_PAGE,
                                                onClick = { printSettings = printSettings.copy(scalePolicy = ScalePolicy.FILL_PAGE) },
                                                label = { Text("Fill Paper", fontSize = 11.sp) },
                                                colors = chipColors
                                            )
                                        }
                                    }

                                    // Row 3: Duplex Toggle with Progressive Disclosure
                                    val isDuplex = printSettings.duplex != DuplexMode.SIMPLEX

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Duplex", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(76.dp))
                                        Switch(
                                            checked = isDuplex,
                                            onCheckedChange = { checked ->
                                                printSettings = printSettings.copy(
                                                    duplex = if (checked) DuplexMode.DUPLEX_LONG_EDGE else DuplexMode.SIMPLEX
                                                )
                                            }
                                        )
                                    }

                                    AnimatedVisibility(visible = isDuplex) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("Binding", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(76.dp))
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                FilterChip(
                                                    selected = printSettings.duplex == DuplexMode.DUPLEX_LONG_EDGE,
                                                    onClick = { printSettings = printSettings.copy(duplex = DuplexMode.DUPLEX_LONG_EDGE) },
                                                    label = { Text("Long Edge", fontSize = 11.sp) },
                                                    colors = chipColors
                                                )
                                                FilterChip(
                                                    selected = printSettings.duplex == DuplexMode.DUPLEX_SHORT_EDGE,
                                                    onClick = { printSettings = printSettings.copy(duplex = DuplexMode.DUPLEX_SHORT_EDGE) },
                                                    label = { Text("Short Edge", fontSize = 11.sp) },
                                                    colors = chipColors
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(6.dp))

                                    // 5. COLLAPSIBLE ACCORDION: MORE OPTIONS
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { showMoreOptions = !showMoreOptions }
                                            .padding(vertical = 6.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (showMoreOptions) "▼ Less Options" else "▶ More Options (Paper, Page Range)",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }

                                    AnimatedVisibility(visible = showMoreOptions) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                                                .padding(10.dp)
                                        ) {
                                            // Paper Size Dropdown Menu
                                            Text("Paper Size", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            Spacer(modifier = Modifier.height(4.dp))

                                            Box(modifier = Modifier.fillMaxWidth()) {
                                                OutlinedCard(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable { isPaperDropdownExpanded = true },
                                                    shape = RoundedCornerShape(8.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = printSettings.paperSize.displayName,
                                                            fontSize = 13.sp,
                                                            fontWeight = FontWeight.Medium
                                                        )
                                                        Text(
                                                            text = if (isPaperDropdownExpanded) "▲" else "▼",
                                                            fontSize = 11.sp,
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                    }
                                                }

                                                DropdownMenu(
                                                    expanded = isPaperDropdownExpanded,
                                                    onDismissRequest = { isPaperDropdownExpanded = false },
                                                    modifier = Modifier.fillMaxWidth(0.85f)
                                                ) {
                                                    PaperSize.entries.forEach { size ->
                                                        DropdownMenuItem(
                                                            text = {
                                                                Text(
                                                                    text = size.displayName,
                                                                    fontSize = 13.sp,
                                                                    fontWeight = if (printSettings.paperSize == size) FontWeight.Bold else FontWeight.Normal,
                                                                    color = if (printSettings.paperSize == size) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                                                )
                                                            },
                                                            onClick = {
                                                                printSettings = printSettings.copy(paperSize = size)
                                                                isPaperDropdownExpanded = false
                                                            }
                                                        )
                                                    }
                                                }
                                            }

                                            Spacer(modifier = Modifier.height(10.dp))

                                            // Pages to Print
                                            Text("Pages to Print", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                PageRangeMode.entries.forEach { mode ->
                                                    FilterChip(
                                                        selected = pageRangeMode == mode,
                                                        onClick = { pageRangeMode = mode },
                                                        label = { Text(mode.displayName, fontSize = 11.sp) },
                                                        colors = chipColors
                                                    )
                                                }
                                            }

                                            if (pageRangeMode == PageRangeMode.CUSTOM) {
                                                Spacer(modifier = Modifier.height(4.dp))
                                                OutlinedTextField(
                                                    value = customRangeText,
                                                    onValueChange = { customRangeText = it },
                                                    label = { Text("e.g. 1-2, 4") },
                                                    singleLine = true,
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(14.dp))

                                    // 6. ACTION BAR: COPIES + PRINT BUTTON
                                    val isConnected = connectionState is PrinterConnectionState.Connected
                                    val printCount = targetPageIndices.size

                                    if (isPrintingDocument) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.padding(vertical = 4.dp)
                                        ) {
                                            CircularProgressIndicator(modifier = Modifier.size(32.dp))
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = documentPrintProgress ?: "Streaming to printer...",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Spacer(modifier = Modifier.height(8.dp))
                                            OutlinedButton(
                                                onClick = {
                                                    currentPrintJob?.cancel()
                                                    currentPrintJob = null
                                                    scope.launch { usbPrinterManager.cancelJobAndReset() }
                                                    isPrintingDocument = false
                                                    documentPrintProgress = null
                                                    documentPrintResult = "Print job cancelled."
                                                },
                                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                                            ) {
                                                Text("Cancel Print", fontSize = 12.sp)
                                            }
                                        }
                                    } else {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            // Copies Stepper
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp)).padding(horizontal = 4.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = "−",
                                                    fontSize = 18.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .clickable(enabled = printSettings.copies > 1) {
                                                            printSettings = printSettings.copy(copies = printSettings.copies - 1)
                                                        }
                                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                                )
                                                Text(
                                                    text = "${printSettings.copies}",
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 6.dp)
                                                )
                                                Text(
                                                    text = "+",
                                                    fontSize = 18.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .clickable(enabled = printSettings.copies < 99) {
                                                            printSettings = printSettings.copy(copies = printSettings.copies + 1)
                                                        }
                                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                                )
                                            }

                                            Spacer(modifier = Modifier.width(12.dp))

                                            // THE "PRINT" BUTTON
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
                                                                documentPrintProgress = "Streaming page $current of $total..."
                                                            }
                                                        )

                                                        isPrintingDocument = false
                                                        documentPrintProgress = null
                                                        currentPrintJob = null
                                                        documentPrintResult = if (result.isSuccess) {
                                                            "Done! Check printer output."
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
                                                modifier = Modifier.weight(1f).height(46.dp),
                                                shape = RoundedCornerShape(10.dp),
                                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                                            ) {
                                                val copyText = if (printSettings.copies > 1) " × ${printSettings.copies}" else ""
                                                val label = when {
                                                    !isConnected -> "Connect Printer"
                                                    printCount == 0 -> "No Pages"
                                                    printCount == 1 -> "PRINT$copyText"
                                                    else -> "PRINT ($printCount pgs$copyText)"
                                                }
                                                Text(
                                                    text = label,
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }

                                    documentPrintResult?.let { msg ->
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = msg,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (msg.contains("Done")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        // Subtle Version Watermark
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
fun CompactPrinterStatus(
    state: PrinterConnectionState,
    isPrintingTest: Boolean,
    testPrintResult: String?,
    onFindPrinterClick: () -> Unit,
    onRequestPermissionClick: () -> Unit,
    onPrintTestClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            when (state) {
                is PrinterConnectionState.Disconnected -> {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("🔴 Disconnected", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("Connect printer via USB cable", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(
                        onClick = onFindPrinterClick,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text("Find Printer", fontSize = 12.sp)
                    }
                }

                is PrinterConnectionState.DeviceDetected -> {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("🟡 Printer Detected", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(state.deviceName, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(
                        onClick = onRequestPermissionClick,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Permission", fontSize = 12.sp)
                    }
                }

                is PrinterConnectionState.PermissionRequested -> {
                    Text("⏳ Check Android permission prompt...", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }

                is PrinterConnectionState.PermissionDenied -> {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("⚠️ Permission Denied", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("USB access needed to print", fontSize = 11.sp)
                    }
                    Button(
                        onClick = onRequestPermissionClick,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Retry", fontSize = 12.sp)
                    }
                }

                is PrinterConnectionState.Connected -> {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("🟢 ${state.deviceName}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Text("Ready for print jobs", fontSize = 11.sp)
                    }

                    if (isPrintingTest) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    } else {
                        OutlinedButton(
                            onClick = onPrintTestClick,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("Test Print", fontSize = 12.sp)
                        }
                    }
                }

                is PrinterConnectionState.Error -> {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("❌ Error", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(state.message, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(
                        onClick = onFindPrinterClick,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Retry", fontSize = 12.sp)
                    }
                }
            }
        }

        testPrintResult?.let { msg ->
            Text(
                text = msg,
                fontSize = 11.sp,
                color = if (msg.contains("sent")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 14.dp, bottom = 8.dp)
            )
        }
    }
}
