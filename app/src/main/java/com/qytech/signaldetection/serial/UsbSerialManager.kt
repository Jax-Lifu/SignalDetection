package com.qytech.signaldetection.serial

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import timber.log.Timber
import java.io.IOException

sealed class UsbEvent {
    data class Data(val text: String) : UsbEvent()
    data class Status(val msg: String) : UsbEvent()
    data class Error(val msg: String) : UsbEvent()
}

class UsbSerialManager(private val context: Context) {

    companion object {
        private const val ACTION_USB_PERMISSION = "com.qytech.signaldetection.USB_PERMISSION"
        private const val BAUD_RATE = 115200
        private const val READ_WAIT_MILLIS = 200
        private const val LOOP_DELAY_MILLIS = 500L
        private const val READ_BUFFER_SIZE = 1024
        private const val MAX_STRING_BUFFER_SIZE = 1024 * 10
        private const val READ_INACTIVITY_TIMEOUT_MILLIS = 10000L // 10秒超时
    }

    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private var usbSerialPort: UsbSerialPort? = null

    private var readJob: Job? = null

    private val _events = MutableSharedFlow<UsbEvent>(replay = 1)
    val events: SharedFlow<UsbEvent> = _events.asSharedFlow()

    private var permissionReceiver: BroadcastReceiver? = null

    fun connect() {
        scope.launch {
            val driver = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager).firstOrNull()
            if (driver == null) {
                _events.emit(UsbEvent.Error("未发现 USB 设备"))
                return@launch
            }

            val device = driver.device
            if (usbManager.hasPermission(device)) {
                openPort(driver)
            } else {
                _events.emit(UsbEvent.Status("请求权限中..."))
                requestPermission(device, driver, scope)
            }
        }
    }

    fun startReading() {
        if (usbSerialPort == null) {
            scope.launch { _events.emit(UsbEvent.Error("设备未连接")) }
            return
        }
        if (readJob?.isActive == true) return

        readJob = scope.launch(Dispatchers.IO) {
            _events.emit(UsbEvent.Status("开始读取数据..."))

            val buffer = ByteArray(READ_BUFFER_SIZE)
            val stringBuilder = StringBuilder()
            var lastDataReceivedTime = System.currentTimeMillis()

            while (isActive) {
                try {
                    val port = usbSerialPort ?: break
                    val len = port.read(buffer, READ_WAIT_MILLIS)

                    if (len > 0) {
                        lastDataReceivedTime = System.currentTimeMillis() // 收到数据，重置计时器
                        stringBuilder.append(String(buffer, 0, len))

                        stringBuilder.drainLines { line ->
                            _events.emit(UsbEvent.Data(line))
                        }

                        if (stringBuilder.length > MAX_STRING_BUFFER_SIZE) {
                            stringBuilder.clear()
                        }
                    }

                    // 检查是否超时
                    if (System.currentTimeMillis() - lastDataReceivedTime > READ_INACTIVITY_TIMEOUT_MILLIS) {
                        Timber.w("读取数据超时")
                        _events.emit(UsbEvent.Error("读取数据超时"))
                        break // 退出循环
                    }
                } catch (e: IOException) {
                    Timber.e(e, "读取异常")
                    _events.emit(UsbEvent.Error("读取中断: ${e.message}"))
                    break
                }

                delay(LOOP_DELAY_MILLIS)
            }
        }
    }

    fun stopReading() {
        if (readJob?.isActive == true) {
            readJob?.cancel()
            Timber.d("停止读取")
        }
        readJob = null
    }

    fun disconnect() {
        stopReading()
        try {
            usbSerialPort?.close()
        } catch (e: Exception) {
            Timber.e(e)
        }
        usbSerialPort = null

        permissionReceiver?.let {
            try {
                context.unregisterReceiver(it)
            } catch (_: Exception) { }
        }
        permissionReceiver = null
    }

    private suspend fun openPort(driver: UsbSerialDriver) {
        try {
            val connection = usbManager.openDevice(driver.device) ?: run {
                _events.emit(UsbEvent.Error("连接失败: openDevice 返回 null"))
                return
            }

            val port = driver.ports[0]
            port.open(connection)
            port.setParameters(BAUD_RATE, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)

            usbSerialPort = port
            _events.emit(UsbEvent.Status("设备已连接: ${driver.device.productName}"))
        } catch (e: Exception) {
            Timber.e(e)
            _events.emit(UsbEvent.Error("打开端口失败: ${e.message}"))
        }
    }

    private fun requestPermission(
        device: UsbDevice,
        driver: UsbSerialDriver,
        scope: CoroutineScope
    ) {
        permissionReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action == ACTION_USB_PERMISSION) {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted) {
                        scope.launch { openPort(driver) }
                    } else {
                        scope.launch { _events.emit(UsbEvent.Error("用户拒绝权限")) }
                    }
                }
            }
        }

        ContextCompat.registerReceiver(
            context,
            permissionReceiver,
            IntentFilter(ACTION_USB_PERMISSION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val intent = Intent(ACTION_USB_PERMISSION).apply { setPackage(context.packageName) }
        val pendingIntent = PendingIntent.getBroadcast(context, 0, intent, flags)

        usbManager.requestPermission(device, pendingIntent)
    }

    private suspend fun StringBuilder.drainLines(action: suspend (String) -> Unit) {
        while (true) {
            val index = this.indexOf("\n")
            if (index < 0) break

            val fullLine = this.substring(0, index).trim()
            this.delete(0, index + 1) // 删除包括 \n 在内的部分

            if (fullLine.isNotEmpty()) {
                action(fullLine)
            }
        }
    }
}
