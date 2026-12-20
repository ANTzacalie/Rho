package com.mca.rho

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.nfc.NdefRecord
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.core.content.FileProvider
import androidx.lifecycle.Observer
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class WalletIntegrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private var ownsDatabase = false

    @Before fun setup() {
        org.junit.Assume.assumeFalse("Use a fresh test installation", context.getDatabasePath("cardStorage.db").exists())
        ownsDatabase = true
        AppSession.unlocked = true
    }

    @After fun cleanup() {
        if (ownsDatabase) context.deleteDatabase("cardStorage.db")
        AppSession.unlocked = false
    }

    @Test fun migratesLegacyCardsAndEncryptsDetails() {
        val path = context.getDatabasePath("cardStorage.db").apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            db.execSQL("""CREATE TABLE main (CARD_ID TEXT, CARD_NAME TEXT, BANK_NAME TEXT, CARD_NUMBER TEXT,
                EXP_DATE_M TEXT, EXP_DATE_Y TEXT, CCV TEXT, CARD_HOLDER TEXT, CIP_TYPE TEXT, IBAN TEXT,
                BG_COLOR TEXT, CARD_ATC TEXT)""")
            db.insertOrThrow("main", null, ContentValues().apply {
                put("CARD_ID", "legacy-id"); put("CARD_NAME", "Legacy card"); put("BANK_NAME", "Test bank")
                put("CARD_NUMBER", "4111111111111111"); put("EXP_DATE_M", "12"); put("EXP_DATE_Y", "29")
                put("CCV", "123"); put("CARD_HOLDER", "Test Holder"); put("CIP_TYPE", "1")
                put("IBAN", ""); put("BG_COLOR", "#C5A3FF"); put("CARD_ATC", "0")
            })
            db.version = 1
        }
        MasterDb(context).use { db ->
            val card = db.retrieveCard("legacy-id")!!
            assertEquals("4111111111111111", card.number)
            assertEquals("Legacy card", card.name)
            assertEquals("Visa", card.network)
            assertEquals("123", card.securityCode)
            db.readableDatabase.rawQuery("SELECT data FROM wallet_cards", null).use {
                assertTrue(it.moveToFirst())
                assertFalse(it.getString(0).contains("4111111111111111"))
                assertFalse(it.getString(0).contains("Legacy card"))
            }
            db.readableDatabase.rawQuery("SELECT name FROM sqlite_master WHERE name='main'", null).use { assertEquals(0, it.count) }
        }
        val bytes = path.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(bytes.contains("4111111111111111"))
        assertFalse(bytes.contains("Test Holder"))
    }

    @Test fun persistsAllCardKindsAndCascadesAlarmDeletion() {
        val cards = listOf(WalletCard(name = "Payment", number = "4111111111111111", month = "12", year = "29", securityCode = "123"),
            WalletCard(name = "Tag", kind = CardKind.NFC_TAG, tagId = "0102", technologies = "NfcA, Ndef", text = "Hello"),
            WalletCard(name = "QR", kind = CardKind.QR_TEXT, text = "Salut, România!"))
        MasterDb(context).use { db ->
            cards.forEach(db::insertCard)
            val reminder = db.addReminder(cards[0].id, "Test alarm", System.currentTimeMillis() + 600000)
            ReminderScheduler.schedule(context, reminder)
            ReminderScheduler.cancel(context, reminder.id)
        }
        MasterDb(context).use { db ->
            assertEquals(cards.toSet(), db.retrieveAllCards().toSet())
            assertEquals("Test alarm", db.reminders(cards[0].id).single().name)
            db.removeCard(cards[0].id)
            assertTrue(db.reminders().isEmpty())
            assertNull(db.retrieveCard(cards[0].id))
        }
    }

    @Test fun qrRoundTripsUnicodeAndPreservesWhitespace() {
        val text = "  Bună!\nhttps://example.com/ρho?x=1  "
        val bitmap = QrCodes.bitmap(text)
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val decoded = MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bitmap.width, bitmap.height, pixels))))
        assertEquals(text, decoded.text)
    }

    @Test fun decodesNdefUtf8Utf16AndUriWithoutOpeningLinks() {
        assertEquals("Bună", TagReader.describe(NdefRecord.createTextRecord("ro", "Bună")))
        val payload = byteArrayOf(0x82.toByte()) + "en".toByteArray() + "Hello".toByteArray(Charsets.UTF_16)
        assertEquals("Hello", TagReader.describe(NdefRecord(NdefRecord.TNF_WELL_KNOWN, NdefRecord.RTD_TEXT, byteArrayOf(), payload)))
        assertEquals("https://example.com", TagReader.describe(NdefRecord.createUri("https://example.com")))
        assertEquals("Invalid text record", TagReader.describe(NdefRecord(NdefRecord.TNF_WELL_KNOWN, NdefRecord.RTD_TEXT, byteArrayOf(), byteArrayOf(10))))
    }

    @Test fun savesQrThroughTheFormAndRestoresFieldsAfterRotation() {
        ActivityScenario.launch(AddCards::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<View>(R.id.qr).performClick()
                activity.findViewById<EditText>(R.id.cardName).setText("My QR")
                activity.findViewById<EditText>(R.id.qrText).setText("test QR text")
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                assertEquals("My QR", activity.findViewById<EditText>(R.id.cardName).text.toString())
                assertEquals("test QR text", activity.findViewById<EditText>(R.id.qrText).text.toString())
                assertEquals(R.id.qr, activity.findViewById<RadioGroup>(R.id.cardKind).checkedRadioButtonId)
                activity.findViewById<Button>(R.id.addCard).performClick()
            }
        }
        val saved = MasterDb(context).use { it.retrieveAllCards().single() }
        assertEquals(CardKind.QR_TEXT, saved.kind)
        assertEquals("test QR text", saved.text)
        ActivityScenario.launch<CardActivity>(Intent(context, CardActivity::class.java).putExtra("card_id", saved.id)).use { scenario ->
            scenario.onActivity { activity -> assertFalse(activity.isFinishing) }
        }
    }

    @Test fun recognizesCardPhotoOnDeviceAndDeletesTemporaryImage() {
        val bitmap = Bitmap.createBitmap(1600, 900, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { drawColor(Color.WHITE) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 70f; typeface = android.graphics.Typeface.MONOSPACE }
        canvas.drawText("TEST CARD", 100f, 160f, paint)
        canvas.drawText("4111 1111 1111 1111", 100f, 360f, paint)
        canvas.drawText("VALID THRU 12/29", 100f, 560f, paint)
        val dir = File(context.cacheDir, "card_scans").apply { mkdirs() }
        val file = File(dir, "ocr-test.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.scans", file)
        val finished = CountDownLatch(1)
        var output: Result<CardScan>? = null
        lateinit var scanner: CardPhotoScanner
        val observer = Observer<Result<CardScan>?> { if (it != null) { output = it; finished.countDown() } }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            scanner = CardPhotoScanner(context.applicationContext as Application)
            scanner.result.observeForever(observer)
            scanner.read(uri)
        }
        assertTrue("OCR timed out", finished.await(30, TimeUnit.SECONDS))
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        assertEquals(CardScan("4111111111111111", "12", "29"), output!!.getOrThrow())
        assertFalse("Temporary card photo should be deleted", file.exists())
        InstrumentationRegistry.getInstrumentation().runOnMainSync { scanner.result.removeObserver(observer) }
    }

    @Test fun walletShowsOnlyLastFourAndLongPressRequiresConfirmation() {
        val card = WalletCard(name = "Daily", number = "4111111111111111", network = "Visa")
        MasterDb(context).use { it.insertCard(card) }
        ActivityScenario.launch(UserActivity::class.java).use { scenario ->
            val ready = CountDownLatch(1)
            scenario.onActivity { activity ->
                val list = activity.findViewById<RecyclerView>(R.id.cardHolder)
                if (list.childCount > 0) ready.countDown()
                else list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
                    override fun onChildViewAttachedToWindow(view: View) = ready.countDown()
                    override fun onChildViewDetachedFromWindow(view: View) = Unit
                })
            }
            assertTrue("Wallet row did not load", ready.await(5, TimeUnit.SECONDS))
            scenario.onActivity { activity ->
                val row = activity.findViewById<View>(R.id.cardSurface)
                assertEquals(activity.getString(R.string.payment_summary, "Visa", "1111"),
                    row.findViewById<TextView>(R.id.cardSubtitle).text.toString())
                assertTrue(row.performLongClick())
            }
            scenario.onActivity { activity ->
                val cancel = WindowInspector.getGlobalWindowViews()
                    .firstNotNullOf { it.findViewById<Button>(android.R.id.button2) }
                assertEquals(activity.getString(R.string.cancel), cancel.text.toString())
                cancel.performClick()
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            assertNotNull(MasterDb(context).use { it.retrieveCard(card.id) })
        }
    }

    @Test fun paymentEditorRestoresNetworkAndColorAndMasksCvvOnReturn() {
        ActivityScenario.launch(AddCards::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<EditText>(R.id.cardName).setText("Daily")
                activity.findViewById<EditText>(R.id.cardNumber).setText("4111111111111111")
                activity.findViewById<EditText>(R.id.cardExp_M).setText("12")
                activity.findViewById<EditText>(R.id.cardExp_Y).setText("39")
                activity.findViewById<EditText>(R.id.cardCcv).setText("123")
                assertEquals(R.id.visa, activity.findViewById<RadioGroup>(R.id.network).checkedRadioButtonId)
                activity.findViewById<ViewGroup>(R.id.colors).getChildAt(1).performClick()
                activity.findViewById<View>(R.id.tag).performClick()
                activity.findViewById<View>(R.id.payment).performClick()
            }
            scenario.recreate()
            scenario.onActivity { it.findViewById<Button>(R.id.addCard).performClick() }
        }
        val card = MasterDb(context).use { it.retrieveAllCards().single() }
        assertEquals("#97E3C6", card.color)
        assertEquals("Visa", card.network)
        ActivityScenario.launch<CardActivity>(Intent(context, CardActivity::class.java).putExtra("card_id", card.id)).use { scenario ->
            scenario.onActivity {
                it.findViewById<View>(R.id.toggleCode).performClick()
                assertEquals("123", it.findViewById<android.widget.TextView>(R.id.cardCcv).text.toString())
            }
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            scenario.onActivity {
                assertEquals(it.getString(R.string.masked), it.findViewById<android.widget.TextView>(R.id.cardCcv).text.toString())
            }
        }
    }
}
