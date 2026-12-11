package com.example.model

import java.util.Locale

/**
 * Represents a highway chainage (distance along road alignment).
 * Example: "196+040" = 196 km + 40 metres = 196,040 metres.
 */
data class Chainage(val metres: Long) : Comparable<Chainage> {

    val kilometres: Long get() = metres / 1000
    val remainderMetres: Long get() = Math.abs(metres % 1000)

    /**
     * Fixed-point integer millimetre representation (1 m = 1,000 mm) for internal arithmetic.
     */
    val totalMillimetres: Long get() = metres * MILLIMETRES_PER_METRE

    /**
     * Formats the chainage to the standard format "196+040".
     */
    fun format(): String {
        return if (metres < 0) {
            String.format(Locale.US, "-%d+%03d", Math.abs(kilometres), remainderMetres)
        } else {
            String.format(Locale.US, "%d+%03d", kilometres, remainderMetres)
        }
    }

    /**
     * Formats the chainage to 3-decimal millimetre precision: "196+040.000".
     */
    fun formatPrecise(preciseMillimetres: Long? = null): String {
        return formatMillimetres(preciseMillimetres ?: totalMillimetres)
    }

    override fun toString(): String = format()

    override fun compareTo(other: Chainage): Int = metres.compareTo(other.metres)

    companion object {
        const val MILLIMETRES_PER_METRE = 1_000L
        const val MILLIMETRES_PER_KM = 1_000_000L

        fun fromMillimetres(millimetres: Long): Chainage {
            val roundedMetres = millimetresToRoundedMetres(millimetres)
            return Chainage(roundedMetres)
        }

        fun metresToMillimetres(metres: Double): Long {
            if (!metres.isFinite()) return 0L
            return kotlin.math.round(metres * MILLIMETRES_PER_METRE.toDouble()).toLong()
        }

        fun millimetresToRoundedMetres(millimetres: Long): Long {
            return if (millimetres >= 0L) {
                (millimetres + 500L) / MILLIMETRES_PER_METRE
            } else {
                -((Math.abs(millimetres) + 500L) / MILLIMETRES_PER_METRE)
            }
        }

        /**
         * Formats a fixed-point millimetre value to standard visible highway chainage format ("196+040")
         * with NO millimetre decimals, rounded cleanly to the nearest metre from full 0.001 m internal math.
         */
        fun formatStandardFromMillimetres(millimetres: Long): String {
            return fromMillimetres(millimetres).format()
        }

        /**
         * Splits a fixed-point millimetre chainage into truncated metre chainage and
         * 3-digit fractional millimetre component, e.g. 133_067_681L -> ("133+067", ".681").
         */
        fun splitMetreAndMillimetreParts(millimetres: Long): Pair<String, String> {
            val isNegative = millimetres < 0L
            val absMm = if (millimetres == Long.MIN_VALUE) Long.MAX_VALUE else Math.abs(millimetres)
            val km = absMm / MILLIMETRES_PER_KM
            val remMetres = (absMm % MILLIMETRES_PER_KM) / MILLIMETRES_PER_METRE
            val remMm = absMm % MILLIMETRES_PER_METRE
            val metrePart = if (isNegative) {
                String.format(Locale.US, "-%d+%03d", km, remMetres)
            } else {
                String.format(Locale.US, "%d+%03d", km, remMetres)
            }
            val fractionPart = String.format(Locale.US, ".%03d", remMm)
            return metrePart to fractionPart
        }

        /**
         * Formats a signed calibration offset in whole metres for visible display (e.g., "+30 m", "-4 m", "0 m").
         */
        fun formatOffsetMetresStandard(offsetMillimetres: Long): String {
            val roundedMetres = millimetresToRoundedMetres(offsetMillimetres)
            return when {
                roundedMetres > 0L -> "+${roundedMetres} m"
                roundedMetres < 0L -> "${roundedMetres} m"
                else -> "0 m"
            }
        }

        /**
         * Strips millimetre decimal suffixes (e.g., ".000", ".001", ".125") from any visible chainage text
         * so user-facing displays always follow standard highway chainage notation ("165+040").
         */
        fun sanitizeDisplayChainageText(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return trimmed
            if (trimmed == "--+---.---") return "--+---"
            val hasKmPrefix = trimmed.startsWith("KM ", ignoreCase = true)
            val body = if (hasKmPrefix) trimmed.substring(3).trim() else trimmed
            if (!CHAINAGE_PLUS_REGEX.matches(body)) return trimmed
            val parsedMm = parseMillimetres(body) ?: return trimmed
            val clean = formatStandardFromMillimetres(parsedMm)
            return if (hasKmPrefix) "KM $clean" else clean
        }

        /**
         * Formats a fixed-point millimetre value to internal/diagnostic 3-decimal precision: "196+040.000".
         * For user-facing UI, overlays, metadata, and reports, always use [formatStandardFromMillimetres].
         */
        fun formatMillimetres(millimetres: Long): String {
            val isNegative = millimetres < 0L
            val absMm = if (millimetres == Long.MIN_VALUE) Long.MAX_VALUE else Math.abs(millimetres)
            val km = absMm / MILLIMETRES_PER_KM
            val remMetres = (absMm % MILLIMETRES_PER_KM) / MILLIMETRES_PER_METRE
            val remMm = absMm % MILLIMETRES_PER_METRE
            return if (isNegative) {
                String.format(Locale.US, "-%d+%03d.%03d", km, remMetres, remMm)
            } else {
                String.format(Locale.US, "%d+%03d.%03d", km, remMetres, remMm)
            }
        }

        /**
         * Formats a signed calibration offset in internal/diagnostic millimetres (e.g., "+30.000 m", "-4.125 m").
         */
        fun formatOffsetMillimetres(offsetMillimetres: Long): String {
            val isNegative = offsetMillimetres < 0L
            val absMm = if (offsetMillimetres == Long.MIN_VALUE) Long.MAX_VALUE else Math.abs(offsetMillimetres)
            val metresPart = absMm / MILLIMETRES_PER_METRE
            val mmPart = absMm % MILLIMETRES_PER_METRE
            val sign = if (isNegative) "-" else "+"
            return String.format(Locale.US, "%s%d.%03d m", sign, metresPart, mmPart)
        }

        private val CHAINAGE_PLUS_REGEX = Regex(
            """(?i)(?:CH|CHAINAGE|KM|STA|STATION)?[:\s\.-]*(-?\d+)\s*[\+]+\s*(\d{1,4}(?:\.\d+)?)(?:\s*m)?(?:\b|$)"""
        )

        private val CHAINAGE_SLASH_REGEX = Regex(
            """(?i)^\s*(?:CH|CHAINAGE|KM)?[:\s\.-]*(-?\d+)\s*[/]+\s*(\d{1,4})(?:\s*m)?\s*$"""
        )

        private val UNIT_METRES_REGEX = Regex(
            """(?i)^\s*(-?\d+(?:\.\d+)?)\s*(?:m|metres|meters)\s*$"""
        )

        private val UNIT_KM_REGEX = Regex(
            """(?i)^\s*(-?\d+(?:\.\d+)?)\s*(?:km|kms|kilometres|kilometers)\s*$"""
        )

        /**
         * Parses a raw chainage string directly into fixed-point integer millimetres
         * without losing fractional sub-metre digits (e.g. "196+040.125" -> 196_040_125L).
         */
        fun parseMillimetres(raw: String?): Long? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.replace(Regex("<[^>]*>"), " ").trim()
            if (cleaned.isBlank()) return null

            // 1. Standard "km+m" pattern e.g. "198+880", "198+880.125", "-5+200.500", "-0+200.500"
            val matchPlus = CHAINAGE_PLUS_REGEX.find(cleaned)
            if (matchPlus != null) {
                val (kmStr, mStr) = matchPlus.destructured
                val km = kmStr.toLongOrNull() ?: return null
                val m = mStr.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
                val mMm = kotlin.math.round(m * MILLIMETRES_PER_METRE.toDouble()).toLong()
                val isNegative = km < 0L || kmStr.trimStart().startsWith("-")
                return if (isNegative) {
                    km * MILLIMETRES_PER_KM - mMm
                } else {
                    km * MILLIMETRES_PER_KM + mMm
                }
            }

            // 2. Highway stone slash pattern e.g. "198/0", "198/200", "198/4", "KM 198/400"
            val matchSlash = CHAINAGE_SLASH_REGEX.find(cleaned)
            if (matchSlash != null) {
                val (kmStr, subStr) = matchSlash.destructured
                val km = kmStr.toLongOrNull() ?: return null
                val sub = subStr.toLongOrNull() ?: return null
                val m = when {
                    subStr.length == 1 && sub in 1..9 -> sub * 100L
                    sub < 1000L -> sub
                    else -> sub % 1000L
                }
                val isNegative = km < 0L || kmStr.trimStart().startsWith("-")
                val totalMetres = if (isNegative) km * 1000L - m else km * 1000L + m
                return totalMetres * MILLIMETRES_PER_METRE
            }

            // 3. Explicit unit in metres e.g. "198880 m" or "198880.250m"
            val matchMetres = UNIT_METRES_REGEX.find(cleaned)
            if (matchMetres != null) {
                val d = matchMetres.groupValues[1].toDoubleOrNull()?.takeIf { it.isFinite() }
                if (d != null) return kotlin.math.round(d * MILLIMETRES_PER_METRE.toDouble()).toLong()
            }

            // 4. Explicit unit in kilometres e.g. "198.88 km" or "198km"
            val matchKm = UNIT_KM_REGEX.find(cleaned)
            if (matchKm != null) {
                val d = matchKm.groupValues[1].toDoubleOrNull()?.takeIf { it.isFinite() }
                if (d != null) return kotlin.math.round(d * MILLIMETRES_PER_KM.toDouble()).toLong()
            }

            // 5. Prefix-stripped numbers
            val prefixStripped = cleaned
                .replace(Regex("""^(?i)(?:CH|CHAINAGE|KM|STA|STATION)[\s:\.-]*"""), "")
                .trim()

            val asLong = prefixStripped.toLongOrNull()
            if (asLong != null) {
                val totalMetres = if (Math.abs(asLong) in 1..999 && !prefixStripped.startsWith("0")) {
                    asLong * 1000L
                } else {
                    asLong
                }
                return totalMetres * MILLIMETRES_PER_METRE
            }

            // 6. Decimal kilometre representation e.g. "198.880", "198.880125", "200.5"
            val asDouble = prefixStripped.toDoubleOrNull()
            if (asDouble != null && asDouble.isFinite()) {
                return kotlin.math.round(asDouble * MILLIMETRES_PER_KM.toDouble()).toLong()
            }

            return null
        }

        /**
         * Parses a raw string into a [Chainage] object.
         */
        fun parse(raw: String?): Chainage? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.replace(Regex("<[^>]*>"), " ").trim()
            if (cleaned.isBlank()) return null

            // Preserve legacy "-5+200.50" rounding behavior consistently via metres calculation
            val matchPlus = CHAINAGE_PLUS_REGEX.find(cleaned)
            if (matchPlus != null) {
                val (kmStr, mStr) = matchPlus.destructured
                val km = kmStr.toLongOrNull() ?: return null
                val m = mStr.toDoubleOrNull() ?: return null
                val totalMetres = if (km < 0) {
                    Math.round(km * 1000.0 - m)
                } else {
                    Math.round(km * 1000.0 + m)
                }
                return Chainage(totalMetres)
            }

            val mm = parseMillimetres(cleaned) ?: return null
            return fromMillimetres(mm)
        }

        /**
         * Parses chainage from a KML `<description>` tag only when it contains an explicit
         * `km+m` pattern or an explicit chainage prefix (`Chainage`, `CH`, `KM`, `STA`),
         * avoiding false positives on generic numeric fields or dates in HTML descriptions.
         */
        fun parseFromDescription(raw: String?): Chainage? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.replace(Regex("<[^>]*>"), " ").trim()
            if (cleaned.isBlank()) return null
            if (CHAINAGE_PLUS_REGEX.containsMatchIn(cleaned) ||
                Regex("""(?i)\b(?:chainage|ch|km|sta|station)\b""").containsMatchIn(cleaned)
            ) {
                return parse(cleaned)
            }
            return null
        }

        fun parseFromDescriptionMillimetres(raw: String?): Long? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.replace(Regex("<[^>]*>"), " ").trim()
            if (cleaned.isBlank()) return null
            if (CHAINAGE_PLUS_REGEX.containsMatchIn(cleaned) ||
                Regex("""(?i)\b(?:chainage|ch|km|sta|station)\b""").containsMatchIn(cleaned)
            ) {
                return parseMillimetres(cleaned)
            }
            return null
        }

        fun parseMillimetresFromDescription(raw: String?): Long? = parseFromDescriptionMillimetres(raw)

        fun fromMetres(metres: Long): Chainage = Chainage(metres)
    }
}
