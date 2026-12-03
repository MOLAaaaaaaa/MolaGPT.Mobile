package com.molagpt.app.core.model

object ChatErrorDetails {
    const val LEGACY_SEPARATOR = "\n\nRaw：\n"
    private const val MAX_LENGTH = 16 * 1024
    private val namedSecret = Regex(
        """(?i)((?:authorization|x-(?:goog-)?api-key|api[_-]?key|(?:access_|refresh_)?token|password|secret)["']?\s*[:=]\s*)(?:"(?:[^"\\]++|\\.)*+"?|'[^'\r\n]*'?|Bearer\s+[\w./+~=-]+|[^\s,;}&]+)""",
    )
    private val opaqueSecret = Regex(
        """(?i)\bBearer\s+[\w./+~=-]+|\b(?:sk|sess)-[A-Za-z0-9_-]{12,}\b|\beyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\b""",
    )

    fun sanitize(raw: String, credentials: List<String> = emptyList()): String? {
        var safe = raw.take(MAX_LENGTH * 2)
        credentials.filter(String::isNotBlank).forEach { value -> safe = safe.replace(value, "[redacted]") }
        safe = namedSecret.replace(safe) { it.groupValues[1] + "\"[redacted]\"" }
        safe = opaqueSecret.replace(safe, "[redacted]").trim()
        if (safe.isEmpty()) return null
        return if (safe.length > MAX_LENGTH || raw.length > MAX_LENGTH * 2) safe.take(MAX_LENGTH) + "\n…" else safe
    }
}
