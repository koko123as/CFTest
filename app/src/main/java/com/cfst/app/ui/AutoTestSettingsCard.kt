package com.cfst.app.ui

import android.Manifest
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.cfst.app.autotest.AutoTestScheduler
import com.cfst.app.autotest.AutoTestService
import com.cfst.app.autotest.AutoTestSettings
import com.cfst.app.autotest.AutoTestState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AutoTestSettingsCard() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val running by AutoTestState.running.collectAsState()

    var settings by remember { mutableStateOf(AutoTestSettings.load(context)) }
    var canExact by remember { mutableStateOf(AutoTestScheduler.canScheduleExact(context)) }
    var nextRunAt by remember { mutableStateOf(AutoTestScheduler.nextTriggerMillis(settings.times)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canExact = AutoTestScheduler.canScheduleExact(context)
                AutoTestScheduler.reschedule(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    fun update(newSettings: AutoTestSettings) {
        settings = newSettings
        AutoTestSettings.save(context, newSettings)
        AutoTestScheduler.reschedule(context)
        nextRunAt = if (newSettings.enabled) AutoTestScheduler.nextTriggerMillis(newSettings.times) else null
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFF8F9FA))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "定时自动测速",
                fontWeight = FontWeight.Bold,
                color = Color(0xFF1976D2),
                fontSize = 14.sp
            )

            SwitchRow("启用定时测速", settings.enabled) { enabled ->
                if (enabled && needsNotificationPermission(context)) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                update(settings.copy(enabled = enabled))
            }

            if (settings.enabled) {
                if (!canExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Text(
                        text = "未授予精确闹钟权限，定时测速无法按时启动",
                        color = Color(0xFFD32F2F),
                        fontSize = 12.sp
                    )
                    TextButton(
                        onClick = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text("去授权", fontSize = 12.sp)
                    }
                }

                Text(text = "每天运行时间", fontSize = 14.sp)
                if (settings.times.isEmpty()) {
                    Text(text = "还没有添加时间", fontSize = 12.sp, color = Color.Gray)
                }
                settings.times.forEach { minuteOfDay ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = AutoTestSettings.formatTime(minuteOfDay), fontSize = 16.sp)
                        IconButton(onClick = {
                            update(settings.copy(times = settings.times - minuteOfDay))
                        }) {
                            Icon(Icons.Default.Close, contentDescription = "删除", modifier = Modifier.size(18.dp))
                        }
                    }
                }
                TextButton(
                    onClick = {
                        TimePickerDialog(
                            context,
                            { _, hour, minute ->
                                val newTimes = (settings.times + (hour * 60 + minute)).distinct().sorted()
                                update(settings.copy(times = newTimes))
                            },
                            8,
                            0,
                            true
                        ).show()
                    },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("添加时间", fontSize = 12.sp)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = "每次连跑轮数", fontSize = 14.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { update(settings.copy(rounds = settings.rounds - 1)) },
                            enabled = settings.rounds > AutoTestSettings.MIN_ROUNDS
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "减少")
                        }
                        Text(text = "${settings.rounds}", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        IconButton(
                            onClick = { update(settings.copy(rounds = settings.rounds + 1)) },
                            enabled = settings.rounds < AutoTestSettings.MAX_ROUNDS
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "增加")
                        }
                    }
                }

                SwitchRow("仅在 Wi-Fi 等不计流量网络下运行", settings.wifiOnly) {
                    update(settings.copy(wifiOnly = it))
                }
                SwitchRow("检测到 VPN 时跳过", settings.skipOnVpn) {
                    update(settings.copy(skipOnVpn = it))
                }

                Text(
                    text = nextRunAt?.let {
                        "下次运行：" + SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(it))
                    } ?: "下次运行：未安排",
                    fontSize = 12.sp,
                    color = Color.Gray
                )

                if (running) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "后台测速进行中", fontSize = 12.sp, color = Color(0xFF388E3C))
                        TextButton(onClick = {
                            context.startService(
                                Intent(context, AutoTestService::class.java)
                                    .setAction(AutoTestService.ACTION_STOP)
                            )
                        }) {
                            Text("停止", fontSize = 12.sp)
                        }
                    }
                } else {
                    TextButton(
                        onClick = {
                            ContextCompat.startForegroundService(
                                context,
                                Intent(context, AutoTestService::class.java)
                            )
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text("立即按此设置运行一次", fontSize = 12.sp)
                    }
                }

                GitHubUploadSection()

                Text(
                    text = "使用当前测速参数和 IP 列表，多轮结果合并后存入历史记录。部分国产系统需允许自启动并关闭电池优化。",
                    fontSize = 11.sp,
                    color = Color.Gray
                )
            }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun needsNotificationPermission(context: Context): Boolean {
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
}
