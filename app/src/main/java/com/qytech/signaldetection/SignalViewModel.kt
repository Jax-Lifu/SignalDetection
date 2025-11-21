package com.qytech.signaldetection

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qytech.signaldetection.model.Carrier
import com.qytech.signaldetection.parser.SignalParser
import com.qytech.signaldetection.serial.UsbEvent
import com.qytech.signaldetection.serial.UsbSerialManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// ================== Data Models ==================

data class SignalBarData(
    val type: String,
    val dbValue: Int,
    val heightPercent: Float,
    val label: String = ""
)

// 临时采样对象
data class SignalSample(
    val db: Int,
    val cellId: String
)

data class BestSignalCardData(
    val carrier: Carrier,
    val name: String,          // "广电"
    val indicatorColor: Color,

    // 4G 数据
    val strength4G: String = "NAN",
    val station4G: String = "--",

    // 5G 数据
    val strength5G: String = "NAN",
    val station5G: String = "--"
)

// ================== ViewModel ==================

class SignalDetectionViewModel : ViewModel() {

    // ================== UI State ==================

    private val _selectedCarrier = MutableStateFlow(Carrier.Telecom)
    val selectedCarrier: StateFlow<Carrier> = _selectedCarrier.asStateFlow()

    private val _chartData = MutableStateFlow<List<SignalBarData>>(emptyList())
    val chartData: StateFlow<List<SignalBarData>> = _chartData.asStateFlow()

    private val _usbStatus = MutableStateFlow("等待连接设备...")
    val usbStatus: StateFlow<String> = _usbStatus.asStateFlow()

    private val _isDetectingFlow = MutableStateFlow(false)
    val isDetectingFlow: StateFlow<Boolean> = _isDetectingFlow.asStateFlow()

    private val _bestSignalCards = MutableStateFlow(createInitialCards())
    val bestSignalCards: StateFlow<List<BestSignalCardData>> = _bestSignalCards.asStateFlow()

    private val _targetSampleCount = MutableStateFlow(3)
    val targetSampleCount: StateFlow<Int> = _targetSampleCount.asStateFlow()

    // ================== Internal Logic ==================

    private var usbSerialManager: UsbSerialManager? = null

    private var isUsbConnected = false

    // 采样缓存
    private val sampleBuffer = mutableMapOf<String, MutableList<SignalSample>>()
    private val moduleSampleCounts = mutableMapOf<String, Int>()

    // 最终结果缓存
    private val finalResultCache = mutableMapOf<String, Int>()

    init {
        _chartData.value = getEmptyChartData()
    }

    fun initUsb(context: Context) {
        if (usbSerialManager != null) return
        usbSerialManager = UsbSerialManager(context)

        viewModelScope.launch {
            usbSerialManager?.events?.collect { event ->
                when (event) {
                    is UsbEvent.Data -> handleSerialData(event.text)
                    is UsbEvent.Status -> {
                        _usbStatus.value = event.msg
                        // ★ 简单的状态判断：根据日志内容判断连接状态
                        if (event.msg.contains("已连接")) {
                            isUsbConnected = true
                        }
                    }

                    is UsbEvent.Error -> {
                        _usbStatus.value = "Error: ${event.msg}"
                        isUsbConnected = false
                        // 如果检测中途出错(如拔线)，强制停止检测状态
                        if (_isDetectingFlow.value) {
                            stopReadingInternal(calculateResult = false)
                        }
                    }
                }
            }
        }
        usbSerialManager?.connect()
    }

    /**
     * ★ 设置采样次数
     */
    fun setTargetSampleCount(count: Int) {
        if (!_isDetectingFlow.value) {
            _targetSampleCount.value = count
        }
    }

    fun startReading() {
        if (!isUsbConnected) {
            _usbStatus.value = "失败: USB未连接，请检查设备"
            // 尝试重新连接
            usbSerialManager?.connect()
            return
        }

        _isDetectingFlow.value = true
        sampleBuffer.clear()
        moduleSampleCounts.clear()
        finalResultCache.clear()

        val target = _targetSampleCount.value
        _usbStatus.value = "开始采样 (目标: $target 次)..."

        // 重置卡片显示
        _bestSignalCards.update { list ->
            list.map {
                it.copy(
                    strength4G = "...", station4G = "...",
                    strength5G = "...", station5G = "..."
                )
            }
        }
        // 重置图表
        _chartData.value = getEmptyChartData()

        usbSerialManager?.startReading()
    }

    /**
     * 用户点击停止或自动停止
     */
    fun stopReading() {
        stopReadingInternal(calculateResult = true)
    }

    /**
     * 内部停止逻辑
     * @param calculateResult 是否计算最终结果(出错时不计算)
     */
    private fun stopReadingInternal(calculateResult: Boolean) {
        if (!_isDetectingFlow.value) return

        _isDetectingFlow.value = false
        usbSerialManager?.stopReading()

        if (calculateResult) {
            _usbStatus.value = "检测完成"
            calculateFinalResults()
        } else {
            _usbStatus.value = "检测已中断"
        }
    }

    private fun handleSerialData(rawText: String) {
        if (!_isDetectingFlow.value) return

        val modulePrefix = extractModulePrefix(rawText)
        val signal = SignalParser.parse(rawText) ?: return

        // 1. 存入缓存
        val dataKey = "${signal.carrier.name}_${signal.rat}"
        val sample = SignalSample(signal.signalStrength, signal.cellId)
        sampleBuffer.getOrPut(dataKey) { mutableListOf() }.add(sample)

        // 2. 计数
        if (modulePrefix != null) {
            val count = moduleSampleCounts.getOrDefault(modulePrefix, 0) + 1
            moduleSampleCounts[modulePrefix] = count

            val target = _targetSampleCount.value
            _usbStatus.value = "采样 $modulePrefix: $count/$target"
        }

        checkAutoStop()
    }

    private fun checkAutoStop() {
        if (moduleSampleCounts.isEmpty()) return

        val target = _targetSampleCount.value
        // 检查所有活跃模块是否都达标
        val allFinished = moduleSampleCounts.values.all { it >= target }

        if (allFinished) {
            stopReading()
        }
    }

    private fun calculateFinalResults() {
        val carriers = listOf(Carrier.Broadnet, Carrier.Mobile, Carrier.Unicom, Carrier.Telecom)
        val rats = listOf("4G", "5G")

        _bestSignalCards.update { currentList ->
            currentList.map { card ->
                val key4G = "${card.carrier.name}_4G"
                val key5G = "${card.carrier.name}_5G"

                val result4G = computeFinalSample(sampleBuffer[key4G])
                val result5G = computeFinalSample(sampleBuffer[key5G])

                if (result4G != null) finalResultCache[key4G] = result4G.first
                if (result5G != null) finalResultCache[key5G] = result5G.first

                card.copy(
                    strength4G = if (result4G != null) "${result4G.first} dB" else "NAN",
                    station4G = result4G?.second ?: "--",
                    strength5G = if (result5G != null) "${result5G.first} dB" else "NAN",
                    station5G = result5G?.second ?: "--"
                )
            }
        }

        // 刷新图表回显
        updateChartWithFinalResults(_selectedCarrier.value)
    }

    private fun computeFinalSample(samples: List<SignalSample>?): Pair<Int, String>? {
        if (samples.isNullOrEmpty()) return null

        // 1. 平均强度 (掐头去尾)
        val strengths = samples.map { it.db }
        val avgStrength = if (strengths.size <= 2) {
            strengths.average().toInt()
        } else {
            val sorted = strengths.sorted()
            val trimmed = sorted.subList(1, sorted.size - 1)
            trimmed.average().toInt()
        }

        // 2. 基站ID (取众数)
        val finalCellId = samples.map { it.cellId }
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key ?: samples.last().cellId

        return Pair(avgStrength, finalCellId)
    }

    private fun updateChartWithFinalResults(carrier: Carrier) {
        val val4G = finalResultCache["${carrier.name}_4G"]
        val val5G = finalResultCache["${carrier.name}_5G"]

        val types = listOf("5G", "4G", "3G", "2G")
        val newBarData = types.map { type ->
            val db = when (type) {
                "5G" -> val5G ?: -140
                "4G" -> val4G ?: -140
                else -> -140
            }

            val isNan = db == -140

            SignalBarData(
                type = type,
                dbValue = db,
                heightPercent = if (isNan) 0.05f else calculateHeight(db),
                label = if (isNan) "NAN" else "$db"
            )
        }
        _chartData.value = newBarData
    }

    fun selectCarrier(carrier: Carrier) {
        _selectedCarrier.update { carrier }

        if (!_isDetectingFlow.value) {
            updateChartWithFinalResults(carrier)
        } else {
            _chartData.value = getEmptyChartData()
        }
    }

    private fun getEmptyChartData(): List<SignalBarData> {
        val types = listOf("5G", "4G", "3G", "2G")
        return types.map { SignalBarData(it, 0, 0.0f, "NAN") }
    }

    private fun calculateHeight(rsrp: Int): Float {
        val min = -130f
        val max = -60f
        val pct = (rsrp - min) / (max - min)
        return pct.coerceIn(0.1f, 1.0f)
    }

    private fun extractModulePrefix(text: String): String? {
        val regex = Regex("""^(D[0-9]):""")
        return regex.find(text)?.groupValues?.get(1)
    }

    private fun createInitialCards(): List<BestSignalCardData> {
        val colors = mapOf(
            Carrier.Broadnet to Color(0xFF2196F3),
            Carrier.Mobile to Color(0xFF00E676),
            Carrier.Unicom to Color(0xFFFFC107),
            Carrier.Telecom to Color(0xFF00B0FF)
        )
        return listOf(Carrier.Broadnet, Carrier.Mobile, Carrier.Unicom, Carrier.Telecom).map {
            BestSignalCardData(
                carrier = it,
                name = it.label,
                indicatorColor = colors[it] ?: Color.Gray
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        usbSerialManager?.disconnect()
    }
}