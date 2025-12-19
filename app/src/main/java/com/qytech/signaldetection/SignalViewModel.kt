package com.qytech.signaldetection

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qytech.signaldetection.gnss.GnssHelper
import com.qytech.signaldetection.gnss.GnssInfo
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
    val slotId: String, // e.g. "D0"
    var carrier: Carrier?, // Null if no signal/card
    val name: String,          // "卡槽 1" or "卡槽 1 (移动)"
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

    private val _selectedSlotId = MutableStateFlow<String?>("D0") // Default to first slot
    val selectedSlotId: StateFlow<String?> = _selectedSlotId.asStateFlow()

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

    // 采样缓存 Map<"D0_4G", List<SignalSample>>
    private val sampleBuffer = mutableMapOf<String, MutableList<SignalSample>>()
    private val moduleSampleCounts = mutableMapOf<String, Int>()

    // 最终结果缓存 Map<"D0_4G", Int>
    private val finalResultCache = mutableMapOf<String, Int>()

    private val _gnssInfo = MutableStateFlow(GnssInfo())
    val gnssInfo: StateFlow<GnssInfo> = _gnssInfo.asStateFlow()
    private val _showGnssResult = MutableStateFlow(false)
    val showGnssResult: StateFlow<Boolean> = _showGnssResult.asStateFlow()
    private var gnssHelper: GnssHelper? = null

    init {
        _chartData.value = getEmptyChartData()
    }
    fun initGnss(context: Context) {
        if (gnssHelper != null) return
        gnssHelper = GnssHelper(context) { info ->
            _gnssInfo.value = info
        }
        gnssHelper?.startListening()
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
                        if (event.msg.contains("已连接")) {
                            isUsbConnected = true
                        }
                    }

                    is UsbEvent.Error -> {
                        // 如果是超时，则视为正常结束，并计算结果
                        if (event.msg == "读取数据超时") {
                            _usbStatus.value = "检测超时"
                            if (_isDetectingFlow.value) {
                                stopReadingInternal(calculateResult = true)
                            }
                        } else {
                            _usbStatus.value = "错误: ${event.msg}"
                            isUsbConnected = false
                            if (_isDetectingFlow.value) {
                                stopReadingInternal(calculateResult = false)
                            }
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
            usbSerialManager?.connect()
            return
        }
        _showGnssResult.value = false

        _isDetectingFlow.value = true
        sampleBuffer.clear()
        moduleSampleCounts.clear()
        finalResultCache.clear()

        val target = _targetSampleCount.value
        _usbStatus.value = "开始采样 (目标: $target 次)..."

        // 重置卡片显示为初始状态
        _bestSignalCards.value = createInitialCards()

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
            _showGnssResult.value = true
        } else {
            _usbStatus.value = "检测已中断"
        }
    }

    private fun handleSerialData(rawText: String) {
        if (!_isDetectingFlow.value) return

        val modulePrefix = extractModulePrefix(rawText) ?: return
        val signal = SignalParser.parse(rawText) ?: return

        // 更新卡槽对应的运营商和名称
        _bestSignalCards.update { cards ->
            cards.map { card ->
                if (card.slotId == modulePrefix && card.carrier == null) {
                    val slotNumber = card.slotId.last().digitToInt() + 1
                    card.copy(
                        carrier = signal.carrier,
                        name = "卡槽 $slotNumber (${signal.carrier.label})"
                    )
                } else {
                    card
                }
            }
        }

        // 1. 存入缓存
        val dataKey = "${modulePrefix}_${signal.rat}"
        val sample = SignalSample(signal.signalStrength, signal.cellId)
        sampleBuffer.getOrPut(dataKey) { mutableListOf() }.add(sample)

        // 2. 计数
        val count = moduleSampleCounts.getOrDefault(modulePrefix, 0) + 1
        moduleSampleCounts[modulePrefix] = count

        val target = _targetSampleCount.value
        val carrierName = signal.carrier.label
        _usbStatus.value = "采样 $modulePrefix($carrierName): $count/$target"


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
        _bestSignalCards.update { currentList ->
            currentList.map { card ->
                val slotId = card.slotId
                val key4G = "${slotId}_4G"
                val key5G = "${slotId}_5G"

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
        updateChartWithFinalResults(_selectedSlotId.value)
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

    private fun updateChartWithFinalResults(slotId: String?) {
        if (slotId == null) {
            _chartData.value = getEmptyChartData()
            return
        }
        val val4G = finalResultCache["${slotId}_4G"]
        val val5G = finalResultCache["${slotId}_5G"]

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

    fun selectSlot(slotId: String) {
        _selectedSlotId.update { slotId }

        if (!_isDetectingFlow.value) {
            updateChartWithFinalResults(slotId)
        } else {
            // 在检测期间，不切换图表，或者显示空图表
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
        val regex = Regex("""^([A-Z][0-9]):""") // D0: -> D0
        return regex.find(text)?.groupValues?.get(1)
    }

    private fun createInitialCards(): List<BestSignalCardData> {
        val colors = listOf(
            Color(0xFF2196F3),
            Color(0xFF00E676),
            Color(0xFFFFC107),
            Color(0xFF00B0FF)
        )
        return (0..3).map { index ->
            BestSignalCardData(
                slotId = "D$index",
                carrier = null,
                name = "卡槽 ${index + 1}",
                indicatorColor = colors[index]
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        usbSerialManager?.disconnect()
        gnssHelper?.stopListening()
    }
}