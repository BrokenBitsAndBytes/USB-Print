package com.github.brotherprint.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.CancellationException

sealed class PrinterConnectionState {
    object Disconnected : PrinterConnectionState()
    data class DeviceDetected(val deviceName: String) : PrinterConnectionState()
    object PermissionRequested : PrinterConnectionState()
    object PermissionDenied : PrinterConnectionState()
    data class Connected(
        val deviceName: String,
        val endpointOut: UsbEndpoint,
        val endpointIn: UsbEndpoint?
    ) : PrinterConnectionState()
    data class Error(val message: String) : PrinterConnectionState()
}

class UsbPrinterManager(private val context: Context) {

    companion object {
        private const val ACTION_USB_PERMISSION = "com.github.brotherprint.USB_PERMISSION"
        const val BROTHER_VENDOR_ID = 0x04F9 // 1273 in decimal
    }

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager

    private val _connectionState = MutableStateFlow<PrinterConnectionState>(PrinterConnectionState.Disconnected)
    val connectionState: StateFlow<PrinterConnectionState> = _connectionState.asStateFlow()

    private var currentConnection: UsbDeviceConnection? = null
    private var claimedInterface: UsbInterface? = null
    private var currentEndpointOut: UsbEndpoint? = null

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_USB_PERMISSION -> {
                    synchronized(this) {
                        val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                        }

                        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        if (granted && device != null) {
                            connectDevice(device)
                        } else {
                            _connectionState.value = PrinterConnectionState.PermissionDenied
                        }
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    scanForPrinter()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    disconnect()
                }
            }
        }
    }

    fun register() {
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(
            context,
            usbReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        scanForPrinter()
    }

    fun unregister() {
        try {
            context.unregisterReceiver(usbReceiver)
        } catch (_: IllegalArgumentException) {
            // Receiver not registered
        }
        disconnect()
    }

    fun scanForPrinter() {
        val deviceList = usbManager.deviceList
        val printer = deviceList.values.firstOrNull { isSupportedPrinter(it) }

        if (printer != null) {
            val name = printer.productName ?: "Brother Printer (${printer.deviceId})"
            if (usbManager.hasPermission(printer)) {
                connectDevice(printer)
            } else {
                _connectionState.value = PrinterConnectionState.DeviceDetected(name)
                requestPermission(printer)
            }
        } else {
            _connectionState.value = PrinterConnectionState.Disconnected
        }
    }

    fun requestPermission(device: UsbDevice? = null) {
        val target = device ?: usbManager.deviceList.values.firstOrNull { isSupportedPrinter(it) }
        if (target == null) {
            _connectionState.value = PrinterConnectionState.Disconnected
            return
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE
        } else {
            0
        }
        val permissionIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(ACTION_USB_PERMISSION),
            flags
        )

        _connectionState.value = PrinterConnectionState.PermissionRequested
        usbManager.requestPermission(target, permissionIntent)
    }

    private fun connectDevice(device: UsbDevice) {
        val printerInterface = findPrinterInterface(device)
        if (printerInterface == null) {
            _connectionState.value = PrinterConnectionState.Error("No valid printer interface found.")
            return
        }

        var endpointOut: UsbEndpoint? = null
        var endpointIn: UsbEndpoint? = null

        for (i in 0 until printerInterface.endpointCount) {
            val endpoint = printerInterface.getEndpoint(i)
            if (endpoint.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (endpoint.direction == UsbConstants.USB_DIR_OUT) {
                    endpointOut = endpoint
                } else if (endpoint.direction == UsbConstants.USB_DIR_IN) {
                    endpointIn = endpoint
                }
            }
        }

        if (endpointOut == null) {
            _connectionState.value = PrinterConnectionState.Error("Bulk-OUT endpoint missing on printer.")
            return
        }

        val connection = usbManager.openDevice(device)
        if (connection == null) {
            _connectionState.value = PrinterConnectionState.Error("Failed to open USB device connection.")
            return
        }

        if (!connection.claimInterface(printerInterface, true)) {
            connection.close()
            _connectionState.value = PrinterConnectionState.Error("Could not claim USB printer interface.")
            return
        }

        currentConnection = connection
        claimedInterface = printerInterface
        currentEndpointOut = endpointOut

        val displayName = device.productName ?: "Brother HL-5340D"
        _connectionState.value = PrinterConnectionState.Connected(
            deviceName = displayName,
            endpointOut = endpointOut,
            endpointIn = endpointIn
        )
    }

    suspend fun sendData(data: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        val connection = currentConnection
        val endpoint = currentEndpointOut

        if (connection == null || endpoint == null) {
            return@withContext Result.failure(IllegalStateException("Printer is disconnected."))
        }

        var offset = 0
        val chunkSize = 4096

        while (offset < data.size) {
            // Check for coroutine cancellation mid-stream
            if (!currentCoroutineContext().isActive) {
                return@withContext Result.failure(CancellationException("Print job cancelled."))
            }

            val length = minOf(chunkSize, data.size - offset)
            val buffer = ByteArray(length)
            System.arraycopy(data, offset, buffer, 0, length)

            val bytesTransferred = connection.bulkTransfer(endpoint, buffer, length, 5000)
            if (bytesTransferred < 0) {
                return@withContext Result.failure(IOException("USB transfer interrupted. Check cable connection."))
            }
            offset += bytesTransferred
        }

        Result.success(Unit)
    }

    suspend fun cancelJobAndReset(): Result<Unit> = withContext(Dispatchers.IO) {
        // Send PCL reset <ESC>E and Universal Exit Language sequence to flush the laser engine
        val resetSequence = "\u001BE\u001B%-12345X".toByteArray(Charsets.US_ASCII)
        sendData(resetSequence)
    }

    suspend fun printTestPage(): Result<Unit> {
        val pjlHeader = "\u001B%-12345X@PJL\r\n@PJL ENTER LANGUAGE = PCL\r\n"
        val pclBody = buildString {
            append("\u001BE")                      // PCL Reset
            append("\u001B&l0O")                   // Portrait orientation
            append("\u001B&l1X")                   // 1 Copy
            append("\u001B(s0p12h0s0b4099T")        // Standard Courier font
            append("\r\n\r\n")
            append("========================================\r\n")
            append("    BrotherPrint - Android OTG Test     \r\n")
            append("========================================\r\n\r\n")
            append("Printer: Brother HL-5340D\r\n")
            append("Connection: USB Host OTG (Bulk-OUT)\r\n")
            append("Protocol: PCL 5e / PJL\r\n")
            append("Status: Communication Successful!\r\n\r\n")
            append("If you are reading this page, direct\r\n")
            append("printing from your Android phone to the\r\n")
            append("HL-5340D laser printer is fully working.\r\n\r\n")
            append("========================================\r\n")
            append("\u000C")                      // Form feed (Eject page)
            append("\u001BE")                      // PCL Reset
        }
        val pjlFooter = "\u001B%-12345X"

        val fullJob = (pjlHeader + pclBody + pjlFooter).toByteArray(Charsets.US_ASCII)
        return sendData(fullJob)
    }

    private fun disconnect() {
        try {
            claimedInterface?.let { currentConnection?.releaseInterface(it) }
            currentConnection?.close()
        } catch (_: Exception) {
            // Cleanup error
        } finally {
            currentConnection = null
            claimedInterface = null
            currentEndpointOut = null
            _connectionState.value = PrinterConnectionState.Disconnected
        }
    }

    private fun isSupportedPrinter(device: UsbDevice): Boolean {
        if (device.vendorId == BROTHER_VENDOR_ID) return true

        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_PRINTER) {
                return true
            }
        }
        return false
    }

    private fun findPrinterInterface(device: UsbDevice): UsbInterface? {
        for (i in 0 until device.interfaceCount) {
            val usbInterface = device.getInterface(i)
            if (usbInterface.interfaceClass == UsbConstants.USB_CLASS_PRINTER) {
                return usbInterface
            }
        }
        return if (device.interfaceCount > 0) device.getInterface(0) else null
    }
}
