package equibytes;

import clojure.lang.BigInt;
import clojure.lang.Ratio;

import java.math.BigDecimal;
import java.math.BigInteger;

final class NumberEncoder {
    private static final BigInteger FIVE = BigInteger.valueOf(5);
    private static final BigInteger TEN_POW_18 = BigInteger.valueOf(1_000_000_000_000_000_000L);
    /** Max |scale| where 10^|scale| fits in BigInteger's 2^31-1 bit range: floor((2^31 - 1) / log2(10)). */
    private static final int MAX_REPRESENTABLE_DECIMAL_SCALE = 646_456_992;
    private static final int DOUBLE_Q_MIN = -1074;
    private static final long DOUBLE_C_MIN = 1L << 52;
    private static final int SCHUBFACH_K_MIN = -324;
    private static final int SCHUBFACH_K_MAX = 292;
    private static final int SCHUBFACH_G_LEN = SCHUBFACH_K_MAX - SCHUBFACH_K_MIN + 1;

    private static final long[] POW5_LONG = new long[28];
    private static final long[] POW10_LONG = new long[19];
    private static final long[] MAX_LONG_FOR_POW10 = new long[19];
    private static final long[] SCHUBFACH_G1 = new long[SCHUBFACH_G_LEN];
    private static final long[] SCHUBFACH_G0 = new long[SCHUBFACH_G_LEN];

    static {
        long p5 = 1L;
        for (int i = 0; i < POW5_LONG.length; i++) {
            POW5_LONG[i] = p5;
            p5 *= 5L;
        }
        long p10 = 1L;
        for (int i = 0; i < POW10_LONG.length; i++) {
            POW10_LONG[i] = p10;
            MAX_LONG_FOR_POW10[i] = Long.MAX_VALUE / p10;
            p10 *= 10L;
        }
        BigInteger mask63 = BigInteger.valueOf(0x7FFF_FFFF_FFFF_FFFFL);
        for (int k = SCHUBFACH_K_MIN; k <= SCHUBFACH_K_MAX; k++) {
            int e = -k;
            int b = flog2pow10(e);
            int shift = 125 - b;
            BigInteger g;
            if (e >= 0) {
                BigInteger p = BigInteger.TEN.pow(e);
                g = (shift >= 0 ? p.shiftLeft(shift) : p.shiftRight(-shift)).add(BigInteger.ONE);
            } else {
                BigInteger p = BigInteger.TEN.pow(-e);
                g = BigInteger.ONE.shiftLeft(shift).divide(p).add(BigInteger.ONE);
            }
            int idx = k - SCHUBFACH_K_MIN;
            SCHUBFACH_G1[idx] = g.shiftRight(63).longValue();
            SCHUBFACH_G0[idx] = g.and(mask63).longValue();
        }
    }

    private NumberEncoder() {}

    /** Exact floor(e * log10(2)) for all e in [-1074, 971]. */
    private static int flog10pow2(int e) {
        return (e * 315_653) >> 20;
    }

    /** Exact floor(log10(3/4 * 2^e)) for all e in [-1074, 971]. */
    private static int flog10threeQuartersPow2(int e) {
        return (e * 315_653 - 131_008) >> 20;
    }

    /** Exact floor(e * log2(10)) for all e in [-324, 324]. */
    private static int flog2pow10(int e) {
        return (e * 1_741_647) >> 19;
    }

    /**
     * Exact Giulietti Schubfach round-to-odd product floor(cp * g / 2^127) | sticky,
     * where g = g1 * 2^63 + g0 (g1, g0, cp all non-negative signed 63-bit longs).
     */
    private static long rop(long g1, long g0, long cp) {
        long lo0 = g0 * cp;
        long hi0 = Math.multiplyHigh(g0, cp);
        long x1 = (hi0 << 1) | (lo0 >>> 63);
        long lo1 = g1 * cp;
        long hi1 = Math.multiplyHigh(g1, cp);
        long sumLo = lo1 + x1;
        long q = hi1 + (Long.compareUnsigned(sumLo, lo1) < 0 ? 1L : 0L);
        return sumLo != 0L ? (q | 1L) : q;
    }

    static void writeInteger(ByteBuf buf, long v) {
        buf.writeByte(WireTags.TAG_INT);
        writeIntPayload(buf, v);
    }

    static void writeBigInteger(ByteBuf buf, BigInteger bi) {
        buf.writeByte(WireTags.TAG_INT);
        writeBigIntegerPayload(buf, bi);
    }

    static void writeBigInt(ByteBuf buf, BigInt bi) {
        if (bi.bipart == null) {
            writeInteger(buf, bi.lpart);
        } else {
            writeBigInteger(buf, bi.bipart);
        }
    }

    static void writeDouble(ByteBuf buf, double d) {
        long bits = Double.doubleToRawLongBits(d);
        int bq = (int) (bits >>> 52) & 0x7FF;
        long t = bits & 0x000F_FFFF_FFFF_FFFFL;
        if (bq == 0x7FF) {
            if (t != 0L) {
                buf.writeByte(WireTags.TAG_NAN);
            } else {
                buf.writeByte(bits >= 0L ? WireTags.TAG_POS_INF : WireTags.TAG_NEG_INF);
            }
            return;
        }
        if (bq == 0 && t == 0L) {
            writeInteger(buf, 0L);
            return;
        }

        boolean neg = bits < 0L;
        long c;
        int q;
        if (bq > 0) {
            q = bq - 1075;
            c = DOUBLE_C_MIN | t;
        } else {
            q = DOUBLE_Q_MIN;
            c = t;
            // Smallest two positive subnormals match JDK 19+ Double.toString (4.9E-324, 9.9E-324)
            if (c < 3L) {
                long m = (c == 1L) ? 49L : 99L;
                writeDecimalLong(buf, neg ? -m : m, 325);
                return;
            }
        }

        // Exact integer and small exact dyadic fraction fast paths (zero allocation, no Schubfach)
        if (q == 0) {
            writeInteger(buf, neg ? -c : c);
            return;
        }
        if (q < 0) {
            int tz = Long.numberOfTrailingZeros(c);
            int fracBits = -q - tz;
            if (fracBits <= 0) {
                long v = c >>> -q;
                writeInteger(buf, neg ? -v : v);
                return;
            }
            if (fracBits <= 12) {
                long m = c >>> tz;
                // Proven: 5^(fracBits - 1) < 2^(54 - bitLen(m)) guarantees m / 2^fracBits
                // is already the shortest round-trip decimal for d.
                if ((64 - Long.numberOfLeadingZeros(m)) <= 53 - 3 * fracBits) {
                    buf.writeByte(WireTags.TAG_RATIO);
                    writeIntPayload(buf, neg ? -m : m);
                    writeIntPayload(buf, 1L << fracBits);
                    return;
                }
            }
        } else if (q == 1 && c == DOUBLE_C_MIN) {
            // Exact +/-2^53 (9007199254740992.0)
            long v = 1L << 53;
            writeInteger(buf, neg ? -v : v);
            return;
        }

        // Allocation-free Schubfach (Giulietti / OpenJDK JDK-4511638) -> shortest decimal (sig * 10^k)
        boolean out = (c & 1L) == 0L;
        long cb = c << 2;
        long cbr = cb + 2L;
        long cbl;
        int k;
        if (c != DOUBLE_C_MIN || q == DOUBLE_Q_MIN) {
            cbl = cb - 2L;
            k = flog10pow2(q);
        } else {
            cbl = cb - 1L;
            k = flog10threeQuartersPow2(q);
        }
        int h = q + flog2pow10(-k) + 2;
        int idx = k - SCHUBFACH_K_MIN;
        long g1 = SCHUBFACH_G1[idx];
        long g0 = SCHUBFACH_G0[idx];

        long vb = rop(g1, g0, cb << h);
        long vbl = rop(g1, g0, cbl << h);
        long vbr = rop(g1, g0, cbr << h);
        long lower = vbl + (out ? 0L : 1L);
        long upper = vbr - (out ? 0L : 1L);

        long s = vb >>> 2;
        long sig;
        if (s >= 100L) {
            long t10 = s / 10L;
            long sp = t10 * 10L;
            boolean upIn = lower <= (sp << 2);
            boolean wpIn = ((sp + 10L) << 2) <= upper;
            // Across all finite double exponents q != 0, 2^q / 10^k < 9.99 < 10,
            // so upper - lower < 40 and upIn & wpIn cannot both be true.
            if (upIn != wpIn) {
                sig = upIn ? sp : (sp + 10L);
                writeDecimalLong(buf, neg ? -sig : sig, -k);
                return;
            }
        }

        boolean uIn = lower <= (s << 2);
        boolean wIn = ((s + 1L) << 2) <= upper;
        if (uIn != wIn) {
            sig = uIn ? s : (s + 1L);
        } else {
            long mid = (s << 2) + 2L;
            if (vb < mid) {
                sig = s;
            } else if (vb > mid) {
                sig = s + 1L;
            } else {
                sig = ((s & 1L) == 0L) ? s : (s + 1L);
            }
        }
        writeDecimalLong(buf, neg ? -sig : sig, -k);
    }

    static void writeBigDecimal(ByteBuf buf, BigDecimal bd, int maxScale) {
        if (bd.signum() == 0) {
            writeInteger(buf, 0L);
            return;
        }
        BigDecimal stripped;
        try {
            stripped = bd.stripTrailingZeros();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(
                    "BigDecimal scale out of representable range for canonical serialization: " + bd.scale(), e);
        }
        int scale = stripped.scale();
        long absScale = Math.abs((long) scale);
        if (absScale > MAX_REPRESENTABLE_DECIMAL_SCALE) {
            throw new IllegalArgumentException(
                    "BigDecimal scale out of representable range for canonical serialization: " + scale);
        }
        if (absScale > maxScale) {
            throw new IllegalArgumentException(
                    "BigDecimal scale exceeds maximum allowed (" + maxScale + "): " + scale);
        }
        BigInteger unscaled = stripped.unscaledValue();
        if (unscaled.bitLength() < 64) {
            writeDecimalLong(buf, unscaled.longValue(), scale);
        } else {
            writeDecimalBig(buf, unscaled, scale);
        }
    }

    static void writeRatio(ByteBuf buf, Ratio r) {
        BigInteger n = r.numerator;
        BigInteger d = r.denominator;
        if (d.signum() == 0) {
            throw new IllegalArgumentException("Cannot canonically serialize Ratio with zero denominator");
        }
        if (n.signum() == 0) {
            writeInteger(buf, 0L);
            return;
        }
        if (d.signum() < 0) {
            n = n.negate();
            d = d.negate();
        }
        BigInteger g = n.gcd(d);
        if (!g.equals(BigInteger.ONE)) {
            n = n.divide(g);
            d = d.divide(g);
        }
        if (d.equals(BigInteger.ONE)) {
            writeBigInteger(buf, n);
            return;
        }
        buf.writeByte(WireTags.TAG_RATIO);
        writeBigIntegerPayload(buf, n);
        writeBigIntegerPayload(buf, d);
    }

    static void writeClojureDouble(ByteBuf buf, double d) {
        long bits = (d == 0.0) ? 0L : Double.doubleToLongBits(d);
        buf.ensureCapacity(9);
        byte[] data = buf.data;
        int p = buf.pos;
        data[p] = (byte) WireTags.TAG_DOUBLE;
        ByteBuf.LONG_BE.set(data, p + 1, bits);
        buf.pos = p + 9;
    }

    static void writeClojureBigDecimal(ByteBuf buf, BigDecimal bd) {
        buf.writeByte(WireTags.TAG_BIGDECIMAL);
        if (bd.signum() == 0) {
            writeIntPayload(buf, 0L);
            writeIntPayload(buf, 0L);
            return;
        }
        BigInteger unscaled = bd.unscaledValue();
        if (unscaled.bitLength() < 64) {
            long u = unscaled.longValue();
            long scale = bd.scale();
            while ((u % 10L) == 0L) {
                u /= 10L;
                scale--;
            }
            writeIntPayload(buf, u);
            writeIntPayload(buf, scale);
            return;
        }
        try {
            BigDecimal stripped = bd.stripTrailingZeros();
            writeBigIntegerPayload(buf, stripped.unscaledValue());
            writeIntPayload(buf, stripped.scale());
        } catch (ArithmeticException e) {
            long scale = bd.scale();
            BigInteger u = unscaled;
            while (true) {
                BigInteger[] qr = u.divideAndRemainder(TEN_POW_18);
                if (qr[1].signum() == 0) {
                    u = qr[0];
                    scale -= 18L;
                } else {
                    break;
                }
            }
            while (true) {
                BigInteger[] qr = u.divideAndRemainder(BigInteger.TEN);
                if (qr[1].signum() == 0) {
                    u = qr[0];
                    scale--;
                } else {
                    break;
                }
            }
            writeBigIntegerPayload(buf, u);
            writeIntPayload(buf, scale);
        }
    }

    static void writeClojureRatio(ByteBuf buf, Ratio r) {
        BigInteger n = r.numerator;
        BigInteger d = r.denominator;
        if (d.signum() == 0) {
            throw new IllegalArgumentException("Cannot canonically serialize Ratio with zero denominator");
        }
        if (n.signum() == 0) {
            buf.writeByte(WireTags.TAG_RATIO);
            writeIntPayload(buf, 0L);
            writeIntPayload(buf, 1L);
            return;
        }
        if (d.signum() < 0) {
            n = n.negate();
            d = d.negate();
        }
        BigInteger g = n.gcd(d);
        if (!g.equals(BigInteger.ONE)) {
            n = n.divide(g);
            d = d.divide(g);
        }
        buf.writeByte(WireTags.TAG_RATIO);
        writeBigIntegerPayload(buf, n);
        writeBigIntegerPayload(buf, d);
    }

    static void writeStrictByte(ByteBuf buf, byte v) {
        buf.ensureCapacity(2);
        byte[] data = buf.data;
        int p = buf.pos;
        data[p] = (byte) WireTags.TAG_BYTE;
        data[p + 1] = v;
        buf.pos = p + 2;
    }

    static void writeStrictShort(ByteBuf buf, short v) {
        buf.ensureCapacity(3);
        byte[] data = buf.data;
        int p = buf.pos;
        data[p] = (byte) WireTags.TAG_SHORT;
        ByteBuf.SHORT_BE.set(data, p + 1, v);
        buf.pos = p + 3;
    }

    static void writeStrictInt(ByteBuf buf, int v) {
        buf.ensureCapacity(5);
        byte[] data = buf.data;
        int p = buf.pos;
        data[p] = (byte) WireTags.TAG_INT32;
        ByteBuf.INT_BE.set(data, p + 1, v);
        buf.pos = p + 5;
    }

    static void writeStrictLong(ByteBuf buf, long v) {
        buf.ensureCapacity(9);
        byte[] data = buf.data;
        int p = buf.pos;
        data[p] = (byte) WireTags.TAG_INT64;
        ByteBuf.LONG_BE.set(data, p + 1, v);
        buf.pos = p + 9;
    }

    static void writeStrictBigInt(ByteBuf buf, BigInt bi) {
        buf.writeByte(WireTags.TAG_BIGINT);
        if (bi.bipart == null) {
            writeIntPayload(buf, bi.lpart);
        } else {
            writeBigIntegerPayload(buf, bi.bipart);
        }
    }

    static void writeStrictBigInteger(ByteBuf buf, BigInteger bi) {
        buf.writeByte(WireTags.TAG_BIGINTEGER);
        writeBigIntegerPayload(buf, bi);
    }

    static void writeStrictFloat(ByteBuf buf, float f) {
        int bits = Float.floatToIntBits(f);
        buf.ensureCapacity(5);
        byte[] data = buf.data;
        int p = buf.pos;
        data[p] = (byte) WireTags.TAG_FLOAT32;
        ByteBuf.INT_BE.set(data, p + 1, bits);
        buf.pos = p + 5;
    }

    static void writeStrictDouble(ByteBuf buf, double d) {
        long bits = Double.doubleToLongBits(d);
        buf.ensureCapacity(9);
        byte[] data = buf.data;
        int p = buf.pos;
        data[p] = (byte) WireTags.TAG_DOUBLE;
        ByteBuf.LONG_BE.set(data, p + 1, bits);
        buf.pos = p + 9;
    }

    static void writeStrictBigDecimal(ByteBuf buf, BigDecimal bd) {
        buf.writeByte(WireTags.TAG_BIGDECIMAL);
        writeBigIntegerPayload(buf, bd.unscaledValue());
        writeIntPayload(buf, bd.scale());
    }

    static void writeStrictRatio(ByteBuf buf, Ratio r) {
        if (r.denominator.signum() == 0) {
            throw new IllegalArgumentException("Cannot canonically serialize Ratio with zero denominator");
        }
        buf.writeByte(WireTags.TAG_RATIO);
        writeBigIntegerPayload(buf, r.numerator);
        writeBigIntegerPayload(buf, r.denominator);
    }

    private static void writeDecimalLong(ByteBuf buf, long unscaled, int scale) {
        while (scale > 0 && (unscaled % 10L) == 0L) {
            unscaled /= 10L;
            scale--;
        }
        if (scale == 0) {
            writeInteger(buf, unscaled);
            return;
        }
        if (scale < 0) {
            int shift = -scale;
            if (shift < POW10_LONG.length && unscaled != Long.MIN_VALUE
                    && Math.abs(unscaled) <= MAX_LONG_FOR_POW10[shift]) {
                writeInteger(buf, unscaled * POW10_LONG[shift]);
            } else {
                writeBigInteger(buf, BigInteger.valueOf(unscaled).multiply(BigInteger.TEN.pow(shift)));
            }
            return;
        }

        // scale > 0 and unscaled is not divisible by 10, so divisible by at most one of 2 or 5.
        if ((unscaled & 1L) == 0L) {
            int twos = Math.min(scale, Long.numberOfTrailingZeros(unscaled));
            long num = unscaled >> twos;
            int remTwos = scale - twos;
            if (scale < POW5_LONG.length && remTwos < 63
                    && Long.numberOfLeadingZeros(POW5_LONG[scale]) > remTwos) {
                long den = POW5_LONG[scale] << remTwos;
                buf.writeByte(WireTags.TAG_RATIO);
                writeIntPayload(buf, num);
                writeIntPayload(buf, den);
            } else {
                BigInteger den = FIVE.pow(scale).shiftLeft(remTwos);
                buf.writeByte(WireTags.TAG_RATIO);
                writeIntPayload(buf, num);
                writeBigIntegerPayload(buf, den);
            }
        } else {
            long num = unscaled;
            int fives = 0;
            while (fives < scale && (num % 5L) == 0L) {
                num /= 5L;
                fives++;
            }
            int remFives = scale - fives;
            if (remFives < POW5_LONG.length && scale < 63
                    && Long.numberOfLeadingZeros(POW5_LONG[remFives]) > scale) {
                long den = POW5_LONG[remFives] << scale;
                buf.writeByte(WireTags.TAG_RATIO);
                writeIntPayload(buf, num);
                writeIntPayload(buf, den);
            } else {
                BigInteger den = FIVE.pow(remFives).shiftLeft(scale);
                buf.writeByte(WireTags.TAG_RATIO);
                writeIntPayload(buf, num);
                writeBigIntegerPayload(buf, den);
            }
        }
    }

    private static void writeDecimalBig(ByteBuf buf, BigInteger unscaled, int scale) {
        if (scale == 0) {
            writeBigInteger(buf, unscaled);
            return;
        }
        if (scale < 0) {
            writeBigInteger(buf, unscaled.multiply(BigInteger.TEN.pow(-scale)));
            return;
        }

        // Caller stripped trailing zeros, so unscaled is not divisible by 10.
        if (!unscaled.testBit(0)) {
            int twos = Math.min(scale, unscaled.getLowestSetBit());
            BigInteger num = unscaled.shiftRight(twos);
            BigInteger den = FIVE.pow(scale).shiftLeft(scale - twos);
            buf.writeByte(WireTags.TAG_RATIO);
            writeBigIntegerPayload(buf, num);
            writeBigIntegerPayload(buf, den);
        } else {
            BigInteger num = unscaled;
            int fives = 0;
            while (fives < scale) {
                BigInteger[] qr = num.divideAndRemainder(FIVE);
                if (qr[1].signum() == 0) {
                    num = qr[0];
                    fives++;
                } else {
                    break;
                }
            }
            BigInteger den = FIVE.pow(scale - fives).shiftLeft(scale);
            buf.writeByte(WireTags.TAG_RATIO);
            writeBigIntegerPayload(buf, num);
            writeBigIntegerPayload(buf, den);
        }
    }

    /**
     * Minimal signed big-endian two's-complement encoding matching BigInteger.toByteArray().
     */
    static void writeIntPayload(ByteBuf buf, long v) {
        long mask = v >> 63;
        int sigBits = 64 - Long.numberOfLeadingZeros(v ^ mask);
        int len = (sigBits >> 3) + 1;
        buf.ensureCapacity(1 + len);
        byte[] d = buf.data;
        int p = buf.pos;
        d[p++] = (byte) len;
        for (int shift = (len - 1) << 3; shift >= 0; shift -= 8) {
            d[p++] = (byte) (v >>> shift);
        }
        buf.pos = p;
    }

    static void writeBigIntegerPayload(ByteBuf buf, BigInteger bi) {
        if (bi.bitLength() < 64) {
            writeIntPayload(buf, bi.longValue());
            return;
        }
        byte[] bytes = bi.toByteArray();
        buf.writeVarInt(bytes.length);
        buf.writeBytes(bytes, 0, bytes.length);
    }
}
