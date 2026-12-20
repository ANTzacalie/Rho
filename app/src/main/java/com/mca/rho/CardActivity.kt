package com.mca.rho

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.core.net.toUri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.util.Base64
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import java.util.Calendar

class CardActivity : WalletActivity() {
    private lateinit var card: WalletCard
    private lateinit var reminderList: LinearLayout
    private lateinit var timing: TextView
    private lateinit var scanner: NfcScanController
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { renderReminders() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!authenticated) return
        val id = intent.getStringExtra("card_id") ?: run { finish(); return }
        val stored = try { MasterDb(this).use { it.retrieveCard(id) } } catch (_: Exception) { null }
        card = stored ?: run { finish(); return }
        scanner = NfcScanController(this)
        setContentView(R.layout.card_activity)
        findViewById<TextView>(R.id.cardName).text = card.name
        findViewById<CardFace>(R.id.creditCard).apply {
            bind(card.color)
            if (savedInstanceState == null) {
                translationY = dp(14).toFloat()
                scaleX = .96f
                scaleY = .96f
                animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(220).start()
            }
        }
        val heading = findViewById<TextView>(R.id.bankName)
        val data = findViewById<TextView>(R.id.payload)
        when (card.kind) {
            CardKind.PAYMENT -> {
                heading.text = card.bank.ifBlank { getString(R.string.ho) }
                findViewById<View>(R.id.paymentDetails).isVisible = true
                findViewById<TextView>(R.id.cardType).text = card.network
                findViewById<TextView>(R.id.cardNumber).text = card.number.chunked(4).joinToString(" ")
                findViewById<TextView>(R.id.cardHolder).text = card.holder
                findViewById<TextView>(R.id.cardExp).text = listOf(card.month, card.year).joinToString("/")
                if (card.iban.isNotBlank()) {
                    data.isVisible = true
                    data.text = getString(R.string.iban_value, card.iban)
                }
                if (card.securityCode.isNotEmpty()) {
                    findViewById<View>(R.id.codeRow).isVisible = true
                    findViewById<View>(R.id.toggleCode).setOnClickListener { toggleCode(!it.isSelected) }
                }
            }
            CardKind.NFC_TAG -> {
                heading.setText(R.string.nfc_tag)
                findViewById<TextView>(R.id.tagData).apply {
                    isVisible = true
                    text = getString(R.string.nfc_metadata, card.tagId.ifBlank { getString(R.string.not_available) }, card.technologies)
                }
                data.isVisible = true
                data.text = card.text.ifBlank { getString(R.string.metadata_only) }
                val write = findViewById<View>(R.id.writeTag)
                write.isVisible = card.ndef.isNotBlank()
                write.setOnClickListener {
                    AlertDialog.Builder(this).setTitle("Replace tag content?")
                        .setMessage("The next writable NDEF tag you scan will have its content replaced. Its UID and protected data will not be copied.")
                        .setNegativeButton("Cancel", null).setPositiveButton("Choose tag") { _, _ ->
                            scanner.scan("Write NDEF content", "Hold the writable destination tag against your phone.", { tag ->
                                TagReader.write(tag, Base64.decode(card.ndef, Base64.NO_WRAP))
                            }) { AlertDialog.Builder(this).setMessage("NDEF content written.").setPositiveButton("OK", null).show() }
                        }.show()
                }
            }
            CardKind.QR_TEXT -> {
                heading.setText(R.string.qr_code)
                findViewById<ImageView>(R.id.cardMark).setImageResource(R.drawable.ic_qr)
                val qr = findViewById<ImageView>(R.id.qrImage)
                data.isVisible = true
                data.text = card.text
                try {
                    qr.setImageBitmap(QrCodes.bitmap(card.text))
                    qr.isVisible = true
                } catch (_: Exception) { data.append("\n" + getString(R.string.no_qr)) }
            }
        }
        reminderList = findViewById(R.id.cardPayments)
        timing = findViewById(R.id.timing)
        findViewById<View>(R.id.addAlarm).setOnClickListener { addReminder() }
        findViewById<View>(R.id.goBack).setOnClickListener { finish() }
        findViewById<View>(R.id.options).setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                menu.add(R.string.notify_settings).setOnMenuItemClickListener {
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                    true
                }
                if (Build.VERSION.SDK_INT >= 31 && !ReminderScheduler.exact(this@CardActivity)) {
                    menu.add(R.string.precise_settings).setOnMenuItemClickListener {
                        runCatching { startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:$packageName".toUri())) }
                        true
                    }
                }
                menu.add(R.string.delete_card).setOnMenuItemClickListener {
                    confirmRemoval(card.id, card.name) { finish() }
                    true
                }
            }.show()
        }
    }

    private fun toggleCode(show: Boolean) {
        findViewById<TextView>(R.id.cardCcv).text = if (show) card.securityCode else getString(R.string.masked)
        findViewById<View>(R.id.toggleCode).apply {
            isSelected = show
            contentDescription = getString(if (show) R.string.hide_cvv else R.string.show_cvv)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::reminderList.isInitialized) return
        runCatching { ReminderScheduler.reschedule(this) }
        renderReminders()
    }

    private fun renderReminders() {
        if (!::reminderList.isInitialized) return
        timing.text = ""
        reminderList.removeAllViews()
        try {
            val alarms = MasterDb(this).use { it.reminders(card.id) }
            if (alarms.isEmpty()) timing.setText(R.string.no_alarms)
            else if (!ReminderScheduler.notificationsEnabled(this)) timing.setText(R.string.alerts_off)
            else if (!ReminderScheduler.exact(this)) timing.setText(R.string.inexact)
            alarms.forEach { alarm ->
                val row = layoutInflater.inflate(R.layout.alarm_row, reminderList, false)
                val past = alarm.reached || alarm.time <= System.currentTimeMillis()
                val date = DateFormat.getDateFormat(this).format(alarm.time)
                row.findViewById<TextView>(R.id.alarmName).text = alarm.name
                row.findViewById<TextView>(R.id.alarmDate).text = if (past) getString(R.string.done_date, date) else date
                row.findViewById<TextView>(R.id.alarmTime).text = DateFormat.getTimeFormat(this).format(alarm.time)
                reminderList.addView(row)
                row.setOnClickListener {
                    AlertDialog.Builder(this).setTitle(alarm.name).setMessage("Delete this alarm?")
                        .setNegativeButton("Keep", null).setPositiveButton("Delete") { _, _ ->
                            ReminderScheduler.cancel(this, alarm.id)
                            MasterDb(this).use { it.removeReminder(alarm.id) }
                            renderReminders()
                        }.show()
                }
            }
        } catch (_: Exception) { timing.setText(R.string.alarm_error) }
    }

    private fun addReminder() {
        val input = EditText(this).apply { hint = "Alarm name"; maxLines = 1; setPadding(dp(24), dp(16), dp(24), dp(16)) }
        val dialog = AlertDialog.Builder(this).setTitle("New alarm").setView(input).setNegativeButton("Cancel", null).setPositiveButton("Choose date", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isEmpty()) { input.error = "Enter a name"; return@setOnClickListener }
                dialog.dismiss()
                val selected = Calendar.getInstance()
                DatePickerDialog(this, { _, y, m, d ->
                    selected.set(y, m, d)
                    TimePickerDialog(this, { _, hour, minute ->
                        selected.set(Calendar.HOUR_OF_DAY, hour); selected.set(Calendar.MINUTE, minute)
                        selected.set(Calendar.SECOND, 0); selected.set(Calendar.MILLISECOND, 0)
                        if (selected.timeInMillis <= System.currentTimeMillis()) {
                            timing.setText(R.string.alarm_future)
                        } else {
                            try {
                                val reminder = MasterDb(this).use { it.addReminder(card.id, name, selected.timeInMillis) }
                                ReminderScheduler.schedule(this, reminder)
                                renderReminders()
                                if (Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } catch (_: Exception) { timing.setText(R.string.alarm_save_error) }
                        }
                    }, selected.get(Calendar.HOUR_OF_DAY), selected.get(Calendar.MINUTE), DateFormat.is24HourFormat(this)).show()
                }, selected.get(Calendar.YEAR), selected.get(Calendar.MONTH), selected.get(Calendar.DAY_OF_MONTH)).apply {
                    datePicker.minDate = System.currentTimeMillis() - 1000
                }.show()
            }
        }
        dialog.show()
    }

    override fun onPause() {
        if (::scanner.isInitialized) scanner.cancel()
        if (::card.isInitialized && card.securityCode.isNotEmpty()) toggleCode(false)
        super.onPause()
    }
    override fun onDestroy() { if (::scanner.isInitialized) scanner.close(); super.onDestroy() }
}
