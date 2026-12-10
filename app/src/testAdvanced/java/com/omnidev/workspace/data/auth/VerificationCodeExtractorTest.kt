package com.omnidev.workspace.data.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VerificationCodeExtractorTest {
    @Test
    fun plainEnglishCode() {
        val text = "Your verification code is 123456"
        assertEquals("123456", VerificationCodeExtractor.extract(text, null))
    }

    @Test
    fun arabicKeywordCase() {
        val text = "رمز التحقق الخاص بك هو 654321"
        assertEquals("654321", VerificationCodeExtractor.extract(text, null))
    }

    @Test
    fun codeSeparatedBySpaceIsNotOneCandidate() {
        // "123 456" is not one candidate; neither token is a valid contiguous candidate in that form
        val text = "Your code is 123 456"
        assertNull(VerificationCodeExtractor.extract(text, null))
    }

    @Test
    fun twoDifferentQualifyingCodesReturnNull() {
        val text = "Use code 111111 or code 222222"
        assertNull(VerificationCodeExtractor.extract(text, null))
    }

    @Test
    fun bodyWithNoKeywordReturnsNull() {
        val text = "Here is your number 123456"
        assertNull(VerificationCodeExtractor.extract(text, null))
    }

    @Test
    fun yearOnlyBodyReturnsNull() {
        val text = "The year is 2025 and this code note says nothing else relevant"
        assertNull(VerificationCodeExtractor.extract(text, null))
    }

    @Test
    fun nullBodyReturnsNull() {
        assertNull(VerificationCodeExtractor.extract(null, null))
    }

    @Test
    fun longerDigitRunNotMatching() {
        val text = "Your code is 123456789"
        assertNull(VerificationCodeExtractor.extract(text, null))
    }

    @Test
    fun alphanumericCodeSurvivesWordsAroundIt() {
        val text = "Your code: AB12CD expires in 10 minutes"
        assertEquals("AB12CD", VerificationCodeExtractor.extract(text, null))
    }

    @Test
    fun wordsAroundDigitsAreNotCandidates() {
        // "is 123" and " in 10" are windows across a space, never codes
        val text = "Your code is 123 456"
        assertNull(VerificationCodeExtractor.extract(text, null))
    }
}
