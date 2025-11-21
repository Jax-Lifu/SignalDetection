package com.qytech.signaldetection

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.qytech.signaldetection.model.Carrier

// ================== Colors ==================
val DeepBlue = Color(0xFF0066FF)
val LightBlue = Color(0xFF42A5F5)
val BgGradient = Brush.verticalGradient(listOf(DeepBlue, LightBlue))
val TextWhite = Color.White
val CardBg = Color(0xFFF5F7FA)

@Composable
fun SignalDetectionScreen(modifier: Modifier = Modifier) {
    val viewModel: SignalDetectionViewModel = viewModel()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        viewModel.initUsb(context)
    }

    val selectedCarrier by viewModel.selectedCarrier.collectAsState()
    val chartData by viewModel.chartData.collectAsState()
    val bestSignalCards by viewModel.bestSignalCards.collectAsState()
    val usbStatus by viewModel.usbStatus.collectAsState()
    val isDetecting by viewModel.isDetectingFlow.collectAsState()
    val targetCount by viewModel.targetSampleCount.collectAsState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(BgGradient)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {

            TopNavBar(statusText = usbStatus)

            CarrierTabs(selectedCarrier = selectedCarrier) { viewModel.selectCarrier(it) }

            Spacer(modifier = Modifier.height(16.dp))
            SignalChartArea(chartData = chartData)
            Spacer(modifier = Modifier.height(16.dp))

            BottomPanel(
                cards = bestSignalCards,
                isDetecting = isDetecting,
                targetCount = targetCount,
                onCountChange = { viewModel.setTargetSampleCount(it) },
                onStartClick = { viewModel.startReading() },
                onStopClick = { viewModel.stopReading() }
            )
        }
    }
}

@Composable
fun TopNavBar(statusText: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "信号检测",
            color = TextWhite,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.weight(1f))

        // 右侧显示状态
        Text(
            text = statusText,
            color = TextWhite.copy(alpha = 0.8f),
            fontSize = 12.sp,
            maxLines = 1
        )
    }
}

@Composable
fun CarrierTabs(
    selectedCarrier: Carrier,
    onCarrierSelected: (Carrier) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        Carrier.entries.forEach { carrier ->
            val isSelected = carrier == selectedCarrier
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clickable { onCarrierSelected(carrier) }
                    .padding(8.dp)
            ) {
                Text(
                    text = carrier.label,
                    color = if (isSelected) TextWhite else TextWhite.copy(alpha = 0.7f),
                    fontSize = 18.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                )
                if (isSelected) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .width(20.dp)
                            .height(3.dp)
                            .background(TextWhite, CircleShape)
                    )
                } else {
                    Spacer(modifier = Modifier.height(7.dp))
                }
            }
        }
    }
}

@Composable
fun SignalChartArea(chartData: List<SignalBarData>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(140.dp)
            .padding(horizontal = 32.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom
    ) {
        chartData.forEach { data ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom,
                modifier = Modifier.fillMaxHeight()
            ) {
                Text(
                    text = data.label,
                    color = TextWhite.copy(alpha = 0.9f),
                    fontSize = 10.sp,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                Box(
                    modifier = Modifier
                        .width(16.dp)
                        .fillMaxHeight(data.heightPercent)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.3f))
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = data.type,
                    color = TextWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
fun ColumnScope.BottomPanel(
    cards: List<BestSignalCardData>,
    isDetecting: Boolean,
    targetCount: Int,
    isSampleCountSelector: Boolean = true,
    onCountChange: (Int) -> Unit,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
        color = Color.White,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
        ) {
            Text(
                text = "检测结果",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Color.Black
            )
            Spacer(modifier = Modifier.height(16.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(cards) { card ->
                    SignalCard(card)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            SampleCountSelector(
                currentCount = targetCount,
                enabled = !isDetecting,
                onSelect = onCountChange
            )

            Spacer(modifier = Modifier.height(16.dp))

            // 底部按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                OutlinedButton(
                    onClick = onStartClick,
                    enabled = !isDetecting,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp),
                    border = BorderStroke(1.dp, if (isDetecting) Color.Gray else DeepBlue),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DeepBlue)
                ) {
                    if (isDetecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = Color.Gray,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("检测中...", color = Color.Gray, fontSize = 16.sp)
                    } else {
                        Text("开始检测", fontSize = 16.sp)
                    }
                }

                Button(
                    onClick = onStopClick,
                    enabled = isDetecting,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DeepBlue,
                        disabledContainerColor = Color.Gray.copy(alpha = 0.3f)
                    )
                ) {
                    Text("停止", fontSize = 16.sp)
                }
            }
        }
    }
}

@Composable
fun SampleCountSelector(
    currentCount: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit
) {

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "采样次数:",
            fontSize = 14.sp,
            color = Color.Gray,
            modifier = Modifier.align(Alignment.CenterVertically),
            fontWeight = FontWeight.Medium
        )
        val options = listOf(3, 5, 10, 20)

        options.forEach { count ->
            val isSelected = count == currentCount
            val borderColor = if (isSelected) DeepBlue else Color.LightGray
            val bgColor = if (isSelected) DeepBlue else Color.Transparent
            val textColor =
                if (isSelected) Color.White else if (enabled) Color.Black else Color.LightGray

            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
                    .height(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(bgColor)
                    .border(1.dp, borderColor, RoundedCornerShape(8.dp))
                    .clickable(enabled = enabled) { onSelect(count) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$count",
                    color = textColor,
                    fontSize = 14.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                )
            }
        }
    }
}

@Composable
fun SignalCard(data: BestSignalCardData) {
    Surface(
        color = CardBg,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // 标题
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .height(14.dp)
                        .background(data.indicatorColor, CircleShape)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = data.name,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.Black
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 4G
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("4G", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(data.strength4G, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            Text("基站: ${data.station4G}", fontSize = 11.sp, color = Color.Gray)

            Spacer(modifier = Modifier.height(8.dp))

            // 5G
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("5G", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(data.strength5G, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            Text("基站: ${data.station5G}", fontSize = 11.sp, color = Color.Gray)
        }
    }
}