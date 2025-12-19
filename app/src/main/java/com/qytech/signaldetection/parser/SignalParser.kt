package com.qytech.signaldetection.parser

import com.qytech.signaldetection.model.Carrier
import com.qytech.signaldetection.model.ServingCell
import timber.log.Timber

object SignalParser {

    // ============================================================================================
    // 正则表达式优化说明：
    // 1. [^,]+ : 匹配除了逗号以外的任意字符。用于跳过 TAC, ARFCN, Bandwidth 等字段。
    //            这样无论它是 Hex(262B) 还是 Dec(100) 都能匹配，不会导致解析失败。
    // 2. ([^,]+) : 捕获组，用于信号强度。如果设备返回 "-", toIntOrNull 会处理为默认值。
    // ============================================================================================

    /**
     * LTE 模式正则
     * 格式: +QENG: "servingcell",<state>,"LTE",<duplex>,<MCC>,<MNC>,<CellID>,<PCI>,<earfcn>,<Band>,<UL>,<DL>,<TAC>,<RSRP>,<RSRQ>,<RSSI>,<SINR>...
     */
    private val LTE_REGEX = Regex(
        pattern = """\+QENG:\s*"servingcell","[^"]+","LTE","[^"]+",""" + // 前缀 + 忽略 state 和 duplex
                """(\d+),(\d+),""" +             // Group 1,2: MCC, MNC
                """([A-Fa-f0-9]+),""" +          // Group 3: CellID (Hex)
                """(\d+),""" +                   // Group 4: PCI
                """[^,]+,""" +                   // Skip: earfcn
                """(\d+),""" +                   // Group 5: Band
                """[^,]+,[^,]+,[^,]+,""" +       // Skip: UL, DL, TAC (TAC可能是Hex，必须用[^,]+)
                """([^,]+),""" +                 // Group 6: RSRP
                """([^,]+),""" +                 // Group 7: RSRQ
                """[^,]+,""" +                   // Skip: RSSI
                """([^,]+)"""                    // Group 8: SINR
    )

    /**
     * NR5G-SA 模式正则
     * 格式: +QENG: "servingcell",<state>,"NR5G-SA",<duplex>,<MCC>,<MNC>,<CellID>,<PCI>,<TAC>,<ARFCN>,<Band>,<BW>,<RSRP>,<RSRQ>,<SINR>...
     */
    private val NR5G_REGEX = Regex(
        pattern = """\+QENG:\s*"servingcell","[^"]+","NR5G-SA","[^"]+",""" + // 前缀
                """(\d+),(\d+),""" +             // Group 1,2: MCC, MNC
                """([A-Fa-f0-9]+),""" +          // Group 3: CellID (Hex)
                """(\d+),""" +                   // Group 4: PCI
                """[^,]+,[^,]+,""" +             // Skip: TAC, ARFCN (TAC可能是Hex)
                """(\d+),""" +                   // Group 5: Band
                """[^,]+,""" +                   // Skip: Bandwidth
                """([^,]+),""" +                 // Group 6: RSRP
                """([^,]+),""" +                 // Group 7: RSRQ
                """([^,]+)"""                    // Group 8: SINR
    )

    /**
     * 解析入口
     */
    fun parse(rawLine: String): ServingCell? {
        return try {
            // 快速预筛选
            if (!rawLine.contains("+QENG: \"servingcell\"")) return null
            if (rawLine.contains("\"SEARCH\"") ||
                rawLine.contains("\"LIMSRV\"")
            ) return null

            // 匹配 LTE
            if (rawLine.contains("\"LTE\"")) {
                return parseLte(rawLine)
            }

            // 匹配 5G
            if (rawLine.contains("\"NR5G-SA\"")) {
                return parseNr5g(rawLine)
            }

            null
        } catch (e: Exception) {
            Timber.e(e, "Regex parse error: $rawLine")
            null
        }
    }

    private fun parseLte(rawLine: String): ServingCell? {
        val matchResult = LTE_REGEX.find(rawLine)

        if (matchResult == null) {
            // 调试用：如果匹配失败，打印出来看为什么
            Timber.w("parseLte matchResult is null: $rawLine")
            return null
        }

        val (mccStr, mncStr, cellIdStr, pciStr, bandStr, rsrpStr, rsrqStr, sinrStr) = matchResult.destructured

        val rsrp = rsrpStr.toIntOrNull() ?: -140
        val rsrq = rsrqStr.toIntOrNull() ?: -20
        val sinr = sinrStr.toIntOrNull() ?: -20

        return ServingCell(
            carrier = mapMncToCarrier(mncStr),
            rat = "4G",
            rawRat = "LTE",
            mcc = mccStr,
            mnc = mncStr,
            cellId = cellIdStr,
            pci = pciStr,
            band = "B$bandStr",
            rsrp = rsrp,
            rsrq = rsrq,
            sinr = sinr
        )
    }

    private fun parseNr5g(rawLine: String): ServingCell? {
        val matchResult = NR5G_REGEX.find(rawLine)

        if (matchResult == null) {
            Timber.w("parseNr5g matchResult is null: $rawLine")
            return null
        }

        val (mccStr, mncStr, cellIdStr, pciStr, bandStr, rsrpStr, rsrqStr, sinrStr) = matchResult.destructured

        val rsrp = rsrpStr.toIntOrNull() ?: -140
        val rsrq = rsrqStr.toIntOrNull() ?: -20
        val sinr = sinrStr.toIntOrNull() ?: -20

        return ServingCell(
            carrier = mapMncToCarrier(mncStr),
            rat = "5G",
            rawRat = "NR5G-SA",
            mcc = mccStr,
            mnc = mncStr,
            cellId = cellIdStr,
            pci = pciStr,
            band = "n$bandStr",
            rsrp = rsrp,
            rsrq = rsrq,
            sinr = sinr
        )
    }

    private fun mapMncToCarrier(mncStr: String): Carrier {
        val mnc = mncStr.toIntOrNull() ?: return Carrier.Telecom
        return when (mnc) {
            0, 2, 7 -> Carrier.Mobile
            1, 6, 9 -> Carrier.Unicom
            3, 5, 11 -> Carrier.Telecom
            15, 20 -> Carrier.Broadnet
            else -> Carrier.Telecom
        }
    }
}