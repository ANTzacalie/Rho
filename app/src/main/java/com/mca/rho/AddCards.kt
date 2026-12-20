package com.mca.rho

import android.content.ActivityNotFoundException
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.ImageButton
import android.widget.RadioGroup
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.graphics.toColorInt
import androidx.core.widget.doAfterTextChanged
import androidx.core.view.isVisible
import androidx.core.view.children
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import java.io.File

class AddCards : WalletActivity() {
    private lateinit var scanner: NfcScanController
    private lateinit var name: EditText
    private lateinit var number: EditText
    private lateinit var month: EditText
    private lateinit var year: EditText
    private lateinit var holder: EditText
    private lateinit var bank: EditText
    private lateinit var iban: EditText
    private lateinit var securityCode: EditText
    private lateinit var qrText: EditText
    private lateinit var status: TextView
    private lateinit var tagInfo: TextView
    private var kind = R.id.payment
    private val palette = listOf("#C5A3FF", "#97E3C6", "#92C9FF", "#FFB587", "#FFAFCF")
    private var color = palette.random()
    private lateinit var network: RadioGroup
    private var tag: TagScan? = null
    private var photo: Uri? = null
    private lateinit var photoScanner: CardPhotoScanner
    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { captured ->
        val uri = photo
        if (!captured || uri == null) {
            discardPhoto()
            return@registerForActivityResult
        }
        status.setText(R.string.reading_photo)
        photo = null
        photoScanner.read(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!authenticated) return
        scanner = NfcScanController(this)
        photoScanner = ViewModelProvider(this)[CardPhotoScanner::class.java]
        kind = savedInstanceState?.getInt("kind") ?: R.id.payment
        color = savedInstanceState?.getString("color") ?: color
        photo = savedInstanceState?.getString("photo")?.let(Uri::parse)
        savedInstanceState?.getString("tag_uid")?.let {
            tag = TagScan(it, savedInstanceState.getString("tag_tech").orEmpty(), savedInstanceState.getString("tag_text").orEmpty(), savedInstanceState.getString("tag_ndef").orEmpty())
        }
        setContentView(R.layout.add_cards)
        name = findViewById(R.id.cardName)
        number = findViewById(R.id.cardNumber)
        month = findViewById(R.id.cardExp_M)
        year = findViewById(R.id.cardExp_Y)
        securityCode = findViewById(R.id.cardCcv)
        holder = findViewById(R.id.cardHolder)
        bank = findViewById(R.id.bankName)
        iban = findViewById(R.id.cardIban)
        qrText = findViewById(R.id.qrText)
        status = findViewById(R.id.errorText)
        status.doAfterTextChanged { status.isVisible = !it.isNullOrEmpty() }
        tagInfo = findViewById(R.id.tagInfo)
        network = findViewById(R.id.network)
        listOf(R.id.visa to R.color.blue, R.id.masterCard to R.color.red, R.id.other to R.color.network_green)
            .forEach { (id, tint) ->
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                findViewById<TextView>(id).apply {
                    backgroundTintList = android.content.res.ColorStateList(states, intArrayOf(getColor(tint), Color.WHITE))
                    setTextColor(android.content.res.ColorStateList(states, intArrayOf(Color.WHITE, Color.BLACK)))
                }
            }
        number.doAfterTextChanged {
            val brand = CardValidation.network(CardValidation.normalizeNumber(it.toString()))
            findViewById<TextView>(R.id.other).text = if (brand == "American Express") "Amex" else getString(R.string.other)
            network.check(when {
                it.isNullOrEmpty() -> View.NO_ID
                brand == "Visa" -> R.id.visa
                brand == "Mastercard" -> R.id.masterCard
                else -> R.id.other
            })
        }
        val count = findViewById<TextView>(R.id.byteCount)
        qrText.doAfterTextChanged {
            val size = it.toString().toByteArray().size
            count.text = getString(R.string.bytes, size)
            count.setTextColor(getColor(if (size > 1200) R.color.coral else R.color.silver))
        }
        count.text = getString(R.string.bytes, 0)
        findViewById<View>(R.id.scanCard).setOnClickListener { scanner.payment(::fill) }
        findViewById<View>(R.id.camera).setOnClickListener { takePhoto() }
        findViewById<View>(R.id.scanTag).setOnClickListener {
            scanner.scan("Read NFC tag", "Hold a tag against the back of your phone.", TagReader::read) {
                tag = it
                showTag()
                status.setText(R.string.tag_read)
            }
        }
        showTag()
        setupColors()
        val selector = findViewById<RadioGroup>(R.id.cardKind)
        selector.setOnCheckedChangeListener { _, selected ->
            kind = selected
            scanner.cancel()
            status.text = ""
            listOf(R.id.paymentFields to R.id.payment, R.id.tagFields to R.id.tag, R.id.qrFields to R.id.qr)
                .forEach { (id, type) ->
                    val panel = findViewById<View>(id)
                    panel.isVisible = type == selected
                    if (panel.isVisible && panel.isLaidOut) {
                        panel.alpha = 0f
                        panel.animate().alpha(1f).setDuration(160).start()
                    }
                }
        }
        selector.check(kind)
        findViewById<View>(R.id.addCard).setOnClickListener { save() }
        findViewById<View>(R.id.goBack).setOnClickListener { finish() }
        photoScanner.result.observe(this) { result ->
            result?.fold(onSuccess = { scan ->
                if (scan.number.isEmpty() && scan.month.isEmpty()) status.setText(R.string.no_card_details)
                else fill(scan)
            }, onFailure = { status.setText(R.string.photo_error) })
            if (result != null) photoScanner.result.value = null
        }
        if (photoScanner.busy) status.setText(R.string.reading_photo)
    }

    private fun setupColors() {
        val choices = findViewById<LinearLayout>(R.id.colors)
        val descriptions = listOf(R.string.lilac, R.string.mint, R.string.sky, R.string.peach, R.string.rose)
        fun select(value: String) {
            color = value
            listOf(R.id.creditCard, R.id.tagFace, R.id.qrFace).forEach { findViewById<CardFace>(it).bind(value) }
            choices.children.forEachIndexed { index, view ->
                view.isSelected = palette[index] == value
                (view as ImageButton).setImageResource(if (view.isSelected) R.drawable.ic_check else 0)
            }
        }
        palette.forEachIndexed { index, hex ->
            val swatch = ImageButton(this).apply {
                contentDescription = getString(descriptions[index])
                background = android.graphics.drawable.InsetDrawable(GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(hex.toColorInt())
                }, dp(7))
                setOnClickListener { select(hex) }
            }
            choices.addView(swatch, LinearLayout.LayoutParams(dp(50), dp(50)))
        }
        select(color)
    }

    private fun showTag() {
        tagInfo.text = tag?.let { "UID: ${it.uid.ifEmpty { "Not supplied" }}\n${it.technologies}\n${it.text.ifBlank { "No readable NDEF records. Metadata only." }}" }
            ?: getString(R.string.tap_tag)
    }

    private fun fill(scan: CardScan) {
        if (scan.number.isNotEmpty()) number.setText(scan.number)
        if (scan.month.isNotEmpty()) month.setText(scan.month)
        if (scan.year.isNotEmpty()) year.setText(scan.year)
        if (scan.holder.isNotEmpty()) holder.setText(scan.holder)
        status.setText(R.string.check_details)
    }

    private fun takePhoto() {
        if (photoScanner.busy || photo != null) return
        try {
            val dir = File(cacheDir, "card_scans").apply { mkdirs() }
            val file = File.createTempFile("card-", ".jpg", dir)
            photo = FileProvider.getUriForFile(this, "$packageName.scans", file)
            camera.launch(photo!!)
        } catch (_: ActivityNotFoundException) {
            discardPhoto(); status.setText(R.string.no_camera)
        } catch (_: Exception) {
            discardPhoto(); status.setText(R.string.camera_error)
        }
    }

    private fun discardPhoto() {
        photo?.let { runCatching { contentResolver.delete(it, null, null) } }
        photo = null
    }

    private fun save() {
        if (photoScanner.busy) { status.setText(R.string.wait_for_photo); return }
        val label = name.text.toString().trim()
        if (label.isEmpty()) { name.requestFocus(); name.error = "Enter a name"; return }
        val card = when (kind) {
            R.id.payment -> {
                val pan = CardValidation.normalizeNumber(number.text.toString())
                if (!CardValidation.validNumber(pan)) { number.requestFocus(); number.error = "Enter a valid 12–19 digit card number"; return }
                if (!CardValidation.validExpiry(month.text.toString(), year.text.toString())) { month.requestFocus(); status.setText(R.string.expiry_error); return }
                val cvv = securityCode.text.toString()
                if (cvv.isNotEmpty() && !cvv.matches(Regex("[0-9]{3,4}"))) { securityCode.requestFocus(); securityCode.error = "Enter 3 or 4 digits, or leave it empty"; return }
                WalletCard(name = label, number = pan, month = month.text.toString().padStart(2, '0'), year = year.text.toString().takeLast(2),
                    holder = holder.text.toString().trim(), bank = bank.text.toString().trim(), network = when (network.checkedRadioButtonId) {
                        R.id.visa -> "Visa"
                        R.id.masterCard -> "Mastercard"
                        else -> if (CardValidation.network(pan) == "American Express") "American Express" else "Other"
                    }, iban = iban.text.toString().trim(), securityCode = cvv)
            }
            R.id.tag -> {
                val scanned = tag ?: run { status.setText(R.string.tag_required); return }
                WalletCard(name = label, kind = CardKind.NFC_TAG, text = scanned.text, tagId = scanned.uid, technologies = scanned.technologies, ndef = scanned.ndef)
            }
            else -> {
                val text = qrText.text.toString()
                if (text.isBlank() || text.toByteArray(Charsets.UTF_8).size > 1200) { qrText.requestFocus(); qrText.error = "Enter text up to 1,200 UTF-8 bytes"; return }
                WalletCard(name = label, kind = CardKind.QR_TEXT, text = text)
            }
        }
        try { MasterDb(this).use { it.insertCard(card.copy(color = color)) }; finish() }
        catch (_: Exception) { status.setText(R.string.save_error) }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        if (::network.isInitialized) network.check(savedInstanceState.getInt("network", View.NO_ID))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::network.isInitialized) outState.putInt("network", network.checkedRadioButtonId)
        outState.putString("color", color)
        outState.putInt("kind", kind); outState.putString("photo", photo?.toString())
        tag?.let { outState.putString("tag_uid", it.uid); outState.putString("tag_tech", it.technologies); outState.putString("tag_text", it.text); outState.putString("tag_ndef", it.ndef) }
    }

    override fun onPause() { if (::scanner.isInitialized) scanner.cancel(); super.onPause() }
    override fun onDestroy() {
        if (::scanner.isInitialized) scanner.close()
        if (isFinishing) discardPhoto()
        super.onDestroy()
    }
}
