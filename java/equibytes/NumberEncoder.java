package equibytes;

import clojure.lang.BigInt;
import clojure.lang.Ratio;

import java.math.BigDecimal;
import java.math.BigInteger;

final class NumberEncoder {
    static final int TAG_INT = 0x03;
    static final int TAG_RATIO = 0x04;
    static final int TAG_POS_INF = 0x05;
    static final int TAG_NEG_INF = 0x06;
    static final int TAG_NAN = 0x07;

    private static final double MAX_EXACT_INT_DOUBLE = 9007199254740992.0; // 2^53
    private static final BigInteger FIVE = BigInteger.valueOf(5);

    private static final long[] POW5_LONG = new long[28];
    private static final long[] POW10_LONG = new long[19];
    private static final long[] MAX_LONG_FOR_POW10 = new long[19];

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
    }

    private NumberEncoder() {}

    static void writeInteger(ByteBuf buf, long v) {
        buf.writeByte(TAG_INT);
        writeIntPayload(buf, v);
    }

    static void writeBigInteger(ByteBuf buf, BigInteger bi) {
        buf.writeByte(TAG_INT);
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
        if (Double.isNaN(d)) {
            buf.writeByte(TAG_NAN);
            return;
        }
        if (Double.isInfinite(d)) {
            buf.writeByte(d > 0.0 ? TAG_POS_INF : TAG_NEG_INF);
            return;
        }
        if (d == 0.0) {
            writeInteger(buf, 0L);
            return;
        }
        if (d >= -MAX_EXACT_INT_DOUBLE && d <= MAX_EXACT_INT_DOUBLE && d == Math.rint(d)) {
            writeInteger(buf, (long) d);
            return;
        }

        String s = Double.toString(d);
        int len = s.length();
        int i = 0;
        boolean neg = false;
        if (s.charAt(0) == '-') {
            neg = true;
            i = 1;
        }

        long mantissa = 0L;
        int fracDigits = 0;
        boolean seenDot = false;
        int exp = 0;

        while (i < len) {
            char c = s.charAt(i++);
            if (c >= '0' && c <= '9') {
                mantissa = mantissa * 10L + (c - '0');
                if (seenDot) {
                    fracDigits++;
                }
            } else if (c == '.') {
                seenDot = true;
            } else if (c == 'E' || c == 'e') {
                exp = Integer.parseInt(s, i, len, 10);
                break;
            }
        }

        if (neg) {
            mantissa = -mantissa;
        }
        int scale = fracDigits - exp;
        writeDecimalLong(buf, mantissa, scale);
    }

    static void writeBigDecimal(ByteBuf buf, BigDecimal bd) {
        if (bd.signum() == 0) {
            writeInteger(buf, 0L);
            return;
        }
        BigDecimal stripped = bd.stripTrailingZeros();
        int scale = stripped.scale();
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
        buf.writeByte(TAG_RATIO);
        writeBigIntegerPayload(buf, n);
        writeBigIntegerPayload(buf, d);
    }

    private static void writeDecimalLong(ByteBuf buf, long unscaled, int scale) {
        if (unscaled == 0L) {
            writeInteger(buf, 0L);
            return;
        }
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
                buf.writeByte(TAG_RATIO);
                writeIntPayload(buf, num);
                writeIntPayload(buf, den);
            } else {
                BigInteger den = FIVE.pow(scale).shiftLeft(remTwos);
                buf.writeByte(TAG_RATIO);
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
                buf.writeByte(TAG_RATIO);
                writeIntPayload(buf, num);
                writeIntPayload(buf, den);
            } else {
                BigInteger den = FIVE.pow(remFives).shiftLeft(scale);
                buf.writeByte(TAG_RATIO);
                writeIntPayload(buf, num);
                writeBigIntegerPayload(buf, den);
            }
        }
    }

    private static void writeDecimalBig(ByteBuf buf, BigInteger unscaled, int scale) {
        if (unscaled.signum() == 0) {
            writeInteger(buf, 0L);
            return;
        }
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
            buf.writeByte(TAG_RATIO);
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
            buf.writeByte(TAG_RATIO);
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
