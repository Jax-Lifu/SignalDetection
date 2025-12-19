package com.qytech.signaldetection.gnss


import android.annotation.SuppressLint
import android.content.Context
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle

data class GnssInfo(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val beiDouSignalDb: Int = 0, // 北斗平均载噪比
    val satelliteCount: Int = 0  // 可见北斗卫星数
)

class GnssHelper(private val context: Context, private val onUpdate: (GnssInfo) -> Unit) {

    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var currentInfo = GnssInfo()

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            currentInfo = currentInfo.copy(
                latitude = location.latitude,
                longitude = location.longitude
            )
            onUpdate(currentInfo)
        }

        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private val gnssStatusCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var totalCn0 = 0f
            var maxCn0 = 0f
            var validCount = 0 // 有效信号的卫星数
            var visibleCount = 0 // 可见北斗卫星总数

            val satCount = status.satelliteCount
            for (i in 0 until satCount) {
                // 1. 筛选北斗卫星
                if (status.getConstellationType(i) == GnssStatus.CONSTELLATION_BEIDOU) {
                    visibleCount++

                    val cn0 = status.getCn0DbHz(i)
                    if (cn0 > 0.0f) {
                        totalCn0 += cn0
                        validCount++
                        if (cn0 > maxCn0) {
                            maxCn0 = cn0
                        }
                    }
                }
            }


            // 更新数据
            currentInfo = currentInfo.copy(
                beiDouSignalDb = maxCn0.toInt(),
                satelliteCount = visibleCount
            )
            onUpdate(currentInfo)
        }
    }

    @SuppressLint("MissingPermission")
    fun startListening() {
        try {
            // 请求位置更新 (GPS_PROVIDER 才能获取卫星详细信息)
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                1000L, // 1秒更新一次
                0f,
                locationListener
            )
            // 注册卫星状态回调
            locationManager.registerGnssStatusCallback(gnssStatusCallback, null)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun stopListening() {
        try {
            locationManager.removeUpdates(locationListener)
            locationManager.unregisterGnssStatusCallback(gnssStatusCallback)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}