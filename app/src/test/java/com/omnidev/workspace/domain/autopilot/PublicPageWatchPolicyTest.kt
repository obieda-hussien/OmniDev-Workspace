package com.omnidev.workspace.domain.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicPageWatchPolicyTest {
    private val validBodyV1 = "Product Widget Alpha is currently in stock for USD 49.99 with free shipping."
    private val validBodyV2 = "Product Widget Alpha is currently in stock for USD 39.99 with free shipping."
    private val minIntervalMs = 60_000L

    @Test
    fun acceptsPublicHttpsUrlWithQueryStringAndBoundaryLength() {
        assertTrue(PublicPageWatchPolicy.acceptsTarget("https://example.com/product?id=42&currency=USD"))
        assertTrue(PublicPageWatchPolicy.acceptsTarget("https://shop.example.co.uk:8443/item?q=phone"))
        assertTrue(PublicPageWatchPolicy.acceptsTarget("https://123.example.com/deals?page=2"))

        val prefix = "https://example.com/item?p="
        val maxLenUrl = prefix + "a".repeat(2048 - prefix.length)
        assertEquals(2048, maxLenUrl.length)
        assertTrue(PublicPageWatchPolicy.acceptsTarget(maxLenUrl))
        assertFalse(PublicPageWatchPolicy.acceptsTarget(maxLenUrl + "a"))
    }

    @Test
    fun rejectsLocalhostLocalAndPrivateNetworkTargets() {
        val rejected = listOf(
            "https://localhost/status",
            "https://sub.localhost/status",
            "localhost",
            "https://127.0.0.1/admin",
            "https://10.1.2.3/metrics",
            "https://192.168.1.1/router",
            "https://172.16.5.4/internal",
            "https://172.31.255.254/internal",
            "https://169.254.1.1/latest/meta-data",
            "https://printer.local/ink",
            "https://printer.local./ink",
            "https://service.internal/status",
            "https://intranet.corp/status",
            "https://printer.lan/ink",
            "https://nas.home/status",
            "https://router.localdomain/status",
            "https://watch.test/status",
            "https://x.invalid/status",
            "https://secret.onion/status",
            "::1",
            "[::1]",
            "https://::1/status",
            "https://[::1]/status",
            "https://[fc00::1]/status",
            "https://[fd12:3456::1]/status",
            "https://[fe80::1]/status",
            "https://[::ffff:127.0.0.1]/status"
        )
        for (target in rejected) {
            assertFalse("Expected rejection for $target", PublicPageWatchPolicy.acceptsTarget(target))
        }
    }

    @Test
    fun rejectsBareIpLiteralsPlainHttpUserinfoAndFragments() {
        val rejected = listOf(
            "93.184.216.34",
            "https://93.184.216.34/page",
            "https://2130706433/page",
            "https://127.1/page",
            "https://[2606:4700:4700::1111]/page",
            "http://example.com/price",
            "ftp://example.com/price",
            "https://user:pass@example.com/price",
            "https://user@example.com/price",
            "https://@example.com/price",
            "https://example.com/price#section",
            "https://example.com/price#"
        )
        for (target in rejected) {
            assertFalse("Expected rejection for $target", PublicPageWatchPolicy.acceptsTarget(target))
        }
    }

    @Test
    fun normalizeCollapsesWhitespaceTrimsAndCapsAndDigestIsHexSha256() {
        val normalized = PublicPageWatchPolicy.normalize("  alpha \t beta\n\n  gamma  ")
        assertEquals("alpha beta gamma", normalized)

        val oversized = "x".repeat(25_000)
        assertEquals(20_000, PublicPageWatchPolicy.normalize(oversized).length)

        val hash = PublicPageWatchPolicy.digest(normalized)
        assertEquals(64, hash.length)
        assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(hash, PublicPageWatchPolicy.digest(normalized))
    }

    @Test
    fun whitespaceOnlyDifferencesStayUnchanged() {
        val initial = PublicPageWatchPolicy.evaluate(
            baseline = null,
            body = validBodyV1,
            nowMs = 100_000L,
            localHour = 12,
            minimumIntervalMs = minIntervalMs,
            quietHours = null
        )
        assertEquals(Decision.Result.Unchanged, initial.result)
        assertFalse(initial.pageChanged)
        val baseline = initial.baseline
        assertNotNull(baseline)

        val reformatted = "  Product   Widget\tAlpha\nis   currently in stock\r\nfor   USD 49.99   with free shipping.  "
        val repeated = PublicPageWatchPolicy.evaluate(
            baseline = baseline,
            body = reformatted,
            nowMs = 200_000L,
            localHour = 12,
            minimumIntervalMs = minIntervalMs,
            quietHours = null
        )
        assertEquals(Decision.Result.Unchanged, repeated.result)
        assertFalse(repeated.pageChanged)
        assertEquals(baseline, repeated.baseline)
    }

    @Test
    fun shortErrorPageIsTooShortAndPreservesBaseline() {
        val noBaseline = PublicPageWatchPolicy.evaluate(
            baseline = null,
            body = "  403   Forbidden  ",
            nowMs = 100_000L,
            localHour = 12,
            minimumIntervalMs = minIntervalMs,
            quietHours = null
        )
        assertEquals(Decision.Result.TooShort, noBaseline.result)
        assertFalse(noBaseline.pageChanged)
        assertNull(noBaseline.baseline)

        val existing = Baseline(
            digest = PublicPageWatchPolicy.digest(PublicPageWatchPolicy.normalize(validBodyV1)),
            capturedAtMs = 100_000L,
            notifiedAtMs = 100_000L
        )
        val errorDecision = PublicPageWatchPolicy.evaluate(
            baseline = existing,
            body = "Verify you are human",
            nowMs = 200_000L,
            localHour = 12,
            minimumIntervalMs = minIntervalMs,
            quietHours = null
        )
        assertEquals(Decision.Result.TooShort, errorDecision.result)
        assertFalse(errorDecision.pageChanged)
        assertEquals(existing, errorDecision.baseline)
    }

    @Test
    fun realChangeReturnsChangedAndUpdatesBaseline() {
        val initial = Baseline(
            digest = PublicPageWatchPolicy.digest(PublicPageWatchPolicy.normalize(validBodyV1)),
            capturedAtMs = 100_000L,
            notifiedAtMs = 100_000L
        )
        val nowMs = 100_000L + minIntervalMs
        val decision = PublicPageWatchPolicy.evaluate(
            baseline = initial,
            body = validBodyV2,
            nowMs = nowMs,
            localHour = 12,
            minimumIntervalMs = minIntervalMs,
            quietHours = null
        )
        assertEquals(Decision.Result.Changed, decision.result)
        assertTrue(decision.pageChanged)
        assertEquals(
            Baseline(
                digest = PublicPageWatchPolicy.digest(PublicPageWatchPolicy.normalize(validBodyV2)),
                capturedAtMs = nowMs,
                notifiedAtMs = nowMs
            ),
            decision.baseline
        )
    }

    @Test
    fun changeInsideQuietHoursIsSuppressedButMarksPageChanged() {
        val nowMs = 1_700_000_000_000L
        val quiet = QuietHours(startHour = 22, endHour = 6)

        val existing = Baseline(
            digest = PublicPageWatchPolicy.digest(PublicPageWatchPolicy.normalize(validBodyV1)),
            capturedAtMs = nowMs - 120_000L,
            notifiedAtMs = nowMs - 120_000L
        )
        val decision = PublicPageWatchPolicy.evaluate(
            baseline = existing,
            body = validBodyV2,
            nowMs = nowMs,
            localHour = 23,
            minimumIntervalMs = minIntervalMs,
            quietHours = quiet
        )
        assertEquals(Decision.Result.QuietHours, decision.result)
        assertTrue(decision.pageChanged)
        assertEquals(existing, decision.baseline)
    }

    @Test
    fun fixedLocalHourIsHonouredRegardlessOfMachineClock() {
        val quiet = QuietHours(startHour = 22, endHour = 6)
        val existing = Baseline(
            digest = PublicPageWatchPolicy.digest(PublicPageWatchPolicy.normalize(validBodyV1)),
            capturedAtMs = 1_700_000_000_000L - 120_000L,
            notifiedAtMs = 1_700_000_000_000L - 120_000L
        )

        val quietDecision = PublicPageWatchPolicy.evaluate(
            baseline = existing,
            body = validBodyV2,
            nowMs = 1_700_000_000_000L,
            localHour = 23,
            minimumIntervalMs = minIntervalMs,
            quietHours = quiet
        )
        assertEquals(Decision.Result.QuietHours, quietDecision.result)

        val daytimeDecision = PublicPageWatchPolicy.evaluate(
            baseline = existing,
            body = validBodyV2,
            nowMs = 1_700_000_000_000L,
            localHour = 12,
            minimumIntervalMs = minIntervalMs,
            quietHours = quiet
        )
        assertEquals(Decision.Result.Changed, daytimeDecision.result)
    }

    @Test
    fun changeSoonerThanMinimumIntervalReturnsNotDue() {
        val existing = Baseline(
            digest = PublicPageWatchPolicy.digest(PublicPageWatchPolicy.normalize(validBodyV1)),
            capturedAtMs = 100_000L,
            notifiedAtMs = 100_000L
        )
        val early = PublicPageWatchPolicy.evaluate(
            baseline = existing,
            body = validBodyV2,
            nowMs = 130_000L,
            localHour = 12,
            minimumIntervalMs = minIntervalMs,
            quietHours = null
        )
        assertEquals(Decision.Result.NotDue, early.result)
        assertTrue(early.pageChanged)
        assertEquals(existing, early.baseline)
    }

    @Test
    fun quietHoursHandlesMidnightCrossingAndEqualHours() {
        val overnight = QuietHours(startHour = 22, endHour = 6)
        assertFalse(overnight.isQuiet(21))
        assertTrue(overnight.isQuiet(22))
        assertTrue(overnight.isQuiet(23))
        assertTrue(overnight.isQuiet(0))
        assertTrue(overnight.isQuiet(5))
        assertFalse(overnight.isQuiet(6))
        assertFalse(overnight.isQuiet(12))

        val daytime = QuietHours(startHour = 9, endHour = 17)
        assertFalse(daytime.isQuiet(8))
        assertTrue(daytime.isQuiet(9))
        assertTrue(daytime.isQuiet(16))
        assertFalse(daytime.isQuiet(17))

        val disabled = QuietHours(startHour = 22, endHour = 22)
        for (hour in 0..23) {
            assertFalse(disabled.isQuiet(hour))
        }
        assertFalse(overnight.isQuiet(-1))
        assertFalse(overnight.isQuiet(24))
    }

    @Test
    fun rejectsInvalidEvaluateInputs() {
        val validBaseline = Baseline(
            digest = "a".repeat(64),
            capturedAtMs = 1_000L,
            notifiedAtMs = 1_000L
        )

        val nonPositiveNow = PublicPageWatchPolicy.evaluate(validBaseline, validBodyV1, 0L, 12, minIntervalMs, null)
        assertTrue(nonPositiveNow.result is Decision.Result.Rejected)
        assertFalse(nonPositiveNow.pageChanged)

        val negativeNow = PublicPageWatchPolicy.evaluate(validBaseline, validBodyV1, -5L, 12, minIntervalMs, null)
        assertTrue(negativeNow.result is Decision.Result.Rejected)

        val negativeInterval = PublicPageWatchPolicy.evaluate(validBaseline, validBodyV1, 10_000L, 12, -1L, null)
        assertTrue(negativeInterval.result is Decision.Result.Rejected)

        val shortDigest = validBaseline.copy(digest = "a".repeat(63))
        assertTrue(PublicPageWatchPolicy.evaluate(shortDigest, validBodyV1, 10_000L, 12, minIntervalMs, null).result is Decision.Result.Rejected)

        val nonHexDigest = validBaseline.copy(digest = "g".repeat(64))
        assertTrue(PublicPageWatchPolicy.evaluate(nonHexDigest, validBodyV1, 10_000L, 12, minIntervalMs, null).result is Decision.Result.Rejected)

        val upperHexDigest = validBaseline.copy(digest = "A".repeat(64))
        assertTrue(PublicPageWatchPolicy.evaluate(upperHexDigest, validBodyV1, 10_000L, 12, minIntervalMs, null).result is Decision.Result.Rejected)

        val negativeTimestamps = validBaseline.copy(capturedAtMs = -1L)
        assertTrue(PublicPageWatchPolicy.evaluate(negativeTimestamps, validBodyV1, 10_000L, 12, minIntervalMs, null).result is Decision.Result.Rejected)

        val invalidHour = PublicPageWatchPolicy.evaluate(validBaseline, validBodyV1, 10_000L, 24, minIntervalMs, null)
        assertTrue(invalidHour.result is Decision.Result.Rejected)
        assertFalse(invalidHour.pageChanged)

        val invalidQuiet = QuietHours(startHour = 25, endHour = 6)
        assertTrue(PublicPageWatchPolicy.evaluate(validBaseline, validBodyV1, 10_000L, 12, minIntervalMs, invalidQuiet).result is Decision.Result.Rejected)
    }
}
