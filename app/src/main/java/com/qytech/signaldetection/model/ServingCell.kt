package com.qytech.signaldetection.model

data class ServingCell(
    val carrier: Carrier,     // 运营商 (电信/移动/联通/广电)
    val rat: String,          // 网络制式: "LTE", "NR5G", "WCDMA"
    val rawRat: String,       // 原始制式: "NR5G-SA", "LTE", "NR5G-NSA"
    val mcc: String,          // 国家码: 460
    val mnc: String,          // 网络码: 00, 01, 11
    val cellId: String,       // 小区ID (Hex)
    val pci: String,          // 物理小区ID (Integer)
    val band: String,         // 频段: 1, 3, 78 等
    val rsrp: Int,            // 信号接收功率 (核心强度指标 dBm)
    val rsrq: Int,            // 信号接收质量 (dB)
    val sinr: Int,            // 信噪比 (dB)
    val signalStrength: Int = rsrp + sinr
)