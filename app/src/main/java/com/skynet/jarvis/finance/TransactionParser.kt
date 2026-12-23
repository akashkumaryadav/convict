/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.finance

data class ParsedTxn(
    val amount: Double,
    val isDebit: Boolean,
    val merchant: String,
    val category: String,
    val raw: String,
)

/**
 * Parses Indian bank SMS / UPI notifications, e.g.
 *  "Rs.450.00 debited from A/c XX1234 on 23-12-26 to VPA swiggy@icici. Ref 1234"
 *  "You paid ₹120 to Sharma General Store"
 *  "INR 2,000.00 credited to your a/c XX9876"
 * Pure Kotlin — unit-tested in TransactionParserTest.
 */
object TransactionParser {
    private val ic = RegexOption.IGNORE_CASE
    private val amount = Regex("(?:rs\\.?|inr|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", ic)
    private val debit = Regex("\\b(debited|spent|paid|sent|withdrawn|purchase|deducted|debit)\\b", ic)
    private val credit = Regex("\\b(credited|received|refund(?:ed)?|deposited|credit(?!\\s*card))\\b", ic)
    private val noise = Regex("\\b(otp|one time password|requested|request|due|reminder|offer|cashback upto|win|e-?mandate.*will be)\\b", ic)
    private val vpa = Regex("(?:vpa|upi)[\\s:-]*([\\w.\\-]+@[\\w]+)", ic)
    private val merchantAfter = Regex(
        "\\b(?:at|to|towards|for|paid to|sent to)\\s+([A-Za-z0-9@&'._ -]{2,40}?)(?=\\s+(?:on|ref|upi|via|using|avl|bal|txn|from|is|has|a/c)\\b|[.,;(]|$)",
        ic
    )

    private val categoryKeywords = linkedMapOf(
        "food" to listOf("swiggy", "zomato", "restaurant", "cafe", "dominos", "domino", "pizza", "mcdonald", "kfc", "starbucks", "burger", "biryani", "eatsure", "chaayos", "haldiram"),
        "groceries" to listOf("blinkit", "zepto", "bigbasket", "instamart", "dmart", "grocery", "kirana", "general store", "supermarket", "jiomart", "more retail", "reliance fresh"),
        "travel" to listOf("uber", "ola", "rapido", "irctc", "metro", "fuel", "petrol", "hpcl", "bpcl", "indianoil", "iocl", "indigo", "airindia", "makemytrip", "redbus", "fastag"),
        "shopping" to listOf("amazon", "flipkart", "myntra", "ajio", "meesho", "nykaa", "croma", "decathlon", "tatacliq"),
        "bills" to listOf("airtel", "jio", "vodafone", "vi ", "electricity", "bescom", "tata power", "adani", "recharge", "broadband", "gas", "water", "insurance"),
        "entertainment" to listOf("netflix", "spotify", "prime", "hotstar", "bookmyshow", "pvr", "inox", "youtube", "sonyliv", "zee5"),
        "health" to listOf("pharmacy", "apollo", "1mg", "pharmeasy", "netmeds", "hospital", "clinic", "medical", "chemist", "diagnostic"),
    )

    fun parse(text: String): ParsedTxn? {
        val t = text.replace('\n', ' ')
        if (noise.containsMatchIn(t)) return null
        val amt = amount.find(t)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull() ?: return null
        if (amt <= 0) return null

        val d = debit.find(t)
        val c = credit.find(t)
        val isDebit = when {
            d != null && c != null -> d.range.first < c.range.first // "debited ... credited to beneficiary"
            d != null -> true
            c != null -> false
            else -> return null
        }

        val merchant = (vpa.find(t)?.groupValues?.get(1)
            ?: merchantAfter.findAll(t).map { it.groupValues[1].trim() }
                .firstOrNull { m -> !m.matches(Regex("(?i)(your|a/c|ac|account|xx\\d+).*")) })
            ?.trim()?.take(40)
            ?: "unknown"

        return ParsedTxn(amt, isDebit, merchant, categorize(merchant, t), t.take(500))
    }

    fun categorize(merchant: String, text: String): String {
        val hay = "$merchant $text".lowercase()
        // Keyword must start at a word boundary: "ola" shouldn't match "cola", "prime" shouldn't match "supreme".
        return categoryKeywords.entries.firstOrNull { (_, keys) ->
            keys.any { Regex("(^|[^a-z0-9])${Regex.escape(it)}").containsMatchIn(hay) }
        }?.key ?: "other"
    }
}
