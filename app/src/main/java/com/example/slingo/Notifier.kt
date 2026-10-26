package com.example.slingo

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

// ==========================================================================
// 학습 알림(푸시) 헬퍼.
// - 앱을 나가면(백그라운드) "다시 들어와 학습을 진행하세요" 리마인더
// - 단어를 하나 익힐 때마다 완료 알림
// 두 알림 모두 설정의 "알림" 토글(SharedPreferences "notifications")이 켜져 있고,
// 시스템 알림 권한이 허용된 경우에만 표시된다.
// ==========================================================================
object Notifier {
    private const val CHANNEL_ID = "slingo_learning"
    private const val CHANNEL_NAME = "학습 알림"
    private const val CHANNEL_DESC = "학습 리마인더 및 진행 알림"

    const val ID_COME_BACK = 1001   // 리마인더는 항상 최신 1개만 유지
    const val ID_WORD_LEARNED = 2001

    // 설정 화면의 알림 토글과 동일한 저장소를 읽는다(AppState.ProfileData 와 동일 키).
    private fun prefs(context: Context) =
        context.getSharedPreferences("slingo_prefs", Context.MODE_PRIVATE)

    fun notificationsEnabled(context: Context): Boolean =
        prefs(context).getBoolean("notifications", false)

    private fun userName(context: Context): String {
        val n = prefs(context).getString("name", "김수어") ?: "김수어"
        return n.ifBlank { "김수어" }
    }

    // 알림 채널 생성(API 26+). 여러 번 호출해도 안전.
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = CHANNEL_DESC }
            context.getSystemService(NotificationManager::class.java)
                ?.createNotificationChannel(channel)
        }
    }

    // 설정 토글 + 시스템 권한을 모두 만족할 때만 true.
    private fun canPost(context: Context): Boolean {
        if (!notificationsEnabled(context)) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    // 알림을 누르면 앱(MainActivity)이 열린다.
    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags = flags or PendingIntent.FLAG_IMMUTABLE
        }
        return PendingIntent.getActivity(context, 0, intent, flags)
    }

    private fun post(context: Context, id: Int, title: String, text: String) {
        if (!canPost(context)) return
        ensureChannel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)                                  // 누르면 사라짐
            .setContentIntent(openAppIntent(context))            // 누르면 앱 열림
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS 권한이 없는 경우 — 조용히 무시
        }
    }

    // 앱을 나갔을 때: "[이름]님! 다시 들어와 학습을 진행하세요"
    fun notifyComeBack(context: Context) {
        post(
            context,
            ID_COME_BACK,
            "${userName(context)}님!",
            "다시 들어와 학습을 진행하세요"
        )
    }

    // 단어 하나를 익힐 때마다: 완료 알림
    fun notifyWordLearned(context: Context, label: String) {
        post(
            context,
            ID_WORD_LEARNED,
            "학습 완료 🎉",
            "'$label' 수어를 익혔어요!"
        )
    }
}
