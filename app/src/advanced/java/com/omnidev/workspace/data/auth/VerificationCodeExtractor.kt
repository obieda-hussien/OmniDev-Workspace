package com.omnidev.workspace.data.auth

import java.util.Locale

internal object VerificationCodeExtractor {
    private val latinKeywords = listOf("code", "verification", "verify", "otp", "one-time", "passcode")
    private val arabicKeywords = listOf("رمز", "كود", "تحقق")

    fun extract(subject: String?, body: String?): String? {
        if ((subject.isNullOrBlank()) && body.isNullOrBlank()) return null
        val bodyPrefix = body?.let { if (it.length <= 4000) it else it.substring(0, 4000) } ?: ""
        val text = (subject ?: "") + bodyPrefix
        if (text.isEmpty()) return null

        val textLower = text.lowercase(Locale.ROOT)
        val qualifying = linkedSetOf<String>()

        var i = 0
        while (i < text.length) {
            // Try candidate lengths 4..8 starting at i
            for (len in 4..8) {
                val end = i + len
                if (end > text.length) break
                val token = text.substring(i, end)
                if (isValidCandidate(token, i, end, text)) {
                    if (hasKeywordNear(text, textLower, i)) {
                        qualifying.add(token)
                    }
                }
            }
            i++
        }

        return if (qualifying.size == 1) qualifying.first() else null
    }

    private fun isValidCandidate(token: String, start: Int, end: Int, text: String): Boolean {
        if (token.length < 4 || token.length > 8) return false
        // A candidate is one token: a window that spans a space or punctuation ("is 123", " in 10")
        // is not a code and would otherwise crowd out the real one.
        if (!token.all { it.isLetterOrDigit() }) return false
        // boundary: not part of longer word/number
        if (start > 0 && isAlnum(text[start - 1])) return false
        if (end < text.length && isAlnum(text[end])) return false

        val allDigits = token.all { it.isDigit() }
        if (allDigits) {
            // ignore any 4-digit candidate between 1900 and 2100 (year)
            if (token.length == 4) {
                val year = token.toIntOrNull()
                if (year != null && year in 1900..2100) return false
            }
            return true
        }
        // letters and digits containing at least one digit and one letter
        val hasDigit = token.any { it.isDigit() }
        val hasLetter = token.any { it.isLetter() }
        if (hasDigit && hasLetter) return true
        return false
    }

    private fun isAlnum(c: Char): Boolean = c.isLetterOrDigit()

    private fun hasKeywordNear(text: String, textLower: String, candPos: Int): Boolean {
        // check latin keywords in textLower
        for (kw in latinKeywords) {
            var from = 0
            while (true) {
                val idx = textLower.indexOf(kw, from)
                if (idx < 0) break
                if (kotlin.math.abs(idx - candPos) <= 80) return true
                from = idx + 1
            }
        }
        // check arabic keywords in text
        for (kw in arabicKeywords) {
            var from = 0
            while (true) {
                val idx = text.indexOf(kw, from)
                if (idx < 0) break
                if (kotlin.math.abs(idx - candPos) <= 80) return true
                from = idx + 1
            }
        }
        return false
    }
}
