package com.mca.rho

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The key never leaves Android Keystore. Only authenticated ciphertext goes into SQLite. */
internal class CardCipher {
    private fun key(): SecretKey = synchronized(CardCipher::class.java) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("rho.wallet.v2", null) as? SecretKey) ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        ).apply {
            init(KeyGenParameterSpec.Builder("rho.wallet.v2", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    fun encrypt(value: String, identity: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(identity.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    fun decrypt(value: String, identity: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        require(bytes.size >= 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.updateAAD(identity.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
    }
}

data class CardReminder(val id: Long, val cardId: String, val name: String, val time: Long, val reached: Boolean = false)

class MasterDb(context: Context) : SQLiteOpenHelper(context.applicationContext, "cardStorage.db", null, 2) {
    private val cipher = CardCipher()

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE wallet_cards (id TEXT PRIMARY KEY, data TEXT NOT NULL)")
        db.execSQL("""CREATE TABLE reminders (
            id INTEGER PRIMARY KEY AUTOINCREMENT, card_id TEXT NOT NULL REFERENCES wallet_cards(id) ON DELETE CASCADE,
            name TEXT NOT NULL, time INTEGER NOT NULL, reached INTEGER NOT NULL DEFAULT 0)""")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            onCreate(db)
            db.query("main", null, null, null, null, null, null).use { cursor ->
                fun field(name: String) = cursor.getString(cursor.getColumnIndexOrThrow(name)).orEmpty()
                while (cursor.moveToNext()) {
                    val card = WalletCard(
                        id = field("CARD_ID").ifBlank { UUID.randomUUID().toString() }, name = field("CARD_NAME"),
                        number = field("CARD_NUMBER"), month = field("EXP_DATE_M"), year = field("EXP_DATE_Y"),
                        holder = field("CARD_HOLDER"), bank = field("BANK_NAME"), iban = field("IBAN"),
                        network = when (field("CIP_TYPE")) { "1" -> "Visa"; "2" -> "Mastercard"; else -> "Other" },
                        color = field("BG_COLOR").ifBlank { "#C5A3FF" }, securityCode = field("CCV")
                    )
                    insert(db, card)
                }
            }
            // Obsolete transaction counters are not needed by the local card holder.
            db.execSQL("DROP TABLE main")
        }
    }

    private fun insert(db: SQLiteDatabase, card: WalletCard) {
        val json = JSONObject().apply {
            put("name", card.name); put("kind", card.kind.name); put("number", card.number)
            put("month", card.month); put("year", card.year); put("holder", card.holder)
            put("bank", card.bank); put("network", card.network); put("iban", card.iban)
            put("text", card.text); put("tagId", card.tagId); put("technologies", card.technologies)
            put("ndef", card.ndef); put("color", card.color); put("securityCode", card.securityCode)
        }
        db.insertOrThrow("wallet_cards", null, ContentValues().apply {
            put("id", card.id); put("data", cipher.encrypt(json.toString(), card.id))
        })
    }

    fun insertCard(card: WalletCard) = insert(writableDatabase, card)

    private fun readCard(cursor: Cursor): WalletCard {
        val id = cursor.getString(0)
        val json = JSONObject(cipher.decrypt(cursor.getString(1), id))
        return WalletCard(id, json.getString("name"), CardKind.valueOf(json.getString("kind")),
            json.optString("number"), json.optString("month"), json.optString("year"), json.optString("holder"),
            json.optString("bank"), json.optString("network"), json.optString("iban"), json.optString("text"),
            json.optString("tagId"), json.optString("technologies"), json.optString("ndef"), json.optString("color", "#C5A3FF"), json.optString("securityCode"))
    }

    fun retrieveAllCards(): List<WalletCard> = readableDatabase.query("wallet_cards", arrayOf("id", "data"),
        null, null, null, null, "rowid DESC").use { cursor -> buildList { while (cursor.moveToNext()) add(readCard(cursor)) } }

    fun retrieveCard(id: String): WalletCard? = readableDatabase.query("wallet_cards", arrayOf("id", "data"),
        "id=?", arrayOf(id), null, null, null).use { if (it.moveToFirst()) readCard(it) else null }

    fun removeCard(id: String) { writableDatabase.delete("wallet_cards", "id=?", arrayOf(id)) }

    fun addReminder(cardId: String, name: String, time: Long): CardReminder {
        val id = writableDatabase.insertOrThrow("reminders", null, ContentValues().apply {
            put("card_id", cardId); put("name", cipher.encrypt(name, "reminder:$cardId:$time")); put("time", time)
        })
        return CardReminder(id, cardId, name, time)
    }

    fun reminders(cardId: String? = null): List<CardReminder> = readableDatabase.query("reminders", null,
        if (cardId == null) null else "card_id=?", cardId?.let { arrayOf(it) }, null, null, "time ASC").use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val id = cursor.getLong(cursor.getColumnIndexOrThrow("id"))
                val card = cursor.getString(cursor.getColumnIndexOrThrow("card_id"))
                val time = cursor.getLong(cursor.getColumnIndexOrThrow("time"))
                val name = cipher.decrypt(cursor.getString(cursor.getColumnIndexOrThrow("name")), "reminder:$card:$time")
                add(CardReminder(id, card, name, time, cursor.getInt(cursor.getColumnIndexOrThrow("reached")) != 0))
            }
        }
    }

    fun markReached(id: Long) {
        writableDatabase.update("reminders", ContentValues().apply { put("reached", 1) }, "id=?", arrayOf(id.toString()))
    }

    fun removeReminder(id: Long) { writableDatabase.delete("reminders", "id=?", arrayOf(id.toString())) }
}
