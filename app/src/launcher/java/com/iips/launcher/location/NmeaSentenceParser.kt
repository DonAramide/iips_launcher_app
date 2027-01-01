package com.iips.launcher.location

class NmeaSentenceParser {
    private val fragment = StringBuilder()

    fun reset() {
        fragment.setLength(0)
    }

    fun ingest(
        chunk: String?,
        receivedElapsedMs: Long,
        receivedWallMs: Long,
    ): List<ParsedNmeaSentence> {
        if (chunk.isNullOrEmpty()) return emptyList()
        fragment.append(chunk)
        val text = fragment.toString()
        val sentences = mutableListOf<ParsedNmeaSentence>()
        var cursor = 0
        while (cursor < text.length) {
            val dollar = text.indexOf('$', cursor)
            if (dollar < 0) {
                fragment.setLength(0)
                return sentences
            }
            val star = text.indexOf('*', dollar + 1)
            val newline = indexOfLineEnd(text, dollar + 1)
            val completeByChecksum = star >= 0 && star + 2 < text.length
            val completeByLine = newline >= 0
            if (!completeByChecksum && !completeByLine) {
                fragment.setLength(0)
                fragment.append(text.substring(dollar))
                return sentences
            }
            val end = when {
                completeByChecksum && (!completeByLine || star < newline) -> star + 3
                else -> newline
            }
            val raw = text.substring(dollar, end).trim()
            parseSentence(raw, receivedElapsedMs, receivedWallMs)?.let { sentences.add(it) }
            cursor = if (end == newline) skipLineEnd(text, end) else end
        }
        fragment.setLength(0)
        return sentences
    }

    fun parseSentence(
        rawInput: String?,
        receivedElapsedMs: Long,
        receivedWallMs: Long,
    ): ParsedNmeaSentence? {
        val raw = rawInput?.trim().orEmpty()
        if (raw.isEmpty() || !raw.startsWith("$") || raw.length < 6) return null
        val star = raw.indexOf('*')
        val body = if (star >= 0) raw.substring(1, star) else raw.substring(1)
        val header = body.substringBefore(',')
        if (header.length < 5) {
            return ParsedNmeaSentence(raw, "", "", emptyList(), false, receivedElapsedMs, receivedWallMs)
        }
        val type = header.takeLast(3).uppercase()
        val talker = header.dropLast(3).uppercase()
        val payload = if (body.contains(',')) body.substringAfter(',') else ""
        val fields = splitPreservingEmpty(payload)
        val checksumValid = star >= 0 && checksumMatches(raw)
        return ParsedNmeaSentence(
            raw = raw,
            talker = talker,
            type = type,
            fields = fields,
            checksumValid = checksumValid,
            receivedElapsedMs = receivedElapsedMs,
            receivedWallMs = receivedWallMs,
        )
    }

    fun parseGga(sentence: ParsedNmeaSentence): GgaObservation? {
        if (sentence.type != "GGA" || sentence.fields.size < 6) return null
        val lat = NmeaCoordinateConverter.latitude(sentence.fields[1], sentence.fields[2])
        val lng = NmeaCoordinateConverter.longitude(sentence.fields[3], sentence.fields[4])
        return GgaObservation(
            utcTime = sentence.fields[0].ifBlank { null },
            latitude = lat,
            longitude = lng,
            fixQuality = sentence.fields[5].toIntOrNull(),
            satellitesInUse = sentence.fields.getOrNull(6)?.toIntOrNull(),
            hdop = sentence.fields.getOrNull(7)?.toDoubleOrNull(),
            altitudeMeters = sentence.fields.getOrNull(8)?.toDoubleOrNull(),
            receivedElapsedMs = sentence.receivedElapsedMs,
            receivedWallMs = sentence.receivedWallMs,
        )
    }

    fun parseRmc(sentence: ParsedNmeaSentence): RmcObservation? {
        if (sentence.type != "RMC" || sentence.fields.size < 6) return null
        val knots = sentence.fields.getOrNull(6)?.toDoubleOrNull()
        return RmcObservation(
            utcTime = sentence.fields[0].ifBlank { null },
            utcDate = sentence.fields.getOrNull(8)?.ifBlank { null },
            status = sentence.fields[1].ifBlank { null },
            latitude = NmeaCoordinateConverter.latitude(sentence.fields[2], sentence.fields[3]),
            longitude = NmeaCoordinateConverter.longitude(sentence.fields[4], sentence.fields[5]),
            speedMetersPerSecond = knots?.let { (it * 0.514444).toFloat() },
            bearingDegrees = sentence.fields.getOrNull(7)?.toFloatOrNull(),
            mode = sentence.fields.getOrNull(11)?.ifBlank { null },
            receivedElapsedMs = sentence.receivedElapsedMs,
            receivedWallMs = sentence.receivedWallMs,
        )
    }

    fun parseGll(sentence: ParsedNmeaSentence): GllObservation? {
        if (sentence.type != "GLL" || sentence.fields.size < 5) return null
        return GllObservation(
            utcTime = sentence.fields[4].ifBlank { null },
            status = sentence.fields.getOrNull(5)?.ifBlank { null },
            latitude = NmeaCoordinateConverter.latitude(sentence.fields[0], sentence.fields[1]),
            longitude = NmeaCoordinateConverter.longitude(sentence.fields[2], sentence.fields[3]),
            mode = sentence.fields.getOrNull(6)?.ifBlank { null },
            receivedElapsedMs = sentence.receivedElapsedMs,
            receivedWallMs = sentence.receivedWallMs,
        )
    }

    fun parseGsa(sentence: ParsedNmeaSentence): GsaObservation? {
        if (sentence.type != "GSA" || sentence.fields.size < 2) return null
        val used = sentence.fields.drop(2).take(12).count { it.isNotBlank() }
        return GsaObservation(
            fixType = sentence.fields[1].toIntOrNull(),
            hdop = sentence.fields.getOrNull(15)?.toDoubleOrNull(),
            satellitesInUse = used.takeIf { it > 0 },
            receivedElapsedMs = sentence.receivedElapsedMs,
        )
    }

    fun parseGsv(sentence: ParsedNmeaSentence): GsvObservation? {
        if (sentence.type != "GSV" || sentence.fields.size < 3) return null
        val snr = mutableListOf<Float>()
        var index = 6
        while (index < sentence.fields.size) {
            sentence.fields[index].toFloatOrNull()?.let { snr.add(it) }
            index += 4
        }
        return GsvObservation(
            satellitesInView = sentence.fields[2].toIntOrNull(),
            receivedElapsedMs = sentence.receivedElapsedMs,
            talker = sentence.talker,
            snrDbHz = snr,
        )
    }

    fun parseVtg(sentence: ParsedNmeaSentence): VtgObservation? {
        if (sentence.type != "VTG" || sentence.fields.size < 5) return null
        val kmh = sentence.fields.getOrNull(6)?.toDoubleOrNull()
        val knots = sentence.fields.getOrNull(4)?.toDoubleOrNull()
        val speed = when {
            kmh != null -> (kmh / 3.6).toFloat()
            knots != null -> (knots * 0.514444).toFloat()
            else -> null
        }
        return VtgObservation(
            speedMetersPerSecond = speed,
            bearingDegrees = sentence.fields[0].toFloatOrNull(),
            mode = sentence.fields.getOrNull(8)?.ifBlank { null },
            receivedElapsedMs = sentence.receivedElapsedMs,
        )
    }

    companion object {
        private val SUPPORTED = setOf("GGA", "RMC", "GLL", "GSA", "GSV", "VTG")

        fun isSupportedType(type: String): Boolean = type.uppercase() in SUPPORTED

        fun checksumMatches(sentence: String): Boolean {
            val star = sentence.indexOf('*')
            if (star <= 1 || star + 2 >= sentence.length) return false
            val expected = sentence.substring(star + 1).take(2)
            if (expected.length < 2) return false
            var xor = 0
            for (i in 1 until star) {
                xor = xor xor sentence[i].code
            }
            val actual = xor.toString(16).uppercase().padStart(2, '0')
            return actual.equals(expected, ignoreCase = true)
        }

        fun xorChecksum(bodyWithoutDollarOrStar: String): String {
            var xor = 0
            for (ch in bodyWithoutDollarOrStar) {
                xor = xor xor ch.code
            }
            return xor.toString(16).uppercase().padStart(2, '0')
        }

        fun splitPreservingEmpty(payload: String): List<String> {
            if (payload.isEmpty()) return emptyList()
            return payload.split(',')
        }

        fun sanitize(sentence: String): String {
            val parsedStar = sentence.indexOf('*')
            val core = if (parsedStar >= 0) sentence.substring(0, parsedStar) else sentence
            val parts = core.split(',').toMutableList()
            if (parts.isEmpty()) return sentence
            val type = parts[0].takeLast(3).uppercase()
            when (type) {
                "GGA" -> {
                    if (parts.size > 2) parts[2] = "****"
                    if (parts.size > 4) parts[4] = "****"
                }
                "RMC" -> {
                    if (parts.size > 3) parts[3] = "****"
                    if (parts.size > 5) parts[5] = "****"
                }
                "GLL" -> {
                    if (parts.size > 1) parts[1] = "****"
                    if (parts.size > 3) parts[3] = "****"
                }
            }
            val rebuilt = parts.joinToString(",")
            return if (parsedStar >= 0) rebuilt + sentence.substring(parsedStar) else rebuilt
        }

        private fun indexOfLineEnd(text: String, from: Int): Int {
            val n = text.indexOf('\n', from)
            val r = text.indexOf('\r', from)
            return when {
                n < 0 -> r
                r < 0 -> n
                else -> minOf(n, r)
            }
        }

        private fun skipLineEnd(text: String, end: Int): Int {
            var i = end
            while (i < text.length && (text[i] == '\r' || text[i] == '\n')) i++
            return i
        }
    }
}
