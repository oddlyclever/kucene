package com.oddlyclever.kucene.analysis.icu.collation

/** A growable sort key buffer. */
internal class SortKeySink {
    private var buffer = ByteArray(64)
    var length = 0
        private set

    fun append(b: Int) {
        ensure(1)
        buffer[length++] = b.toByte()
    }

    fun append(bytes: ByteArray, n: Int) {
        if (n <= 0) return
        ensure(n)
        bytes.copyInto(buffer, length, 0, n)
        length += n
    }

    private fun ensure(n: Int) {
        if (length + n > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, length + n))
    }

    fun toByteArray(): ByteArray = buffer.copyOf(length)
}

/** Writes sort key levels from collation elements, ported from ICU4J 77.1's `CollationKeys`. */
internal object CollationKeys {
    private class SortKeyLevel {
        var buffer = ByteArray(40)
        var len = 0

        fun isEmpty(): Boolean = len == 0

        fun appendByte(b: Int) {
            ensureCapacity(1)
            buffer[len++] = b.toByte()
        }

        fun appendWeight16(w: Int) {
            val b0 = (w ushr 8).toByte()
            val b1 = w.toByte()
            ensureCapacity(2)
            buffer[len++] = b0
            if (b1.toInt() != 0) buffer[len++] = b1
        }

        fun appendWeight32(w: Long) {
            val bytes = byteArrayOf((w ushr 24).toByte(), (w ushr 16).toByte(), (w ushr 8).toByte(), w.toByte())
            ensureCapacity(4)
            buffer[len++] = bytes[0]
            if (bytes[1].toInt() != 0) {
                buffer[len++] = bytes[1]
                if (bytes[2].toInt() != 0) {
                    buffer[len++] = bytes[2]
                    if (bytes[3].toInt() != 0) buffer[len++] = bytes[3]
                }
            }
        }

        fun appendReverseWeight16(w: Int) {
            val b0 = (w ushr 8).toByte()
            val b1 = w.toByte()
            ensureCapacity(2)
            if (b1.toInt() == 0) {
                buffer[len++] = b0
            } else {
                buffer[len] = b1
                buffer[len + 1] = b0
                len += 2
            }
        }

        fun appendTo(sink: SortKeySink) {
            sink.append(buffer, len - 1)
        }

        private fun ensureCapacity(n: Int) {
            if (len + n <= buffer.size) return
            var newCapacity = 2 * buffer.size
            val alt = len + 2 * n
            if (newCapacity < alt) newCapacity = alt
            if (newCapacity < 200) newCapacity = 200
            buffer = buffer.copyOf(newCapacity)
        }
    }

    private const val SEC_COMMON_LOW = Collation.COMMON_BYTE
    private const val SEC_COMMON_MIDDLE = SEC_COMMON_LOW + 0x20
    const val SEC_COMMON_HIGH = SEC_COMMON_LOW + 0x40
    private const val SEC_COMMON_MAX_COUNT = 0x21
    private const val CASE_LOWER_FIRST_COMMON_LOW = 1
    private const val CASE_LOWER_FIRST_COMMON_MIDDLE = 7
    private const val CASE_LOWER_FIRST_COMMON_HIGH = 13
    private const val CASE_LOWER_FIRST_COMMON_MAX_COUNT = 7
    private const val CASE_UPPER_FIRST_COMMON_LOW = 3
    private const val CASE_UPPER_FIRST_COMMON_MAX_COUNT = 13
    private const val TER_ONLY_COMMON_LOW = Collation.COMMON_BYTE
    private const val TER_ONLY_COMMON_MIDDLE = TER_ONLY_COMMON_LOW + 0x60
    private const val TER_ONLY_COMMON_HIGH = TER_ONLY_COMMON_LOW + 0xc0
    private const val TER_ONLY_COMMON_MAX_COUNT = 0x61
    private const val TER_LOWER_FIRST_COMMON_LOW = Collation.COMMON_BYTE
    private const val TER_LOWER_FIRST_COMMON_MIDDLE = TER_LOWER_FIRST_COMMON_LOW + 0x20
    private const val TER_LOWER_FIRST_COMMON_HIGH = TER_LOWER_FIRST_COMMON_LOW + 0x40
    private const val TER_LOWER_FIRST_COMMON_MAX_COUNT = 0x21
    private const val TER_UPPER_FIRST_COMMON_LOW = Collation.COMMON_BYTE + 0x80
    private const val TER_UPPER_FIRST_COMMON_MIDDLE = TER_UPPER_FIRST_COMMON_LOW + 0x20
    private const val TER_UPPER_FIRST_COMMON_HIGH = TER_UPPER_FIRST_COMMON_LOW + 0x40
    private const val TER_UPPER_FIRST_COMMON_MAX_COUNT = 0x21
    private const val QUAT_COMMON_LOW = 0x1c
    private const val QUAT_COMMON_MIDDLE = QUAT_COMMON_LOW + 0x70
    private const val QUAT_COMMON_HIGH = QUAT_COMMON_LOW + 0xE0
    private const val QUAT_COMMON_MAX_COUNT = 0x71
    private const val QUAT_SHIFTED_LIMIT_BYTE = QUAT_COMMON_LOW - 1

    private val levelMasks = intArrayOf(2, 6, 0x16, 0x36, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x36)

    fun writeSortKeyUpToQuaternary(iter: CollationIterator, compressibleBytes: BooleanArray, settings: CollationSettings, sink: SortKeySink, minLevel: Int) {
        val options = settings.options
        var levels = levelMasks[CollationSettings.getStrength(options)]
        if ((options and CollationSettings.CASE_LEVEL) != 0) levels = levels or Collation.CASE_LEVEL_FLAG
        levels = levels and ((1 shl minLevel) - 1).inv()
        if (levels == 0) return
        val variableTop = if ((options and CollationSettings.ALTERNATE_MASK) == 0) 0L else settings.variableTop + 1
        val tertiaryMask = CollationSettings.getTertiaryMask(options)
        val p234 = ByteArray(3)
        val cases = if ((levels and Collation.CASE_LEVEL_FLAG) != 0) SortKeyLevel() else null
        val secondaries = if ((levels and Collation.SECONDARY_LEVEL_FLAG) != 0) SortKeyLevel() else null
        val tertiaries = if ((levels and Collation.TERTIARY_LEVEL_FLAG) != 0) SortKeyLevel() else null
        val quaternaries = if ((levels and Collation.QUATERNARY_LEVEL_FLAG) != 0) SortKeyLevel() else null
        var prevReorderedPrimary = 0L
        var commonCases = 0
        var commonSecondaries = 0
        var commonTertiaries = 0
        var commonQuaternaries = 0
        var prevSecondary = 0
        var secSegmentStart = 0
        while (true) {
            iter.clearCEsIfNoneRemaining()
            var ce = iter.nextCE()
            var p = ce ushr 32
            if (p < variableTop && p > Collation.MERGE_SEPARATOR_PRIMARY) {
                if (commonQuaternaries != 0) {
                    --commonQuaternaries
                    while (commonQuaternaries >= QUAT_COMMON_MAX_COUNT) {
                        quaternaries!!.appendByte(QUAT_COMMON_MIDDLE)
                        commonQuaternaries -= QUAT_COMMON_MAX_COUNT
                    }
                    quaternaries!!.appendByte(QUAT_COMMON_LOW + commonQuaternaries)
                    commonQuaternaries = 0
                }
                do {
                    if ((levels and Collation.QUATERNARY_LEVEL_FLAG) != 0) {
                        if (settings.hasReordering()) p = settings.reorder(p)
                        if ((p.toInt() ushr 24) >= QUAT_SHIFTED_LIMIT_BYTE) quaternaries!!.appendByte(QUAT_SHIFTED_LIMIT_BYTE)
                        quaternaries!!.appendWeight32(p)
                    }
                    do {
                        ce = iter.nextCE()
                        p = ce ushr 32
                    } while (p == 0L)
                } while (p < variableTop && p > Collation.MERGE_SEPARATOR_PRIMARY)
            }
            if (p > Collation.NO_CE_PRIMARY && (levels and Collation.PRIMARY_LEVEL_FLAG) != 0) {
                val isCompressible = compressibleBytes[p.toInt() ushr 24]
                if (settings.hasReordering()) p = settings.reorder(p)
                val p1 = p.toInt() ushr 24
                if (!isCompressible || p1 != (prevReorderedPrimary.toInt() ushr 24)) {
                    if (prevReorderedPrimary != 0L) {
                        if (p < prevReorderedPrimary) {
                            if (p1 > Collation.MERGE_SEPARATOR_BYTE) sink.append(Collation.PRIMARY_COMPRESSION_LOW_BYTE)
                        } else {
                            sink.append(Collation.PRIMARY_COMPRESSION_HIGH_BYTE)
                        }
                    }
                    sink.append(p1)
                    prevReorderedPrimary = if (isCompressible) p else 0L
                }
                val p2 = (p ushr 16).toByte()
                if (p2.toInt() != 0) {
                    p234[0] = p2
                    p234[1] = (p ushr 8).toByte()
                    p234[2] = p.toByte()
                    sink.append(p234, if (p234[1].toInt() == 0) 1 else if (p234[2].toInt() == 0) 2 else 3)
                }
            }
            val lower32 = ce.toInt()
            if (lower32 == 0) continue
            if (secondaries != null) {
                val s = lower32 ushr 16
                if (s == 0) {
                    // nothing
                } else if (s == Collation.COMMON_WEIGHT16 &&
                    ((options and CollationSettings.BACKWARD_SECONDARY) == 0 || p != Collation.MERGE_SEPARATOR_PRIMARY)
                ) {
                    ++commonSecondaries
                } else if ((options and CollationSettings.BACKWARD_SECONDARY) == 0) {
                    if (commonSecondaries != 0) {
                        --commonSecondaries
                        while (commonSecondaries >= SEC_COMMON_MAX_COUNT) {
                            secondaries.appendByte(SEC_COMMON_MIDDLE)
                            commonSecondaries -= SEC_COMMON_MAX_COUNT
                        }
                        secondaries.appendByte(if (s < Collation.COMMON_WEIGHT16) SEC_COMMON_LOW + commonSecondaries else SEC_COMMON_HIGH - commonSecondaries)
                        commonSecondaries = 0
                    }
                    secondaries.appendWeight16(s)
                } else {
                    if (commonSecondaries != 0) {
                        --commonSecondaries
                        val remainder = commonSecondaries % SEC_COMMON_MAX_COUNT
                        secondaries.appendByte(if (prevSecondary < Collation.COMMON_WEIGHT16) SEC_COMMON_LOW + remainder else SEC_COMMON_HIGH - remainder)
                        commonSecondaries -= remainder
                        while (commonSecondaries > 0) {
                            secondaries.appendByte(SEC_COMMON_MIDDLE)
                            commonSecondaries -= SEC_COMMON_MAX_COUNT
                        }
                    }
                    if (p in 1..Collation.MERGE_SEPARATOR_PRIMARY) {
                        val secs = secondaries.buffer
                        var last = secondaries.len - 1
                        while (secSegmentStart < last) {
                            val b = secs[secSegmentStart]
                            secs[secSegmentStart++] = secs[last]
                            secs[last--] = b
                        }
                        secondaries.appendByte(if (p == Collation.NO_CE_PRIMARY) Collation.LEVEL_SEPARATOR_BYTE else Collation.MERGE_SEPARATOR_BYTE)
                        prevSecondary = 0
                        secSegmentStart = secondaries.len
                    } else {
                        secondaries.appendReverseWeight16(s)
                        prevSecondary = s
                    }
                }
            }
            if (cases != null) {
                val ignore = if (CollationSettings.getStrength(options) == Collator.PRIMARY) p == 0L else (lower32 ushr 16) == 0
                if (!ignore) {
                    var c = (lower32 ushr 8) and 0xff
                    if ((c and 0xc0) == 0 && c > Collation.LEVEL_SEPARATOR_BYTE) {
                        ++commonCases
                    } else {
                        if ((options and CollationSettings.UPPER_FIRST) == 0) {
                            if (commonCases != 0 && (c > Collation.LEVEL_SEPARATOR_BYTE || !cases.isEmpty())) {
                                --commonCases
                                while (commonCases >= CASE_LOWER_FIRST_COMMON_MAX_COUNT) {
                                    cases.appendByte(CASE_LOWER_FIRST_COMMON_MIDDLE shl 4)
                                    commonCases -= CASE_LOWER_FIRST_COMMON_MAX_COUNT
                                }
                                val b = if (c <= Collation.LEVEL_SEPARATOR_BYTE) CASE_LOWER_FIRST_COMMON_LOW + commonCases else CASE_LOWER_FIRST_COMMON_HIGH - commonCases
                                cases.appendByte(b shl 4)
                                commonCases = 0
                            }
                            if (c > Collation.LEVEL_SEPARATOR_BYTE) c = (CASE_LOWER_FIRST_COMMON_HIGH + (c ushr 6)) shl 4
                        } else {
                            if (commonCases != 0) {
                                --commonCases
                                while (commonCases >= CASE_UPPER_FIRST_COMMON_MAX_COUNT) {
                                    cases.appendByte(CASE_UPPER_FIRST_COMMON_LOW shl 4)
                                    commonCases -= CASE_UPPER_FIRST_COMMON_MAX_COUNT
                                }
                                cases.appendByte((CASE_UPPER_FIRST_COMMON_LOW + commonCases) shl 4)
                                commonCases = 0
                            }
                            if (c > Collation.LEVEL_SEPARATOR_BYTE) c = (CASE_UPPER_FIRST_COMMON_LOW - (c ushr 6)) shl 4
                        }
                        cases.appendByte(c)
                    }
                }
            }
            if (tertiaries != null) {
                var t = lower32 and tertiaryMask
                if (t == Collation.COMMON_WEIGHT16) {
                    ++commonTertiaries
                } else if ((tertiaryMask and 0x8000) == 0) {
                    if (commonTertiaries != 0) {
                        --commonTertiaries
                        while (commonTertiaries >= TER_ONLY_COMMON_MAX_COUNT) {
                            tertiaries.appendByte(TER_ONLY_COMMON_MIDDLE)
                            commonTertiaries -= TER_ONLY_COMMON_MAX_COUNT
                        }
                        tertiaries.appendByte(if (t < Collation.COMMON_WEIGHT16) TER_ONLY_COMMON_LOW + commonTertiaries else TER_ONLY_COMMON_HIGH - commonTertiaries)
                        commonTertiaries = 0
                    }
                    if (t > Collation.COMMON_WEIGHT16) t += 0xc000
                    tertiaries.appendWeight16(t)
                } else if ((options and CollationSettings.UPPER_FIRST) == 0) {
                    if (commonTertiaries != 0) {
                        --commonTertiaries
                        while (commonTertiaries >= TER_LOWER_FIRST_COMMON_MAX_COUNT) {
                            tertiaries.appendByte(TER_LOWER_FIRST_COMMON_MIDDLE)
                            commonTertiaries -= TER_LOWER_FIRST_COMMON_MAX_COUNT
                        }
                        tertiaries.appendByte(if (t < Collation.COMMON_WEIGHT16) TER_LOWER_FIRST_COMMON_LOW + commonTertiaries else TER_LOWER_FIRST_COMMON_HIGH - commonTertiaries)
                        commonTertiaries = 0
                    }
                    if (t > Collation.COMMON_WEIGHT16) t += 0x4000
                    tertiaries.appendWeight16(t)
                } else {
                    if (t <= Collation.NO_CE_WEIGHT16) {
                        // keep
                    } else if ((lower32 ushr 16) != 0) {
                        t = t xor 0xc000
                        if (t < (TER_UPPER_FIRST_COMMON_HIGH shl 8)) t -= 0x4000
                    } else {
                        t += 0x4000
                    }
                    if (commonTertiaries != 0) {
                        --commonTertiaries
                        while (commonTertiaries >= TER_UPPER_FIRST_COMMON_MAX_COUNT) {
                            tertiaries.appendByte(TER_UPPER_FIRST_COMMON_MIDDLE)
                            commonTertiaries -= TER_UPPER_FIRST_COMMON_MAX_COUNT
                        }
                        tertiaries.appendByte(if (t < (TER_UPPER_FIRST_COMMON_LOW shl 8)) TER_UPPER_FIRST_COMMON_LOW + commonTertiaries else TER_UPPER_FIRST_COMMON_HIGH - commonTertiaries)
                        commonTertiaries = 0
                    }
                    tertiaries.appendWeight16(t)
                }
            }
            if (quaternaries != null) {
                var q = lower32 and 0xffff
                if ((q and 0xc0) == 0 && q > Collation.NO_CE_WEIGHT16) {
                    ++commonQuaternaries
                } else if (q == Collation.NO_CE_WEIGHT16 && (options and CollationSettings.ALTERNATE_MASK) == 0 && quaternaries.isEmpty()) {
                    quaternaries.appendByte(Collation.LEVEL_SEPARATOR_BYTE)
                } else {
                    q = if (q == Collation.NO_CE_WEIGHT16) Collation.LEVEL_SEPARATOR_BYTE else 0xfc + ((q ushr 6) and 3)
                    if (commonQuaternaries != 0) {
                        --commonQuaternaries
                        while (commonQuaternaries >= QUAT_COMMON_MAX_COUNT) {
                            quaternaries.appendByte(QUAT_COMMON_MIDDLE)
                            commonQuaternaries -= QUAT_COMMON_MAX_COUNT
                        }
                        quaternaries.appendByte(if (q < QUAT_COMMON_LOW) QUAT_COMMON_LOW + commonQuaternaries else QUAT_COMMON_HIGH - commonQuaternaries)
                        commonQuaternaries = 0
                    }
                    quaternaries.appendByte(q)
                }
            }
            if ((lower32 ushr 24) == Collation.LEVEL_SEPARATOR_BYTE) break
        }
        if (secondaries != null) {
            sink.append(Collation.LEVEL_SEPARATOR_BYTE)
            secondaries.appendTo(sink)
        }
        if (cases != null) {
            sink.append(Collation.LEVEL_SEPARATOR_BYTE)
            val length = cases.len - 1
            var b = 0
            for (i in 0 until length) {
                val c = cases.buffer[i].toInt()
                if (b == 0) {
                    b = c
                } else {
                    sink.append(b or ((c shr 4) and 0xf))
                    b = 0
                }
            }
            if (b != 0) sink.append(b)
        }
        if (tertiaries != null) {
            sink.append(Collation.LEVEL_SEPARATOR_BYTE)
            tertiaries.appendTo(sink)
        }
        if (quaternaries != null) {
            sink.append(Collation.LEVEL_SEPARATOR_BYTE)
            quaternaries.appendTo(sink)
        }
    }
}
