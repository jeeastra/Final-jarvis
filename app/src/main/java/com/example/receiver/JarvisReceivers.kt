package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.TelephonyManager
import com.example.data.JarvisStore
import com.example.service.JarvisService
import org.json.JSONObject

class JarvisSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val sender = msgs.firstOrNull()?.displayOriginatingAddress.orEmpty()
        val body = msgs.joinToString("") { it.messageBody.orEmpty() }
        if (body.isBlank()) return
        JarvisStore.init(context)
        JarvisStore.appendActivity("SMS from $sender")
        JarvisService.instance?.dispatchEventToBrain(
            "sms",
            JSONObject().apply {
                put("sender", sender)
                put("body", body)
            }.toString()
        )
    }
}

class JarvisPhoneReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        @Suppress("DEPRECATION")
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()
        val caller = if (number.isNotBlank()) lookupContactName(context, number) else "Unknown"
        val eventName = when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> "call_ringing"
            TelephonyManager.EXTRA_STATE_OFFHOOK -> "call_offhook"
            else -> "call_idle"
        }
        JarvisService.instance?.dispatchEventToBrain(
            eventName,
            JSONObject().apply {
                put("state", state)
                put("number", number)
                put("caller", caller)
            }.toString()
        )
    }

    private fun lookupContactName(context: Context, number: String): String {
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else number
            } ?: number
        }.getOrDefault(number)
    }
}

class JarvisAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val text = intent?.getStringExtra("reminder_text") ?: "रिमाइंडर का समय हो गया है!"
        JarvisStore.init(context)
        JarvisStore.appendActivity("Reminder fired: $text")
        JarvisStore.addChatMessage(false, "⏰ Reminder: $text")
        JarvisService.instance?.speakDirect("याद दिला रहा हूँ: $text")
    }
}
