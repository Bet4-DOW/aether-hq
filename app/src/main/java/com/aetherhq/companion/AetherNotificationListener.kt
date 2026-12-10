package com.aetherhq.companion

import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AetherNotificationListener : NotificationListenerService() {
    private val scope = CoroutineScope(Dispatchers.IO)
    private val watchedPackages = setOf(
        "com.whatsapp",
        "com.instagram.android",
        "org.telegram.messenger",
        "com.google.android.apps.messaging"
    )

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in watchedPackages) return
        val extras = sbn.notification.extras
        val sender = extras.getString("android.title") ?: return
        val text = extras.getCharSequence("android.text")?.toString() ?: return
        val replyAction = sbn.notification.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }

        scope.launch {
            val novaReply = NovaBridgeClient.requestReply(
                appName = sbn.packageName,
                senderName = sender,
                messageText = text
            ) ?: return@launch

            if (novaReply.shouldAutoReply && replyAction != null && novaReply.replyText.isNotBlank()) {
                val intent = Intent()
                val bundle = Bundle()
                for (remoteInput in replyAction.remoteInputs) {
                    bundle.putCharSequence(remoteInput.resultKey, novaReply.replyText)
                }
                RemoteInput.addResultsToIntent(replyAction.remoteInputs, intent, bundle)
                replyAction.actionIntent.send(this@AetherNotificationListener, 0, intent)
            }
        }
    }
}
