package equibytes;

import clojure.lang.Namespace;
import clojure.lang.Symbol;
import clojure.lang.Var;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Period;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.UUID;
import java.util.regex.Pattern;

final class ValueEncoders {
    private static final int BOOLEAN_CHUNK = 4096;
    private static final int SHORT_CHUNK = 2048;
    private static final int INT_CHUNK = 1024;
    private static final int LONG_CHUNK = 512;

    private ValueEncoders() {}

    static void writeUUID(ByteBuf buf, UUID uuid) {
        buf.ensureCapacity(17);
        byte[] d = buf.data;
        int p = buf.pos;
        d[p] = (byte) WireTags.TAG_UUID;
        ByteBuf.LONG_BE.set(d, p + 1, uuid.getMostSignificantBits());
        ByteBuf.LONG_BE.set(d, p + 9, uuid.getLeastSignificantBits());
        buf.pos = p + 17;
    }

    static void writeUtilDate(ByteBuf buf, Date d) {
        long ms = d.getTime();
        long epochSec = Math.floorDiv(ms, 1000L);
        int nano = (int) Math.floorMod(ms, 1000L) * 1_000_000;
        buf.ensureCapacity(13);
        byte[] data = buf.data;
        int p = buf.pos;
        data[p] = (byte) WireTags.TAG_DATE;
        ByteBuf.LONG_BE.set(data, p + 1, epochSec);
        ByteBuf.INT_BE.set(data, p + 9, nano);
        buf.pos = p + 13;
    }

    static void writeSqlTimestamp(ByteBuf buf, Timestamp ts) {
        long ms = ts.getTime();
        int nanos = ts.getNanos();
        if (nanos < 0 || nanos > 999_999_999 || Math.floorMod(ms, 1000L) != (nanos / 1_000_000)) {
            throw new IllegalArgumentException(
                    "Cannot canonically serialize Timestamp with inconsistent millis/nanos (ms="
                            + ms + ", nanos=" + nanos + ")");
        }
        long epochSec = Math.floorDiv(ms, 1000L);
        buf.ensureCapacity(13);
        byte[] data = buf.data;
        int p = buf.pos;
        data[p] = (byte) WireTags.TAG_DATE;
        ByteBuf.LONG_BE.set(data, p + 1, epochSec);
        ByteBuf.INT_BE.set(data, p + 9, nanos);
        buf.pos = p + 13;
    }

    static void writeInstant(ByteBuf buf, Instant inst) {
        buf.ensureCapacity(13);
        byte[] data = buf.data;
        int p = buf.pos;
        data[p] = (byte) WireTags.TAG_INSTANT;
        ByteBuf.LONG_BE.set(data, p + 1, inst.getEpochSecond());
        ByteBuf.INT_BE.set(data, p + 9, inst.getNano());
        buf.pos = p + 13;
    }

    static void writeLocalDate(ByteBuf buf, LocalDate ld) {
        buf.writeByte(WireTags.TAG_LOCAL_DATE);
        writeLocalDateFields(buf, ld);
    }

    static void writeLocalTime(ByteBuf buf, LocalTime lt) {
        buf.writeByte(WireTags.TAG_LOCAL_TIME);
        writeLocalTimeFields(buf, lt);
    }

    static void writeLocalDateTime(ByteBuf buf, LocalDateTime ldt) {
        buf.writeByte(WireTags.TAG_LOCAL_DATE_TIME);
        writeLocalDateFields(buf, ldt.toLocalDate());
        writeLocalTimeFields(buf, ldt.toLocalTime());
    }

    static void writeOffsetDateTime(ByteBuf buf, OffsetDateTime odt) {
        buf.writeByte(WireTags.TAG_OFFSET_DATE_TIME);
        writeLocalDateFields(buf, odt.toLocalDate());
        writeLocalTimeFields(buf, odt.toLocalTime());
        buf.writeIntBE(odt.getOffset().getTotalSeconds());
    }

    static void writeOffsetTime(ByteBuf buf, OffsetTime ot) {
        buf.writeByte(WireTags.TAG_OFFSET_TIME);
        writeLocalTimeFields(buf, ot.toLocalTime());
        buf.writeIntBE(ot.getOffset().getTotalSeconds());
    }

    static void writeZonedDateTime(ByteBuf buf, ZonedDateTime zdt) {
        buf.writeByte(WireTags.TAG_ZONED_DATE_TIME);
        writeLocalDateFields(buf, zdt.toLocalDate());
        writeLocalTimeFields(buf, zdt.toLocalTime());
        buf.writeIntBE(zdt.getOffset().getTotalSeconds());
        buf.writeString(zdt.getZone().getId());
    }

    static void writeZoneId(ByteBuf buf, ZoneId zone) {
        buf.writeByte(WireTags.TAG_ZONE_ID);
        buf.writeString(zone.getId());
    }

    static void writeDuration(ByteBuf buf, Duration d) {
        buf.writeByte(WireTags.TAG_DURATION);
        buf.writeLongBE(d.getSeconds());
        buf.writeIntBE(d.getNano());
    }

    static void writePeriod(ByteBuf buf, Period p) {
        buf.writeByte(WireTags.TAG_PERIOD);
        buf.writeIntBE(p.getYears());
        buf.writeIntBE(p.getMonths());
        buf.writeIntBE(p.getDays());
    }

    static void writeYear(ByteBuf buf, Year y) {
        buf.writeByte(WireTags.TAG_YEAR);
        buf.writeIntBE(y.getValue());
    }

    static void writeYearMonth(ByteBuf buf, YearMonth ym) {
        buf.writeByte(WireTags.TAG_YEAR_MONTH);
        buf.writeIntBE(ym.getYear());
        buf.writeByte(ym.getMonthValue());
    }

    static void writeMonthDay(ByteBuf buf, MonthDay md) {
        buf.writeByte(WireTags.TAG_MONTH_DAY);
        buf.writeByte(md.getMonthValue());
        buf.writeByte(md.getDayOfMonth());
    }

    private static void writeLocalDateFields(ByteBuf buf, LocalDate ld) {
        buf.writeIntBE(ld.getYear());
        buf.writeByte(ld.getMonthValue());
        buf.writeByte(ld.getDayOfMonth());
    }

    private static void writeLocalTimeFields(ByteBuf buf, LocalTime lt) {
        buf.writeByte(lt.getHour());
        buf.writeByte(lt.getMinute());
        buf.writeByte(lt.getSecond());
        buf.writeIntBE(lt.getNano());
    }

    private static final ClassValue<byte[]> CLASS_HEADER = new ClassValue<>() {
        @Override
        protected byte[] computeValue(Class<?> cls) {
            return ByteBuf.encodeTaggedString(WireTags.TAG_CLASS, cls.getName());
        }
    };

    private static final ClassValue<byte[][]> ENUM_ENCODED = new ClassValue<>() {
        @Override
        protected byte[][] computeValue(Class<?> enumClass) {
            Object[] constants = enumClass.getEnumConstants();
            byte[][] table = new byte[constants.length][];
            String className = enumClass.getName();
            for (int i = 0; i < constants.length; i++) {
                Enum<?> constant = (Enum<?>) constants[i];
                ByteBuf b = new ByteBuf(1 + 5 + className.length() + 5 + constant.name().length());
                b.writeByte(WireTags.TAG_ENUM);
                b.writeString(className);
                b.writeString(constant.name());
                table[constant.ordinal()] = b.toByteArray();
            }
            return table;
        }
    };

    static void writeEnum(ByteBuf buf, Enum<?> e) {
        byte[] encoded = ENUM_ENCODED.get(e.getDeclaringClass())[e.ordinal()];
        buf.writeBytes(encoded, 0, encoded.length);
    }

    static void writePattern(ByteBuf buf, Pattern p) {
        buf.writeByte(WireTags.TAG_PATTERN);
        buf.writeString(p.pattern());
        buf.writeIntBE(p.flags());
    }

    static void writeClass(ByteBuf buf, Class<?> c) {
        byte[] header = CLASS_HEADER.get(c);
        buf.writeBytes(header, 0, header.length);
    }

    static void writeVar(ByteBuf buf, Var v) {
        if (v.ns == null || v.sym == null) {
            throw new IllegalArgumentException("Cannot canonically serialize non-interned Var");
        }
        Symbol nsName = v.ns.getName();
        if (Namespace.find(nsName) != v.ns || v.ns.findInternedVar(v.sym) != v) {
            throw new IllegalArgumentException(
                    "Cannot canonically serialize unmapped or stale Var: " + v);
        }
        String qualifier = nsName.getNamespace();
        if (qualifier == null) {
            buf.writeByte(WireTags.TAG_VAR);
        } else {
            // Keep the existing wire format for Vars in unqualified namespaces.
            buf.writeByte(WireTags.TAG_VAR_QUALIFIED_NS);
            buf.writeString(qualifier);
        }
        buf.writeString(nsName.getName());
        buf.writeString(v.sym.getName());
    }

    /**
     * Canonicalizes a URI to match java.net.URI.equals:
     * - scheme and server host are compared ASCII case-insensitively
     * - raw components are compared case-sensitively except %XX hex digits (case-insensitive)
     * - opaque vs hierarchical, server vs registry vs absent authority, and port are preserved
     */
    static void writeURI(ByteBuf buf, URI uri) {
        buf.writeByte(WireTags.TAG_URI);
        boolean opaque = uri.isOpaque();
        buf.writeByte(opaque ? 1 : 0);
        buf.writeNullableString(toLowerAscii(uri.getScheme()));
        buf.writeNullableString(normalizePercentHex(uri.getRawFragment()));
        if (opaque) {
            buf.writeNullableString(normalizePercentHex(uri.getRawSchemeSpecificPart()));
        } else {
            buf.writeNullableString(normalizePercentHex(uri.getRawPath()));
            buf.writeNullableString(normalizePercentHex(uri.getRawQuery()));
            String host = uri.getHost();
            if (host != null) {
                buf.writeByte(1);
                buf.writeNullableString(normalizePercentHex(uri.getRawUserInfo()));
                buf.writeString(toLowerAscii(host));
                buf.writeIntBE(uri.getPort());
            } else {
                String rawAuth = uri.getRawAuthority();
                if (rawAuth != null) {
                    buf.writeByte(2);
                    buf.writeString(normalizePercentHex(rawAuth));
                } else {
                    buf.writeByte(0);
                }
            }
        }
    }

    private static String toLowerAscii(String s) {
        if (s == null) {
            return null;
        }
        int len = s.length();
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                char[] chars = s.toCharArray();
                chars[i] = (char) (c + 32);
                for (int j = i + 1; j < len; j++) {
                    char cj = chars[j];
                    if (cj >= 'A' && cj <= 'Z') {
                        chars[j] = (char) (cj + 32);
                    }
                }
                return new String(chars);
            }
        }
        return s;
    }

    private static String normalizePercentHex(String s) {
        if (s == null) {
            return null;
        }
        int len = s.length();
        for (int i = 0; i < len - 2; i++) {
            if (s.charAt(i) == '%') {
                char h1 = s.charAt(i + 1);
                char h2 = s.charAt(i + 2);
                if (isLowerHex(h1) || isLowerHex(h2)) {
                    char[] chars = s.toCharArray();
                    for (int j = i; j < len - 2; j++) {
                        if (chars[j] == '%') {
                            char c1 = chars[j + 1];
                            char c2 = chars[j + 2];
                            if (isHex(c1) && isHex(c2)) {
                                if (isLowerHex(c1)) {
                                    chars[j + 1] = (char) (c1 - 32);
                                }
                                if (isLowerHex(c2)) {
                                    chars[j + 2] = (char) (c2 - 32);
                                }
                                j += 2;
                            }
                        }
                    }
                    return new String(chars);
                }
            }
        }
        return s;
    }

    private static boolean isLowerHex(char c) {
        return c >= 'a' && c <= 'f';
    }

    private static boolean isHex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    static void writeByteArray(ByteBuf buf, byte[] arr) {
        buf.writeByte(WireTags.TAG_BYTE_ARRAY);
        buf.writeVarInt(arr.length);
        buf.writeBytes(arr, 0, arr.length);
    }

    static void writeBooleanArray(ByteBuf buf, boolean[] arr) {
        buf.writeByte(WireTags.TAG_BOOLEAN_ARRAY);
        buf.writeVarInt(arr.length);
        buf.reserveIfInMemory(arr.length);
        for (int i = 0, len = arr.length; i < len; ) {
            int end = i + Math.min(BOOLEAN_CHUNK, len - i);
            buf.ensureCapacity(end - i);
            byte[] d = buf.data;
            int p = buf.pos;
            for (; i < end; i++) {
                d[p++] = arr[i] ? (byte) 1 : (byte) 0;
            }
            buf.pos = p;
        }
    }

    static void writeShortArray(ByteBuf buf, short[] arr) {
        buf.writeByte(WireTags.TAG_SHORT_ARRAY);
        buf.writeVarInt(arr.length);
        buf.reserveIfInMemory((long) arr.length << 1);
        for (int i = 0, len = arr.length; i < len; ) {
            int end = i + Math.min(SHORT_CHUNK, len - i);
            buf.ensureCapacity((end - i) << 1);
            byte[] d = buf.data;
            int p = buf.pos;
            for (; i < end; i++) {
                ByteBuf.SHORT_BE.set(d, p, arr[i]);
                p += 2;
            }
            buf.pos = p;
        }
    }

    static void writeCharArray(ByteBuf buf, char[] arr) {
        buf.writeByte(WireTags.TAG_CHAR_ARRAY);
        buf.writeVarInt(arr.length);
        buf.reserveIfInMemory((long) arr.length << 1);
        for (int i = 0, len = arr.length; i < len; ) {
            int end = i + Math.min(SHORT_CHUNK, len - i);
            buf.ensureCapacity((end - i) << 1);
            byte[] d = buf.data;
            int p = buf.pos;
            for (; i < end; i++) {
                ByteBuf.CHAR_BE.set(d, p, arr[i]);
                p += 2;
            }
            buf.pos = p;
        }
    }

    static void writeIntArray(ByteBuf buf, int[] arr) {
        buf.writeByte(WireTags.TAG_INT_ARRAY);
        buf.writeVarInt(arr.length);
        buf.reserveIfInMemory((long) arr.length << 2);
        for (int i = 0, len = arr.length; i < len; ) {
            int end = i + Math.min(INT_CHUNK, len - i);
            buf.ensureCapacity((end - i) << 2);
            byte[] d = buf.data;
            int p = buf.pos;
            for (; i < end; i++) {
                ByteBuf.INT_BE.set(d, p, arr[i]);
                p += 4;
            }
            buf.pos = p;
        }
    }

    static void writeLongArray(ByteBuf buf, long[] arr) {
        buf.writeByte(WireTags.TAG_LONG_ARRAY);
        buf.writeVarInt(arr.length);
        buf.reserveIfInMemory((long) arr.length << 3);
        for (int i = 0, len = arr.length; i < len; ) {
            int end = i + Math.min(LONG_CHUNK, len - i);
            buf.ensureCapacity((end - i) << 3);
            byte[] d = buf.data;
            int p = buf.pos;
            for (; i < end; i++) {
                ByteBuf.LONG_BE.set(d, p, arr[i]);
                p += 8;
            }
            buf.pos = p;
        }
    }

    static void writeFloatArray(ByteBuf buf, float[] arr) {
        buf.writeByte(WireTags.TAG_FLOAT_ARRAY);
        buf.writeVarInt(arr.length);
        buf.reserveIfInMemory((long) arr.length << 2);
        for (int i = 0, len = arr.length; i < len; ) {
            int end = i + Math.min(INT_CHUNK, len - i);
            buf.ensureCapacity((end - i) << 2);
            byte[] d = buf.data;
            int p = buf.pos;
            for (; i < end; i++) {
                float f = arr[i];
                int bits = (f == 0.0f) ? 0 : Float.floatToIntBits(f);
                ByteBuf.INT_BE.set(d, p, bits);
                p += 4;
            }
            buf.pos = p;
        }
    }

    static void writeDoubleArray(ByteBuf buf, double[] arr) {
        buf.writeByte(WireTags.TAG_DOUBLE_ARRAY);
        buf.writeVarInt(arr.length);
        buf.reserveIfInMemory((long) arr.length << 3);
        for (int i = 0, len = arr.length; i < len; ) {
            int end = i + Math.min(LONG_CHUNK, len - i);
            buf.ensureCapacity((end - i) << 3);
            byte[] d = buf.data;
            int p = buf.pos;
            for (; i < end; i++) {
                double v = arr[i];
                long bits = (v == 0.0) ? 0L : Double.doubleToLongBits(v);
                ByteBuf.LONG_BE.set(d, p, bits);
                p += 8;
            }
            buf.pos = p;
        }
    }
}
