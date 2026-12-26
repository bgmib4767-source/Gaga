package com.jarvis.assistant.tools

import java.util.Locale

object PhoneControlSafety {

    private val blockedPackageKeywords = listOf(
        "bank", "banking", "pay", "wallet", "upi", "bhim", "phonepe", "paytm",
        "paypal", "venmo", "zelle", "cashapp", "squareup.cash", "stripe",
        "revolut", "wise", "transferwise", "chase", "bankofamerica", "wellsfargo",
        "citibank", "capitalone", "americanexpress", "discover", "hdfc", "icici",
        "sbi", "axis", "kotak", "cred", "gpay", "paisa", "nbu.paisa", "robinhood",
        "coinbase", "binance", "kraken", "fidelity", "schwab", "vanguard"
    )

    private val blockedAppLabelKeywords = listOf(
        "bank", "banking", "gpay", "google pay", "google wallet", "apple pay",
        "phonepe", "paytm", "bhim", "paypal", "venmo", "zelle", "cash app",
        "chase", "wells fargo", "bank of america", "citibank", "capital one",
        "hdfc", "icici", "sbi", "kotak", "axis mobile", "yono", "netbanking"
    )

    private val sensitiveInputKeywords = listOf(
        "password", "passcode", "pin", "otp", "cvv", "cvc", "security code",
        "card number", "credit card", "debit card", "expir", "routing number",
        "account number", "ssn", "social security", "secret"
    )

    private val riskyActionKeywords = listOf(
        "send", "delete", "remove", "erase", "buy", "purchase", "order",
        "book", "pay", "transfer", "checkout", "place order", "confirm payment",
        "submit payment", "uninstall"
    )

    fun isBlockedPackage(packageName: String?): Boolean {
        val pkg = packageName?.lowercase(Locale.ENGLISH)?.trim().orEmpty()
        if (pkg.isEmpty()) return false
        if (pkg == "com.android.vending" || pkg == "com.jarvis.assistant") return false
        return blockedPackageKeywords.any { keyword ->
            pkg.contains(".$keyword") || pkg.contains("${keyword}.") || pkg.endsWith(keyword)
        }
    }

    fun isBlockedAppQuery(appNameOrPkg: String): Boolean {
        val q = appNameOrPkg.lowercase(Locale.ENGLISH).trim()
        if (q.isEmpty()) return false
        return blockedAppLabelKeywords.any { q.contains(it) } || isBlockedPackage(q)
    }

    fun isSensitiveFieldLabel(label: String?): Boolean {
        val lower = label?.lowercase(Locale.ENGLISH)?.trim().orEmpty()
        if (lower.isEmpty()) return false
        return sensitiveInputKeywords.any { lower.contains(it) }
    }

    fun looksLikeCardOrPinSecret(text: String): Boolean {
        val trimmed = text.trim()
        val digitsOnly = trimmed.filter { it.isDigit() }
        // Block 13-19 digit strings passing Luhn or formatted like payment cards.
        if (digitsOnly.length in 13..19 && trimmed.all { it.isDigit() || it == ' ' || it == '-' }) {
            if (passesLuhn(digitsOnly)) return true
        }
        return false
    }

    fun isRiskyActionLabel(label: String?): Boolean {
        val lower = label?.lowercase(Locale.ENGLISH)?.trim().orEmpty()
        if (lower.isEmpty()) return false
        return riskyActionKeywords.any { keyword ->
            Regex("\\b${Regex.escape(keyword)}\\b").containsMatchIn(lower)
        }
    }

    private fun passesLuhn(digits: String): Boolean {
        var sum = 0
        var alternate = false
        for (i in digits.length - 1 downTo 0) {
            var n = digits[i] - '0'
            if (alternate) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            alternate = !alternate
        }
        return sum % 10 == 0
    }
}
