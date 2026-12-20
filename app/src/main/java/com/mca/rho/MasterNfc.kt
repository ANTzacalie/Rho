package com.mca.rho

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.IsoDep
import android.nfc.tech.Ndef
import android.util.Base64
import androidx.appcompat.app.AlertDialog
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class TagScan(val uid: String, val technologies: String, val text: String, val ndef: String)

internal object TagReader {
    fun read(tag: Tag): TagScan {
        val ndef = Ndef.get(tag)
        var unreadable = false
        val message = try { ndef?.use { it.connect(); it.ndefMessage } }
        catch (error: TagLostException) { throw error }
        catch (_: IOException) { unreadable = true; null }
        catch (_: android.nfc.FormatException) { unreadable = true; null }
        val text = if (unreadable) "NDEF content unavailable; metadata only."
            else message?.records?.joinToString("\n", transform = ::describe).orEmpty()
        return TagScan(tag.id?.hex().orEmpty(), tag.techList.joinToString(", ") { it.substringAfterLast('.') },
            text, message?.toByteArray()?.let { Base64.encodeToString(it, Base64.NO_WRAP) }.orEmpty())
    }

    internal fun describe(record: NdefRecord): String {
        if (record.tnf == NdefRecord.TNF_WELL_KNOWN && record.type.contentEquals(NdefRecord.RTD_TEXT)) {
            val payload = record.payload
            if (payload.isEmpty()) return "Empty text record"
            val status = payload[0].toInt() and 0xff
            val offset = 1 + (status and 0x3f)
            if (offset > payload.size) return "Invalid text record"
            return payload.copyOfRange(offset, payload.size).toString(if (status and 0x80 == 0) Charsets.UTF_8 else Charsets.UTF_16)
        }
        record.toUri()?.let { return it.toString() }
        if (record.tnf == NdefRecord.TNF_MIME_MEDIA && record.type.toString(Charsets.US_ASCII).startsWith("text/")) {
            return record.payload.toString(Charsets.UTF_8)
        }
        return "${record.type.toString(Charsets.US_ASCII).ifBlank { "Binary record" }} (${record.payload.size} bytes)"
    }

    fun write(tag: Tag, bytes: ByteArray) {
        val ndef = Ndef.get(tag) ?: throw IOException("Use a tag already formatted as NDEF.")
        ndef.use {
            it.connect()
            if (!it.isWritable) throw IOException("This tag is read-only.")
            if (bytes.size > it.maxSize) throw IOException("This tag does not have enough space.")
            it.writeNdefMessage(NdefMessage(bytes))
        }
    }
}

/** Reader mode is active only while the scan prompt is visible; work stays off the main thread. */
internal class NfcScanController(private val activity: WalletActivity) {
    private val adapter = NfcAdapter.getDefaultAdapter(activity)
    private val executor = Executors.newSingleThreadExecutor()
    private var dialog: AlertDialog? = null
    private var token = 0
    private val busy = AtomicBoolean(false)

    fun <T> scan(title: String, message: String, read: (Tag) -> T, done: (T) -> Unit) {
        cancel()
        if (adapter == null || !adapter.isEnabled) {
            AlertDialog.Builder(activity).setTitle("NFC unavailable").setMessage(
                if (adapter == null) "This phone has no NFC reader. You can still use the camera, manual entry and QR codes."
                else "Turn on NFC in Android settings, then try again.")
                .setPositiveButton("OK", null).show()
            return
        }
        val current = token
        dialog = AlertDialog.Builder(activity).setTitle(title).setMessage(message)
            .setNegativeButton("Cancel", null).create().also {
                it.setOnDismissListener { if (current == token) cancel() }
                it.show()
            }
        try {
            adapter.enableReaderMode(activity, { tag ->
                if (!busy.compareAndSet(false, true)) return@enableReaderMode
                executor.execute {
                    val result = runCatching { read(tag) }
                    activity.runOnUiThread {
                        busy.set(false)
                        if (current == token && !activity.isFinishing && !activity.isDestroyed) {
                            result.fold(onSuccess = { value -> cancel(); done(value) }, onFailure = { error ->
                                dialog?.setMessage((error as? IOException)?.message ?: "Could not read this card or tag. Hold it still and try again.")
                            })
                        }
                    }
                }
            }, NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_NFC_F or
                NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS, null)
        } catch (_: Exception) {
            cancel()
            AlertDialog.Builder(activity).setMessage("NFC could not start. Check NFC settings and try again.").setPositiveButton("OK", null).show()
        }
    }

    fun payment(done: (CardScan) -> Unit) = scan("Read payment card", "Hold your own contactless card against the back of the phone until the scan finishes.", { tag ->
        val iso = IsoDep.get(tag) ?: throw IOException("This is not a supported contactless payment card.")
        iso.use { it.connect(); it.timeout = 2500; EmvReader(it::transceive).read() }
    }, done)

    fun cancel() {
        token++
        runCatching { adapter?.disableReaderMode(activity) }
        val old = dialog; dialog = null; old?.dismiss()
    }

    fun close() { cancel(); executor.shutdownNow() }
}
