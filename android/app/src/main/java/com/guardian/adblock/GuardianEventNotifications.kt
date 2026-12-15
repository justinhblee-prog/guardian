package com.guardian.adblock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/** User-configurable local notifications for real filter refresh outcomes. */
internal object GuardianEventNotifications {
    const val KEY_FILTER_SUCCESS = "notification_filter_update_success_v1"
    const val KEY_FILTER_FAILURE = "notification_filter_update_failure_v1"
    const val DEFAULT_FILTER_SUCCESS_NOTIFICATION_ENABLED = true
    private const val CHANNEL_ID = "guardian_filter_updates"
    private const val SUCCESS_ID = 7421
    private const val FAILURE_ID = 7422

    fun showFilterUpdateResult(context: Context, success: Boolean) {
        val prefs = context.getSharedPreferences(GuardianVpnService.PREFS, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(
            if (success) KEY_FILTER_SUCCESS else KEY_FILTER_FAILURE,
            if (success) DEFAULT_FILTER_SUCCESS_NOTIFICATION_ENABLED else true
        )
        if (!enabled || !NotificationManagerCompatState.canNotify(context)) return

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "필터 업데이트", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val open = PendingIntent.getActivity(
            context, if (success) SUCCESS_ID else FAILURE_ID,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (success) "Guardian 필터 업데이트 완료" else "Guardian 필터 업데이트 실패"
        val message = if (success) "광고·추적 차단 필터가 최신 상태로 갱신되었습니다." else "일부 필터를 갱신하지 못했습니다. 연결 상태를 확인하고 다시 시도해 주세요."
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_guardian)
                .setContentTitle(title)
                .setContentText(message)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
                .setSmallIcon(R.drawable.ic_stat_guardian)
                .setContentTitle(title)
                .setContentText(message)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        }
        manager.notify(if (success) SUCCESS_ID else FAILURE_ID, notification)
    }
}

private object NotificationManagerCompatState {
    fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return false
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return manager.areNotificationsEnabled()
    }
}
