package com.example.service

import android.app.usage.UsageStatsManager
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

class PhoneMonitor(
    private val context: Context,
    private val onEvent: (String, String) -> Unit,
    private val onMonitorTick: (String) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var sessionStartMs = System.currentTimeMillis()
    private var unlockCountToday = 0
    private var lastMobileRxBytes = TrafficStats.getMobileRxBytes()

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            runCatching { onMonitorTick(buildMonitorSnapshotJson()) }
            handler.postDelayed(this, 60_000L) // Lightweight 60s tick
        }
    }

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                Intent.ACTION_SCREEN_ON -> {
                    sessionStartMs = System.currentTimeMillis()
                    onEvent("screen_on", "{}")
                }
                Intent.ACTION_SCREEN_OFF -> {
                    onEvent("screen_off", "{}")
                }
                Intent.ACTION_USER_PRESENT -> {
                    unlockCountToday += 1
                    onEvent("unlock", JSONObject().put("unlocksToday", unlockCountToday).toString())
                }
                Intent.ACTION_POWER_CONNECTED -> onEvent("power_connected", "{}")
                Intent.ACTION_POWER_DISCONNECTED -> onEvent("power_disconnected", "{}")
                Intent.ACTION_BATTERY_LOW -> onEvent("battery_low", getBatteryJson(context))
                Intent.ACTION_BATTERY_OKAY -> onEvent("battery_ok", getBatteryJson(context))
                Intent.ACTION_HEADSET_PLUG -> {
                    val state = intent.getIntExtra("state", 0)
                    onEvent("headset", JSONObject().put("plugged", state == 1).toString())
                }
                Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                    val on = intent.getBooleanExtra("state", false)
                    onEvent("airplane", JSONObject().put("enabled", on).toString())
                }
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    onEvent("bluetooth_connected", JSONObject().put("device", "Bluetooth device").toString())
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    onEvent("bluetooth_disconnected", "{}")
                }
                @Suppress("DEPRECATION")
                ConnectivityManager.CONNECTIVITY_ACTION -> {
                    onEvent("network_change", "{}")
                }
            }
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_PACKAGE_ADDED) {
                val pkg = intent.data?.schemeSpecificPart.orEmpty()
                onEvent("app_installed", JSONObject().put("package", pkg).toString())
            }
        }
    }

    fun start() {
        if (running) return
        running = true
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_BATTERY_OKAY)
            addAction(Intent.ACTION_HEADSET_PLUG)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            @Suppress("DEPRECATION")
            addAction(ConnectivityManager.CONNECTIVITY_ACTION)
        }
        val pkgFilter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(systemReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            context.registerReceiver(packageReceiver, pkgFilter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(systemReceiver, filter)
            context.registerReceiver(packageReceiver, pkgFilter)
        }
        handler.postDelayed(tickRunnable, 15_000L)
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacks(tickRunnable)
        runCatching { context.unregisterReceiver(systemReceiver) }
        runCatching { context.unregisterReceiver(packageReceiver) }
    }

    fun buildMonitorSnapshotJson(): String {
        val batt = JSONObject(getBatteryJson(context))
        val usage = JSONObject(getUsageStatsJson(context))
        val stat = StatFs(Environment.getDataDirectory().path)
        val freeGb = (stat.availableBlocksLong * stat.blockSizeLong).toDouble() / (1024.0 * 1024.0 * 1024.0)
        val nowRx = TrafficStats.getMobileRxBytes()
        val deltaMb = if (nowRx > lastMobileRxBytes && lastMobileRxBytes >= 0) {
            (nowRx - lastMobileRxBytes) / (1024.0 * 1024.0)
        } else 0.0
        lastMobileRxBytes = nowRx

        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val inCall = runCatching {
            @Suppress("DEPRECATION")
            tm?.callState != TelephonyManager.CALL_STATE_IDLE
        }.getOrDefault(false)

        val continuousMin = ((System.currentTimeMillis() - sessionStartMs) / 60_000L).toInt()
        return JSONObject().apply {
            put("batteryPct", batt.optInt("level", -1))
            put("charging", batt.optBoolean("charging", false))
            put("tempC", batt.optDouble("tempC", 0.0))
            put("freeStorageGb", freeGb)
            put("mobileDataDeltaMb", deltaMb)
            put("unlocksToday", unlockCountToday)
            put("continuousMinutes", continuousMin)
            put("inCall", inCall)
            put("totalMinutes", usage.optInt("totalMinutes", 0))
            put("topApps", usage.optJSONArray("topApps") ?: JSONArray())
        }.toString()
    }

    companion object {
        fun getBatteryJson(context: Context): String {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            val tempC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
            return JSONObject().apply {
                put("level", pct)
                put("charging", charging)
                put("tempC", tempC)
            }.toString()
        }

        fun getUsageStatsJson(context: Context): String {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return """{"totalMinutes":0,"topApps":[]}"""
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val stats = runCatching {
                usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, cal.timeInMillis, System.currentTimeMillis())
            }.getOrDefault(emptyList()) ?: emptyList()

            val pm = context.packageManager
            val byApp = stats
                .filter { it.totalTimeInForeground > 60_000L }
                .groupBy { it.packageName }
                .map { (pkg, list) ->
                    val mins = (list.sumOf { it.totalTimeInForeground } / 60_000L).toInt()
                    val label = runCatching {
                        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                    }.getOrDefault(pkg)
                    Triple(pkg, label, mins)
                }
                .sortedByDescending { it.third }

            val total = byApp.sumOf { it.third }
            val arr = JSONArray()
            byApp.take(10).forEach { (pkg, label, mins) ->
                arr.put(JSONObject().apply {
                    put("package", pkg)
                    put("app", label)
                    put("minutes", mins)
                })
            }
            return JSONObject().apply {
                put("totalMinutes", total)
                put("topApps", arr)
            }.toString()
        }
    }
}
