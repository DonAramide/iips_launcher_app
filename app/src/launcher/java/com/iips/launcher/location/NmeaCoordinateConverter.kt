package com.iips.launcher.location

object NmeaCoordinateConverter {
    fun toDecimalDegrees(raw: String, hemisphere: String): Double? {
        val value = raw.toDoubleOrNull() ?: return null
        if (!value.isFinite() || value < 0) return null

        val degrees = kotlin.math.floor(value / 100)
        val minutes = value - (degrees * 100)
        if (minutes < 0 || minutes >= 60) return null

        val decimal = degrees + (minutes / 60.0)
        return when (hemisphere.uppercase()) {
            "N" -> decimal.takeIf { it <= 90 }
            "S" -> (-decimal).takeIf { it >= -90 }
            "E" -> decimal.takeIf { it <= 180 }
            "W" -> (-decimal).takeIf { it >= -180 }
            else -> null
        }
    }

    fun latitude(raw: String, hemisphere: String): Double? {
        if (hemisphere.uppercase() !in setOf("N", "S")) return null
        return toDecimalDegrees(raw, hemisphere)?.takeIf { it in -90.0..90.0 }
    }

    fun longitude(raw: String, hemisphere: String): Double? {
        if (hemisphere.uppercase() !in setOf("E", "W")) return null
        return toDecimalDegrees(raw, hemisphere)?.takeIf { it in -180.0..180.0 }
    }
}
