package com.github.brotherprint

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.brotherprint.usb.PrinterConnectionState
import com.github.brotherprint.usb.UsbPrinterManager
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var usbPrinterManager: UsbPrinterManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usbPrinterManager = UsbPrinterManager(this)

        setContent {
            MaterialTheme {
                val connectionState by usbPrinterManager.connectionState.collectAsState()
                val scope = rememberCoroutineScope()
                var isPrinting by remember { mutableStateOf(false) }
                var printResult by remember { mutableStateOf<String?>(null) }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        PrinterStatusScreen(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp),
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
                                        "Page sent! Check printer output."
                                    } else {
                                        "Print failed: ${result.exceptionOrNull()?.message}"
                                    }
                                }
                            }
                        )

                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 16.dp)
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
}

@Composable
fun PrinterStatusScreen(
    modifier: Modifier = Modifier,
    state: PrinterConnectionState,
    isPrinting: Boolean,
    printResult: String?,
    onScanClick: () -> Unit,
    onRequestPermissionClick: () -> Unit,
    onPrintTestClick: () -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "BrotherPrint",
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )

        Spacer(modifier = Modifier.height(24.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (state) {
                    is PrinterConnectionState.Disconnected -> {
                        Text(
                            text = "🔴 Disconnected",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Connect your Brother HL-5340D to your phone using a USB OTG cable.",
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = onScanClick) {
                            Text("Scan for Printer")
                        }
                    }

                    is PrinterConnectionState.DeviceDetected -> {
                        Text(
                            text = "🟡 Printer Detected",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Found: ${state.deviceName}\nPermission required to communicate.",
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = onRequestPermissionClick) {
                            Text("Grant USB Permission")
                        }
                    }

                    is PrinterConnectionState.PermissionRequested -> {
                        Text(
                            text = "⏳ Requesting Permission...",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Please tap 'OK' on the Android system dialog.",
                            textAlign = TextAlign.Center
                        )
                    }

                    is PrinterConnectionState.PermissionDenied -> {
                        Text(
                            text = "⚠️ Permission Denied",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "USB access is required to send print jobs.",
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = onRequestPermissionClick) {
                            Text("Retry Permission")
                        }
                    }

                    is PrinterConnectionState.Connected -> {
                        Text(
                            text = "🟢 Connected & Ready",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "${state.deviceName}\nBulk-OUT endpoint active.",
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        if (isPrinting) {
                            CircularProgressIndicator(modifier = Modifier.size(36.dp))
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Streaming PCL data to printer...",
                                fontSize = 14.sp
                            )
                        } else {
                            Button(
                                onClick = onPrintTestClick,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary
                                )
                            ) {
                                Text("Print Test Page")
                            }
                        }

                        printResult?.let { msg ->
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = msg,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (msg.startsWith("Page sent")) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    is PrinterConnectionState.Error -> {
                        Text(
                            text = "❌ Connection Error",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = state.message,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = onScanClick) {
                            Text("Retry")
                        }
                    }
                }
            }
        }
    }
}
