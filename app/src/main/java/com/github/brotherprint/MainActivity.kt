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
import androidx.compose.foundation.BorderStroke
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
import com.github.brotherprint.renderer.DocumentRenderer
import com.github.brotherprint.usb.PrinterConnectionState
import com.github.brotherprint.usb.UsbPrinterManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

                var isPrinting by remember { mutableStateOf(false) }
                var printResult by remember { mutableStateOf<String?>(null) }

                // Document & Preview State
                var selectedUri by remember { mutableStateOf<Uri?>(null) }
                var documentName by remember { mutableStateOf<String?>(null) }
                var isPdf by remember { mutableStateOf(false) }
                var totalPages by remember { mutableIntStateOf(1) }
                var currentPageIndex by remember { mutableIntStateOf(0) }
                var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
                var isRenderingPreview by remember { mutableStateOf(false) }

                // Print Settings State
                var printSettings by remember { mutableStateOf(PrintSettings()) }

                // File Picker Launcher (PDF & Plain Text)
                val filePickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri: Uri? ->
                    uri?.let {
                        selectedUri = it
                        documentName = getFileName(context, it)
                        isPdf = documentName?.endsWith(".pdf", ignoreCase = true) == true ||
                                context.contentResolver.getType(it) == "application/pdf"
                        currentPageIndex = 0
                    }
                }

                // Re-render Preview whenever document or settings change
                LaunchedEffect(selectedUri, currentPageIndex, printSettings) {
                    val uri = selectedUri ?: return@LaunchedEffect
                    isRenderingPreview = true

                    withContext(Dispatchers.IO) {
                        try {
                            if (isPdf) {
                                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                                    totalPages = DocumentRenderer.getPdfPageCount(pfd)
                                    val safeIndex = currentPageIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                                    previewBitmap = DocumentRenderer.renderPdfPage(pfd, safeIndex, printSettings)
                                }
                            } else {
                                context.contentResolver.openInputStream(uri)?.use { stream ->
                                    val text = stream.bufferedReader().use { it.readText() }
                                    val pages = DocumentRenderer.renderTextToPages(text, printSettings)
                                    totalPages = pages.size
                                    val safeIndex = currentPageIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                                    previewBitmap = pages.getOrNull(safeIndex)
                                }
                            }
                        } catch (_: Exception) {
                            previewBitmap = null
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

                        // USB Hardware Status Card
                        UsbStatusCard(
                            state = connectionState,
                            isPrinting = isPrinting,
                            printResult = printResult,
                            onScanClick = { usbPrinterManager.scanForPrinter() },
                            onRequestPermissionClick = { usbPrinterManager.requestPermission() },
                            onPrintTestClick = {
                                scope.launch {
                                    isPrinting = true
                                    printResult = null
                                    val result = usbPrinterManager.printTestPage()
                                    isPrinting = false
                                    printResult = if (result.isSuccess) {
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
                                    Text(if (selectedUri == null) "Select Document (PDF or TXT)" else "Change Document")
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

                                if (selectedUri != null) {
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
                                                label = { Text(orientation.name.lowercase().replaceFirstChar { it.uppercase() }, fontSize = 12.sp) }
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
                                            label = { Text("Fit Page", fontSize = 12.sp) }
                                        )
                                        FilterChip(
                                            selected = printSettings.scalePolicy == ScalePolicy.FILL_PAGE,
                                            onClick = { printSettings = printSettings.copy(scalePolicy = ScalePolicy.FILL_PAGE) },
                                            label = { Text("Fill Paper", fontSize = 12.sp) }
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
                                                label = { Text(size.name, fontSize = 12.sp) }
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(16.dp))

                                    // Live Document Preview
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(320.dp)
                                            .background(Color(0xFFEEEEEE), RoundedCornerShape(8.dp))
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
                                            Text("Preview unavailable", fontSize = 14.sp, color = Color.Gray)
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
                                            enabled = currentPageIndex > 0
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
                                            enabled = currentPageIndex < totalPages - 1
                                        ) {
                                            Text("▶")
                                        }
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
    isPrinting: Boolean,
    printResult: String?,
    onScanClick: () -> Unit,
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
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when (state) {
                is PrinterConnectionState.Disconnected -> {
                    Text("🔴 Disconnected", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Connect your Brother HL-5340D via USB OTG.", fontSize = 13.sp, textAlign = TextAlign.Center)
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = onScanClick) { Text("Scan") }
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

                    if (isPrinting) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    } else {
                        OutlinedButton(onClick = onPrintTestClick) {
                            Text("Print Test Page")
                        }
                    }

                    printResult?.let { msg ->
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
                    Button(onClick = onScanClick) { Text("Retry") }
                }
            }
        }
    }
}
