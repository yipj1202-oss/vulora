package app.vulora

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

const val transactionChannelId = "ledger_capture"

fun transactionAlertChannel(context: Context): NotificationManager =
    context.getSystemService(NotificationManager::class.java).apply {
        createNotificationChannel(
            NotificationChannel(transactionChannelId, "记账提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "交易已写入账本或进入待确认时提醒"
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
        )
    }

fun showTransactionAlert(context: Context, source: BankSource, item: InboxItem) {
    val manager = transactionAlertChannel(context)
    if (!manager.areNotificationsEnabled()) return

    val status = if (item.handled) "已直接入账" else "已放入待确认"
    val transactionType = when {
        item.kind != Kind.TRANSFER.name -> Kind.valueOf(item.kind).label
        item.direction < 0 -> "汇款转出"
        item.direction > 0 -> "汇款转入"
        else -> "转账"
    }
    val openApp = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE
    )
    val privateVersion = Notification.Builder(context, transactionChannelId)
        .setSmallIcon(R.drawable.ic_ledger_notification)
        .setContentTitle("vulora 记账提醒")
        .build()
    val message = Notification.Builder(context, transactionChannelId)
        .setSmallIcon(R.drawable.ic_ledger_notification)
        .setContentTitle("$status · ${source.label}")
        .setContentText("$transactionType ${money(item.amount)}")
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setPublicVersion(privateVersion)
        .setAutoCancel(true)
        .setContentIntent(openApp)
        .build()
    manager.notify(item.id, 0, message)
}
