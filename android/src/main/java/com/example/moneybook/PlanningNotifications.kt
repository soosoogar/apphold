package com.example.moneybook

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class PlanningAlert(val id: Long, val kind: String, val title: String, val body: String)
private const val CHANNEL = "planning-alerts"
private fun Context.canNotify() = getSystemService(NotificationManager::class.java).areNotificationsEnabled() &&
    (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

private fun notify(context: Context, id: Long, title: String, body: String) {
    if (!context.canNotify()) return
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel(CHANNEL, "예산·반복 거래", NotificationManager.IMPORTANCE_HIGH))
    val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    manager.notify(id.toString(), 0, android.app.Notification.Builder(context, CHANNEL)
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle(title).setContentText(body)
        .setVisibility(android.app.Notification.VISIBILITY_PRIVATE)
        .setContentIntent(open).setAutoCancel(true).build())
}

class PlanningMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val id = message.data["id"]?.toLongOrNull() ?: return
        val title = message.data["title"] ?: return
        val body = message.data["body"] ?: return
        notify(this, id, title, body)
    }
}

class MoneybookApplication : Application() {
    internal val sessions by lazy { SessionClient(this) }

    override fun onCreate() {
        super.onCreate()
        if (listOf(BuildConfig.FCM_APP_ID, BuildConfig.FCM_API_KEY, BuildConfig.FCM_PROJECT_ID, BuildConfig.FCM_SENDER_ID)
                .all(String::isNotBlank) && FirebaseApp.getApps(this).isEmpty()) {
            FirebaseApp.initializeApp(this, FirebaseOptions.Builder()
                .setApplicationId(BuildConfig.FCM_APP_ID).setApiKey(BuildConfig.FCM_API_KEY)
                .setProjectId(BuildConfig.FCM_PROJECT_ID).setGcmSenderId(BuildConfig.FCM_SENDER_ID).build())
        }
    }
}

@Composable
internal fun PlanningNotificationPermission() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.canNotify()) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = context.canNotify()
    }
    if (Build.VERSION.SDK_INT >= 33 && !allowed) {
        TextButton({ permission.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("알림 허용") }
    }
}

@Composable
internal fun ReceivePlanningAlerts(ledger: Long, vm: MoneybookViewModel) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ledger, lifecycle) {
        val prefs = context.getSharedPreferences("planning-alerts", Context.MODE_PRIVATE)
        val cursor = "cursor-$ledger"
        val fcm = FirebaseApp.getApps(context).any { it.name == FirebaseApp.DEFAULT_APP_NAME }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var registered: String? = null
            while (true) {
                try {
                    if (context.canNotify()) {
                        if (fcm) {
                            val token = suspendCancellableCoroutine { result ->
                                FirebaseMessaging.getInstance().token.addOnCompleteListener {
                                    result.resume(if (it.isSuccessful) it.result else null)
                                }
                            }
                            if (token != null && token != registered) {
                                vm.registerPush(ledger, token)
                                registered = token
                            }
                        } else if (BuildConfig.DEBUG) {
                            // Local emulator verification without a Firebase project.
                            for (alert in vm.alerts(ledger, prefs.getLong(cursor, 0))) {
                                notify(context, alert.id, alert.title, alert.body)
                                prefs.edit().putLong(cursor, alert.id).apply()
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A later poll retries when the server or device is available again.
                }
                delay(if (fcm) 30_000 else 5_000)
            }
        }
    }
}
