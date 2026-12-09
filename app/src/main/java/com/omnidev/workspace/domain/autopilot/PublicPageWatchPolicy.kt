package com.omnidev.workspace.domain.autopilot

import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest
import java.util.Calendar
import java.util.Locale

internal data class Baseline(
    val digest: String,
    val capturedAtMs: Long,
    val notifiedAtMs: Long
)

internal data class QuietHours(
    val startHour: Int,
    val endHour: Int
) {
    fun isQuiet(localHour: Int): Boolean {
        if (localHour !in 0..23 || startHour !in 0..23 || endHour !in 0..23) return false
        if (startHour == endHour) return false
        return if (startHour < endHour) {
            localHour in startHour until endHour
        } else {
            localHour >= startHour || localHour < endHour
        }
    }
}

internal data class Decision(
    val result: Result,
    val baseline: Baseline?,
    val pageChanged: Boolean
) {
    sealed interface Result {
        data object Unchanged : Result
        data object Changed : Result
        data object TooShort : Result
        data object NotDue : Result
        data object QuietHours : Result
        data class Rejected(val reason: String) : Result
    }
}

/**
 * Pure decision policy for read-only public page watches.
 * Performs syntactic target validation, body normalization, SHA-256 baseline comparison,
 * interval gating, and quiet-hours suppression with no networking or Android dependencies.
 */
internal object PublicPageWatchPolicy {
    private const val MAX_URL_LENGTH = 2048
    private const val MAX_NORMALIZED_LENGTH = 20_000
    private const val MIN_BODY_LENGTH = 32
    private const val MAX_HOSTNAME_LENGTH = 253

    private val hexDigestPattern = Regex("[0-9a-f]{64}")
    private val dnsLabelPattern = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
    private val tldLabelPattern = Regex("(?:[a-z]{2,63}|xn--[a-z0-9-]{1,59})")
    private val dottedQuadPattern = Regex("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})")
    private val hexDigits = "0123456789abcdef".toCharArray()
    private val forbiddenSuffixes = listOf(
        "localhost", "local", "localdomain", "internal", "intranet", "corp",
        "lan", "home", "home.arpa", "private", "test", "invalid", "onion", "arpa"
    )

    fun acceptsTarget(url: String): Boolean {
        if (url.isEmpty() || url.length > MAX_URL_LENGTH) return false
        if (url.any { it.isWhitespace() || it.isISOControl() }) return false
        if ('#' in url) return false

        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            return false
        }

        if (uri.scheme?.lowercase(Locale.ROOT) != "https") return false
        if (uri.rawFragment != null || uri.fragment != null) return false
        if (uri.rawUserInfo != null || uri.userInfo != null) return false

        val authority = uri.rawAuthority ?: return false
        if ('@' in authority || authority.endsWith(":")) return false
        if (uri.port != -1 && uri.port !in 1..65535) return false

        val rawHost = uri.host ?: return false
        val host = rawHost.removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT).trimEnd('.')
        if (host.isEmpty() || host.length > MAX_HOSTNAME_LENGTH) return false
        // Private and special-use DNS namespaces never count as public pages: they can
        // resolve to a different device depending on the network the watch runs on.
        if (forbiddenSuffixes.any { host == it || host.endsWith(".$it") }) return false
        if (isPrivateOrReservedIp(host) || isBareIpLiteral(host)) return false
        if ('[' in rawHost || ']' in rawHost) return false

        val labels = host.split('.')
        if (labels.size < 2) return false
        if (labels.any { !dnsLabelPattern.matches(it) }) return false
        return tldLabelPattern.matches(labels.last())
    }

    fun normalize(body: String): String {
        if (body.isEmpty()) return ""
        val sb = StringBuilder(minOf(body.length, MAX_NORMALIZED_LENGTH))
        var pendingSpace = false
        for (ch in body) {
            if (ch.isWhitespace()) {
                if (sb.isNotEmpty()) {
                    pendingSpace = true
                }
            } else {
                if (pendingSpace) {
                    if (sb.length >= MAX_NORMALIZED_LENGTH) break
                    sb.append(' ')
                    pendingSpace = false
                }
                if (sb.length >= MAX_NORMALIZED_LENGTH) break
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun digest(normalized: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val value = bytes[i].toInt() and 0xff
            out[i * 2] = hexDigits[value ushr 4]
            out[i * 2 + 1] = hexDigits[value and 0x0f]
        }
        return String(out)
    }

    fun evaluate(
        baseline: Baseline?,
        body: String,
        nowMs: Long,
        minimumIntervalMs: Long,
        quietHours: QuietHours?
    ): Decision {
        validateInputs(baseline, nowMs, minimumIntervalMs, quietHours)?.let { reason ->
            return Decision(
                result = Decision.Result.Rejected(reason),
                baseline = baseline,
                pageChanged = false
            )
        }

        val normalized = normalize(body)
        if (normalized.length < MIN_BODY_LENGTH) {
            return Decision(
                result = Decision.Result.TooShort,
                baseline = baseline,
                pageChanged = false
            )
        }

        val currentDigest = digest(normalized)
        if (baseline == null) {
            return Decision(
                result = Decision.Result.Unchanged,
                baseline = Baseline(
                    digest = currentDigest,
                    capturedAtMs = nowMs,
                    notifiedAtMs = 0L
                ),
                pageChanged = false
            )
        }

        if (currentDigest == baseline.digest) {
            return Decision(
                result = Decision.Result.Unchanged,
                baseline = baseline,
                pageChanged = false
            )
        }

        if (quietHours != null && quietHours.isQuiet(localHourOf(nowMs))) {
            return Decision(
                result = Decision.Result.QuietHours,
                baseline = baseline,
                pageChanged = true
            )
        }

        if (baseline.notifiedAtMs > 0L &&
            (nowMs < baseline.notifiedAtMs || nowMs - baseline.notifiedAtMs < minimumIntervalMs)
        ) {
            return Decision(
                result = Decision.Result.NotDue,
                baseline = baseline,
                pageChanged = true
            )
        }

        return Decision(
            result = Decision.Result.Changed,
            baseline = Baseline(
                digest = currentDigest,
                capturedAtMs = nowMs,
                notifiedAtMs = nowMs
            ),
            pageChanged = true
        )
    }

    private fun validateInputs(
        baseline: Baseline?,
        nowMs: Long,
        minimumIntervalMs: Long,
        quietHours: QuietHours?
    ): String? {
        if (nowMs <= 0L) return "nowMs must be positive"
        if (minimumIntervalMs < 0L) return "minimumIntervalMs must be non-negative"
        if (baseline != null) {
            if (!hexDigestPattern.matches(baseline.digest)) {
                return "baseline digest must be 64 lowercase hex characters"
            }
            if (baseline.capturedAtMs < 0L || baseline.notifiedAtMs < 0L) {
                return "baseline timestamps must be non-negative"
            }
        }
        if (quietHours != null && (quietHours.startHour !in 0..23 || quietHours.endHour !in 0..23)) {
            return "quietHours hours must be in 0..23"
        }
        return null
    }

    private fun localHourOf(nowMs: Long): Int =
        Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY)

    private fun isBareIpLiteral(host: String): Boolean {
        if (':' in host || '[' in host || ']' in host) return true
        val labels = host.split('.')
        return labels.all(::isNumericLabel)
    }

    private fun isNumericLabel(label: String): Boolean {
        if (label.isEmpty()) return false
        if (label.startsWith("0x")) {
            return label.length > 2 && label.substring(2).all { it in '0'..'9' || it in 'a'..'f' }
        }
        return label.all { it in '0'..'9' }
    }

    private fun isPrivateOrReservedIp(host: String): Boolean {
        val ipv4Match = dottedQuadPattern.matchEntire(host)
        if (ipv4Match != null) {
            val octets = ipv4Match.groupValues.drop(1).map { it.toIntOrNull() ?: return true }
            if (octets.any { it !in 0..255 }) return true
            val a = octets[0]
            val b = octets[1]
            return a == 0 ||
                a == 10 ||
                a == 127 ||
                (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168)
        }
        return isPrivateOrReservedIpv6(host)
    }

    private fun isPrivateOrReservedIpv6(raw: String): Boolean {
        val cleaned = raw.removePrefix("[").removeSuffix("]").substringBefore('%')
        if (':' !in cleaned) return false
        val groups = parseIpv6Groups(cleaned) ?: return true
        val isUnspecified = groups.all { it == 0 }
        val isLoopback = groups.take(7).all { it == 0 } && groups[7] == 1
        val isUniqueLocal = (groups[0] and 0xfe00) == 0xfc00
        val isLinkLocal = (groups[0] and 0xffc0) == 0xfe80
        if (isUnspecified || isLoopback || isUniqueLocal || isLinkLocal) return true

        // IPv4-mapped IPv6 (::ffff:a.b.c.d)
        val isIpv4Mapped = groups[0] == 0 && groups[1] == 0 && groups[2] == 0 &&
            groups[3] == 0 && groups[4] == 0 && groups[5] == 0xffff
        if (isIpv4Mapped) {
            val a = groups[6] ushr 8
            val b = groups[6] and 0xff
            return a == 0 || a == 10 || a == 127 ||
                (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168)
        }
        return false
    }

    private fun parseIpv6Groups(ip: String): IntArray? {
        val doubleColonIndex = ip.indexOf("::")
        if (doubleColonIndex != -1 && ip.indexOf("::", doubleColonIndex + 2) != -1) {
            return null
        }
        val parts = if (doubleColonIndex == -1) {
            listOf(ip, "")
        } else {
            listOf(ip.substring(0, doubleColonIndex), ip.substring(doubleColonIndex + 2))
        }
        val head = if (parts[0].isEmpty()) emptyList() else parts[0].split(':')
        val tail = if (parts[1].isEmpty()) emptyList() else parts[1].split(':')

        val expandedHead = expandIpv6Tokens(head) ?: return null
        val expandedTail = expandIpv6Tokens(tail) ?: return null

        val total = expandedHead.size + expandedTail.size
        if (doubleColonIndex == -1 && total != 8) return null
        if (doubleColonIndex != -1 && total >= 8) return null

        val result = IntArray(8)
        for (i in expandedHead.indices) {
            result[i] = expandedHead[i]
        }
        val tailStart = 8 - expandedTail.size
        for (i in expandedTail.indices) {
            result[tailStart + i] = expandedTail[i]
        }
        return result
    }

    private fun expandIpv6Tokens(tokens: List<String>): List<Int>? {
        val out = ArrayList<Int>(8)
        for (i in tokens.indices) {
            val token = tokens[i]
            if ('.' in token) {
                if (i != tokens.lastIndex) return null
                val ipv4Match = dottedQuadPattern.matchEntire(token) ?: return null
                val octets = ipv4Match.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
                if (octets.any { it !in 0..255 }) return null
                out.add((octets[0] shl 8) or octets[1])
                out.add((octets[2] shl 8) or octets[3])
            } else {
                if (token.isEmpty() || token.length > 4) return null
                val value = token.toIntOrNull(16) ?: return null
                out.add(value)
            }
        }
        return out
    }
}
