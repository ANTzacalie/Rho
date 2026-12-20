package com.mca.rho

import java.time.YearMonth
import java.util.UUID

enum class CardKind { PAYMENT, NFC_TAG, QR_TEXT }

data class WalletCard(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val kind: CardKind = CardKind.PAYMENT,
    val number: String = "",
    val month: String = "",
    val year: String = "",
    val holder: String = "",
    val bank: String = "",
    val network: String = "Other",
    val iban: String = "",
    val text: String = "",
    val tagId: String = "",
    val technologies: String = "",
    val ndef: String = "",
    val color: String = "#C5A3FF",
    val securityCode: String = ""
)

data class CardScan(val number: String = "", val month: String = "", val year: String = "", val holder: String = "")

object CardValidation {
    fun normalizeNumber(value: String): String = value.replace(" ", "").replace("-", "")

    fun validNumber(value: String): Boolean {
        val digits = normalizeNumber(value)
        if (digits.length !in 12..19 || digits.any { it !in '0'..'9' } || digits.all { it == '0' }) return false
        return digits.reversed().mapIndexed { index, char ->
            val n = char - '0'
            if (index % 2 == 0) n else (n * 2).let { if (it > 9) it - 9 else it }
        }.sum() % 10 == 0
    }

    fun validExpiry(month: String, year: String, now: YearMonth = YearMonth.now()): Boolean {
        if (!month.matches(Regex("[0-9]{1,2}")) || !year.matches(Regex("[0-9]{2}|[0-9]{4}"))) return false
        val m = month.toInt()
        val y = year.toInt().let { if (year.length == 2) 2000 + it else it }
        return m in 1..12 && y in now.year..2099 && !YearMonth.of(y, m).isBefore(now)
    }

    fun network(number: String): String = when {
        number.startsWith("4") -> "Visa"
        number.take(2).toIntOrNull() in 51..55 || number.take(4).toIntOrNull() in 2221..2720 -> "Mastercard"
        number.startsWith("34") || number.startsWith("37") -> "American Express"
        else -> "Other"
    }
}

/** Extract only PAN and expiry from OCR. Never infer a CVV from nearby digits. */
object CardTextParser {
    fun parse(text: String): CardScan {
        val plain = Regex("(?<![0-9])[0-9]{12,19}(?![0-9])").findAll(text).map { it.value }
        val grouped = Regex("[0-9]+(?:[ -]+[0-9]+)+").findAll(text).flatMap { match ->
            val groups = match.value.split(Regex("[ -]+"))
            sequence {
                for (start in groups.indices) {
                    var candidate = ""
                    for (end in start until groups.size) {
                        candidate += groups[end]
                        if (candidate.length > 19) break
                        if (candidate.length >= 12) yield(candidate)
                    }
                }
            }
        }
        val number = (plain + grouped).firstOrNull(CardValidation::validNumber).orEmpty()
        val expiry = Regex("(?<![0-9])(0[1-9]|1[0-2])\\s*[/.-]\\s*([0-9]{4}|[0-9]{2})(?![0-9])").find(text)
        return CardScan(number, expiry?.groupValues?.get(1).orEmpty(), expiry?.groupValues?.get(2)?.takeLast(2).orEmpty())
    }
}
