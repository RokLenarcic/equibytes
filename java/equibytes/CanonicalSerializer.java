package equibytes;

import clojure.lang.AFn;
import clojure.lang.BigInt;
import clojure.lang.IChunk;
import clojure.lang.IChunkedSeq;
import clojure.lang.IKVReduce;
import clojure.lang.IMeta;
import clojure.lang.IObj;
import clojure.lang.IPersistentMap;
import clojure.lang.IPersistentSet;
import clojure.lang.IRecord;
import clojure.lang.ISeq;
import clojure.lang.Keyword;
import clojure.lang.PersistentArrayMap;
import clojure.lang.PersistentHashMap;
import clojure.lang.RT;
import clojure.lang.Ratio;
import clojure.lang.ReaderConditional;
import clojure.lang.Seqable;
import clojure.lang.Sequential;
import clojure.lang.Symbol;
import clojure.lang.TaggedLiteral;
import clojure.lang.Var;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.security.MessageDigest;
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
import java.util.Arrays;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public final class CanonicalSerializer {
    static final int BIT_IMETA = 1 << 8;
    static final int KIND_MASK = 0xFF;

    static final int KIND_UNSUPPORTED = 0;
    static final int KIND_CUSTOM = 1;
    static final int KIND_SHORT = 2;
    static final int KIND_BYTE = 3;
    static final int KIND_FLOAT = 4;
    static final int KIND_SYMBOL = 5;
    static final int KIND_CHAR = 6;
    static final int KIND_BIGINT = 7;
    static final int KIND_BIGINTEGER = 8;
    static final int KIND_BIGDECIMAL = 9;
    static final int KIND_RATIO = 10;
    static final int KIND_RECORD_MAP = 11;
    static final int KIND_RECORD_IPERSISTENT = 12;
    static final int KIND_IKV_MAP = 13;
    static final int KIND_JAVA_MAP = 14;
    static final int KIND_IPERSISTENT_MAP = 15;
    static final int KIND_JAVA_SET = 16;
    static final int KIND_IPERSISTENT_SET = 17;
    static final int KIND_RANDOM_ACCESS_LIST = 18;
    static final int KIND_ITERABLE_SEQ = 19;
    static final int KIND_RT_SEQ = 20;
    static final int KIND_MAP_ENTRY = 21;
    static final int KIND_UUID = 22;
    static final int KIND_UTIL_DATE = 23;
    static final int KIND_SQL_TIMESTAMP = 24;
    static final int KIND_INSTANT = 25;
    static final int KIND_LOCAL_DATE = 26;
    static final int KIND_LOCAL_TIME = 27;
    static final int KIND_LOCAL_DATE_TIME = 28;
    static final int KIND_OFFSET_DATE_TIME = 29;
    static final int KIND_OFFSET_TIME = 30;
    static final int KIND_ZONED_DATE_TIME = 31;
    static final int KIND_ZONE_ID = 32;
    static final int KIND_DURATION = 33;
    static final int KIND_PERIOD = 34;
    static final int KIND_YEAR = 35;
    static final int KIND_YEAR_MONTH = 36;
    static final int KIND_MONTH_DAY = 37;
    static final int KIND_ENUM = 38;
    static final int KIND_PATTERN = 39;
    static final int KIND_URI = 40;
    static final int KIND_CLASS = 41;
    static final int KIND_VAR = 42;
    static final int KIND_TAGGED_LITERAL = 43;
    static final int KIND_READER_CONDITIONAL = 44;
    static final int KIND_BYTE_ARRAY = 45;
    static final int KIND_BOOLEAN_ARRAY = 46;
    static final int KIND_SHORT_ARRAY = 47;
    static final int KIND_CHAR_ARRAY = 48;
    static final int KIND_INT_ARRAY = 49;
    static final int KIND_LONG_ARRAY = 50;
    static final int KIND_FLOAT_ARRAY = 51;
    static final int KIND_DOUBLE_ARRAY = 52;
    static final int KIND_OBJECT_ARRAY = 53;
    static final int KIND_COUNT = 54;

    private static final int MAX_RETAINED_ROOT = 65_536;
    private static final int MAX_RETAINED_SCRATCH = 65_536;
    private static final int MAX_RETAINED_SLOTS = 4096;
    private static final int MAX_RETAINED_FRAMES = 8;
    private static final int IKV_SEQ_FALLBACK_DEPTH = 64;
    private static final ThreadLocal<CanonicalSerializer> PARKED = new ThreadLocal<>();

    private static final ClassValue<byte[]> RECORD_HEADER = new ClassValue<>() {
        @Override
        protected byte[] computeValue(Class<?> cls) {
            return ByteBuf.encodeTaggedString(WireTags.TAG_RECORD, cls.getName());
        }
    };

    private static final ClassValue<byte[]> OBJECT_ARRAY_HEADER = new ClassValue<>() {
        @Override
        protected byte[] computeValue(Class<?> cls) {
            return ByteBuf.encodeTaggedString(WireTags.TAG_OBJECT_ARRAY, cls.getName());
        }
    };

    static final ClassValue<Integer> BUILTIN_KIND = new ClassValue<>() {
        @Override
        protected Integer computeValue(Class<?> cls) {
            int kind = classifyBuiltin(cls);
            if (kind != KIND_UNSUPPORTED && IObj.class.isAssignableFrom(cls)) {
                kind |= BIT_IMETA;
            }
            return kind;
        }
    };

    private static int classifyBuiltin(Class<?> cls) {
        if (cls.isArray()) {
            if (cls == byte[].class) return KIND_BYTE_ARRAY;
            if (cls == boolean[].class) return KIND_BOOLEAN_ARRAY;
            if (cls == short[].class) return KIND_SHORT_ARRAY;
            if (cls == char[].class) return KIND_CHAR_ARRAY;
            if (cls == int[].class) return KIND_INT_ARRAY;
            if (cls == long[].class) return KIND_LONG_ARRAY;
            if (cls == float[].class) return KIND_FLOAT_ARRAY;
            if (cls == double[].class) return KIND_DOUBLE_ARRAY;
            return KIND_OBJECT_ARRAY;
        }

        // String, Keyword, Long, Double, Boolean, and Integer are final and handled
        // directly in writeValue's exact-class fast path before reaching BUILTIN_KIND.
        if (cls == Short.class) return KIND_SHORT;
        if (cls == Byte.class) return KIND_BYTE;
        if (cls == Float.class) return KIND_FLOAT;
        if (cls == Symbol.class) return KIND_SYMBOL;
        if (cls == Character.class) return KIND_CHAR;
        if (cls == BigInt.class) return KIND_BIGINT;
        if (cls == Ratio.class) return KIND_RATIO;
        if (cls == UUID.class) return KIND_UUID;
        if (cls == Instant.class) return KIND_INSTANT;
        if (cls == LocalDate.class) return KIND_LOCAL_DATE;
        if (cls == LocalTime.class) return KIND_LOCAL_TIME;
        if (cls == LocalDateTime.class) return KIND_LOCAL_DATE_TIME;
        if (cls == OffsetDateTime.class) return KIND_OFFSET_DATE_TIME;
        if (cls == OffsetTime.class) return KIND_OFFSET_TIME;
        if (cls == ZonedDateTime.class) return KIND_ZONED_DATE_TIME;
        if (cls == Duration.class) return KIND_DURATION;
        if (cls == Period.class) return KIND_PERIOD;
        if (cls == Year.class) return KIND_YEAR;
        if (cls == YearMonth.class) return KIND_YEAR_MONTH;
        if (cls == MonthDay.class) return KIND_MONTH_DAY;
        if (cls == Pattern.class) return KIND_PATTERN;
        if (cls == URI.class) return KIND_URI;
        if (cls == Class.class) return KIND_CLASS;
        if (cls == TaggedLiteral.class) return KIND_TAGGED_LITERAL;
        if (cls == ReaderConditional.class) return KIND_READER_CONDITIONAL;

        if (BigInteger.class.isAssignableFrom(cls)) return KIND_BIGINTEGER;
        if (BigDecimal.class.isAssignableFrom(cls)) return KIND_BIGDECIMAL;
        if (ZoneId.class.isAssignableFrom(cls)) return KIND_ZONE_ID;
        if (Timestamp.class.isAssignableFrom(cls)) return KIND_SQL_TIMESTAMP;
        if (Date.class.isAssignableFrom(cls)) return KIND_UTIL_DATE;
        if (Enum.class.isAssignableFrom(cls)) return KIND_ENUM;
        if (Var.class.isAssignableFrom(cls)) return KIND_VAR;

        // Records MUST be classified before Map
        if (IRecord.class.isAssignableFrom(cls)) {
            if (Map.class.isAssignableFrom(cls)) return KIND_RECORD_MAP;
            if (IPersistentMap.class.isAssignableFrom(cls)) return KIND_RECORD_IPERSISTENT;
            return KIND_UNSUPPORTED;
        }
        if (IPersistentMap.class.isAssignableFrom(cls) && IKVReduce.class.isAssignableFrom(cls)) {
            return KIND_IKV_MAP;
        }
        if (Map.class.isAssignableFrom(cls)) return KIND_JAVA_MAP;
        if (IPersistentMap.class.isAssignableFrom(cls)) return KIND_IPERSISTENT_MAP;
        if (Set.class.isAssignableFrom(cls)) return KIND_JAVA_SET;
        if (IPersistentSet.class.isAssignableFrom(cls)) return KIND_IPERSISTENT_SET;
        if (Sequential.class.isAssignableFrom(cls) || List.class.isAssignableFrom(cls)) {
            if (RandomAccess.class.isAssignableFrom(cls) && List.class.isAssignableFrom(cls)) {
                return KIND_RANDOM_ACCESS_LIST;
            }
            if (ISeq.class.isAssignableFrom(cls)) {
                return KIND_RT_SEQ;
            }
            if (Iterable.class.isAssignableFrom(cls)) {
                return KIND_ITERABLE_SEQ;
            }
            if (Seqable.class.isAssignableFrom(cls)) {
                return KIND_RT_SEQ;
            }
            return KIND_UNSUPPORTED;
        }
        if (Map.Entry.class.isAssignableFrom(cls)) {
            return KIND_MAP_ENTRY;
        }
        return KIND_UNSUPPORTED;
    }

    private final ByteBuf rootBuf = new ByteBuf(512);
    private SerializerOptions options;
    private boolean includeMeta;
    private int numberPolicy;
    private SortFrame[] sortFrames;
    private int depth = 0;
    private IdentityHashMap<Class<?>, SerializerOptions.ResolvedHandler> ephemeralCache;
    private SingleEntryWriter singleEntryWriter;

    private CanonicalSerializer() {}

    private static CanonicalSerializer take(SerializerOptions options) {
        Objects.requireNonNull(options, "options");
        CanonicalSerializer ser = PARKED.get();
        if (ser != null) {
            PARKED.set(null);
        } else {
            ser = new CanonicalSerializer();
        }
        ser.options = options;
        ser.includeMeta = options.includeMeta;
        ser.numberPolicy = options.numberPolicy;
        return ser;
    }

    private static void release(CanonicalSerializer ser) {
        ser.options = null;
        ser.includeMeta = false;
        ser.numberPolicy = SerializerOptions.NUMBER_POLICY_VALUE;
        ser.ephemeralCache = null;
        if (ser.sortFrames != null) {
            int active = Math.min(ser.depth, ser.sortFrames.length);
            for (int i = 0; i < active; i++) {
                SortFrame f = ser.sortFrames[i];
                if (f != null) {
                    f.resetAndTrim();
                }
            }
            if (ser.sortFrames.length > MAX_RETAINED_FRAMES) {
                ser.sortFrames = Arrays.copyOf(ser.sortFrames, MAX_RETAINED_FRAMES);
            }
        }
        ser.depth = 0;
        ser.rootBuf.detachAndTrim(MAX_RETAINED_ROOT);
        if (PARKED.get() == null) {
            PARKED.set(ser);
        }
    }

    public static byte[] serialize(Object value, SerializerOptions options) {
        CanonicalSerializer ser = take(options);
        try {
            ByteBuf root = ser.rootBuf;
            root.attachInMemory();
            ser.writeValue(value, root);
            return root.toByteArray();
        } finally {
            release(ser);
        }
    }

    public static void writeTo(OutputStream out, Object value, SerializerOptions options) throws IOException {
        Objects.requireNonNull(out, "out");
        CanonicalSerializer ser = take(options);
        try {
            ByteBuf root = ser.rootBuf;
            root.attachOutputStream(out);
            ser.writeValue(value, root);
            root.flush();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        } finally {
            release(ser);
        }
    }

    public static void updateDigest(MessageDigest digest, Object value, SerializerOptions options) {
        Objects.requireNonNull(digest, "digest");
        CanonicalSerializer ser = take(options);
        try {
            ByteBuf root = ser.rootBuf;
            root.attachDigest(digest);
            ser.writeValue(value, root);
            root.flush();
        } finally {
            release(ser);
        }
    }

    private SortFrame acquireFrame(int minSize, boolean needVals) {
        if (sortFrames == null) {
            sortFrames = new SortFrame[4];
        } else if (depth >= sortFrames.length) {
            sortFrames = Arrays.copyOf(sortFrames, sortFrames.length << 1);
        }
        SortFrame frame = sortFrames[depth];
        if (frame == null) {
            frame = new SortFrame();
            sortFrames[depth] = frame;
        }
        frame.prepare(minSize, needVals);
        depth++;
        return frame;
    }

    private void releaseFrame() {
        depth--;
        SortFrame frame = sortFrames[depth];
        if (frame != null) {
            frame.resetAndTrim();
        }
    }

    private SingleEntryWriter singleEntryWriter() {
        if (singleEntryWriter == null) {
            singleEntryWriter = new SingleEntryWriter();
        }
        return singleEntryWriter;
    }

    private SerializerOptions.ResolvedHandler resolveCustom(Class<?> cls) {
        if (options.classCache != null) {
            return options.classCache.get(cls);
        }
        if (ephemeralCache == null) {
            ephemeralCache = new IdentityHashMap<>(16);
        }
        SerializerOptions.ResolvedHandler h = ephemeralCache.get(cls);
        if (h == null) {
            h = SerializerOptions.resolve(cls, options.encoders);
            ephemeralCache.put(cls, h);
        }
        return h;
    }

    private void writeValue(Object x, ByteBuf dest) {
        if (x == null) {
            dest.writeByte(WireTags.TAG_NIL);
            return;
        }

        Class<?> cls = x.getClass();

        // Ultra-hot exact-class fast path for common final non-IMeta built-in scalars
        // (none of these allow custom encoders)
        if (cls == String.class) {
            dest.writeByte(WireTags.TAG_STRING);
            dest.writeString((String) x);
            return;
        }
        if (cls == Keyword.class) {
            Keyword kw = (Keyword) x;
            dest.writeByte(WireTags.TAG_KEYWORD);
            dest.writeNullableString(kw.getNamespace());
            dest.writeString(kw.getName());
            return;
        }
        if (cls == Boolean.class) {
            dest.writeByte(((Boolean) x) ? WireTags.TAG_TRUE : WireTags.TAG_FALSE);
            return;
        }
        if (numberPolicy == SerializerOptions.NUMBER_POLICY_VALUE) {
            if (cls == Long.class) {
                NumberEncoder.writeInteger(dest, (Long) x);
                return;
            }
            if (cls == Double.class) {
                NumberEncoder.writeDouble(dest, (Double) x);
                return;
            }
            if (cls == Integer.class) {
                NumberEncoder.writeInteger(dest, ((Integer) x).longValue());
                return;
            }
        } else if (writeFastNumberWithPolicy(cls, x, dest)) {
            return;
        }

        if (options.encoders == null && !includeMeta) {
            dispatchBuiltin(BUILTIN_KIND.get(cls) & KIND_MASK, x, dest);
            return;
        }
        writeValueWithOptions(cls, x, dest);
    }

    private boolean writeFastNumberWithPolicy(Class<?> cls, Object x, ByteBuf dest) {
        if (cls == Long.class) {
            if (numberPolicy == SerializerOptions.NUMBER_POLICY_CLOJURE) {
                NumberEncoder.writeInteger(dest, (Long) x);
            } else {
                NumberEncoder.writeStrictLong(dest, (Long) x);
            }
            return true;
        }
        if (cls == Double.class) {
            if (numberPolicy == SerializerOptions.NUMBER_POLICY_CLOJURE) {
                NumberEncoder.writeClojureDouble(dest, (Double) x);
            } else {
                NumberEncoder.writeStrictDouble(dest, (Double) x);
            }
            return true;
        }
        if (cls == Integer.class) {
            if (numberPolicy == SerializerOptions.NUMBER_POLICY_CLOJURE) {
                NumberEncoder.writeInteger(dest, ((Integer) x).longValue());
            } else {
                NumberEncoder.writeStrictInt(dest, (Integer) x);
            }
            return true;
        }
        return false;
    }

    private void writeValueWithOptions(Class<?> cls, Object x, ByteBuf dest) {
        if (options.encoders == null) {
            int kindWithFlags = BUILTIN_KIND.get(cls);
            if ((kindWithFlags & BIT_IMETA) != 0) {
                IPersistentMap m = ((IMeta) x).meta();
                if (m != null) {
                    dest.writeByte(WireTags.TAG_META);
                    writeValue(m, dest);
                }
            }
            dispatchBuiltin(kindWithFlags & KIND_MASK, x, dest);
            return;
        }

        SerializerOptions.ResolvedHandler h = resolveCustom(cls);
        int kind = h.kind & KIND_MASK;
        if (kind == KIND_CUSTOM) {
            Object projected = h.customFn.invoke(x);
            if (projected == x) {
                throw new IllegalArgumentException(
                        "Custom encoder for " + h.customTypeId + " returned the input object itself");
            }
            dest.writeBytes(h.customHeader, 0, h.customHeader.length);
            writeValue(projected, dest);
            return;
        }
        if (includeMeta && (h.kind & BIT_IMETA) != 0) {
            IPersistentMap m = ((IMeta) x).meta();
            if (m != null) {
                dest.writeByte(WireTags.TAG_META);
                writeValue(m, dest);
            }
        }
        dispatchBuiltin(kind, x, dest);
    }

    private void dispatchBuiltin(int kind, Object x, ByteBuf dest) {
        switch (kind) {
            case KIND_SYMBOL: {
                Symbol sym = (Symbol) x;
                dest.writeByte(WireTags.TAG_SYMBOL);
                dest.writeNullableString(sym.getNamespace());
                dest.writeString(sym.getName());
                return;
            }
            case KIND_CHAR:
                dest.writeByte(WireTags.TAG_CHAR);
                dest.writeShortBE((Character) x);
                return;
            case KIND_RECORD_MAP: {
                byte[] header = RECORD_HEADER.get(x.getClass());
                dest.writeBytes(header, 0, header.length);
                SortFrame frame = collectJavaMapEntries((Map<?, ?>) x, dest);
                if (frame != null) {
                    emitAndReleaseSortedMapEntries(frame, dest);
                }
                dest.writeByte(WireTags.END_MARKER);
                return;
            }
            case KIND_RECORD_IPERSISTENT: {
                byte[] header = RECORD_HEADER.get(x.getClass());
                dest.writeBytes(header, 0, header.length);
                SortFrame frame = collectPersistentMapEntries((IPersistentMap) x, dest);
                if (frame != null) {
                    emitAndReleaseSortedMapEntries(frame, dest);
                }
                dest.writeByte(WireTags.END_MARKER);
                return;
            }
            case KIND_IKV_MAP: {
                dest.writeByte(WireTags.TAG_MAP);
                SortFrame frame = collectIkvMapEntries((IPersistentMap) x, dest);
                if (frame != null) {
                    emitAndReleaseSortedMapEntries(frame, dest);
                }
                dest.writeByte(WireTags.END_MARKER);
                return;
            }
            case KIND_JAVA_MAP: {
                dest.writeByte(WireTags.TAG_MAP);
                SortFrame frame = collectJavaMapEntries((Map<?, ?>) x, dest);
                if (frame != null) {
                    emitAndReleaseSortedMapEntries(frame, dest);
                }
                dest.writeByte(WireTags.END_MARKER);
                return;
            }
            case KIND_IPERSISTENT_MAP: {
                dest.writeByte(WireTags.TAG_MAP);
                SortFrame frame = collectPersistentMapEntries((IPersistentMap) x, dest);
                if (frame != null) {
                    emitAndReleaseSortedMapEntries(frame, dest);
                }
                dest.writeByte(WireTags.END_MARKER);
                return;
            }
            case KIND_JAVA_SET:
                dest.writeByte(WireTags.TAG_SET);
                writeJavaSetElements((Set<?>) x, dest);
                dest.writeByte(WireTags.END_MARKER);
                return;
            case KIND_IPERSISTENT_SET:
                dest.writeByte(WireTags.TAG_SET);
                writePersistentSetElements((IPersistentSet) x, dest);
                dest.writeByte(WireTags.END_MARKER);
                return;
            case KIND_RANDOM_ACCESS_LIST: {
                dest.writeByte(WireTags.TAG_SEQ);
                List<?> list = (List<?>) x;
                for (int i = 0, n = list.size(); i < n; i++) {
                    writeValue(list.get(i), dest);
                }
                dest.writeByte(WireTags.END_MARKER);
                return;
            }
            case KIND_ITERABLE_SEQ:
                dest.writeByte(WireTags.TAG_SEQ);
                for (Object elem : (Iterable<?>) x) {
                    writeValue(elem, dest);
                }
                dest.writeByte(WireTags.END_MARKER);
                return;
            case KIND_RT_SEQ:
                writeRtSeq(x, dest);
                return;
            case KIND_MAP_ENTRY: {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) x;
                dest.writeByte(WireTags.TAG_SEQ);
                writeValue(e.getKey(), dest);
                writeValue(e.getValue(), dest);
                dest.writeByte(WireTags.END_MARKER);
                return;
            }
            case KIND_TAGGED_LITERAL: {
                TaggedLiteral tl = (TaggedLiteral) x;
                dest.writeByte(WireTags.TAG_TAGGED_LITERAL);
                writeValue(tl.tag, dest);
                writeValue(tl.form, dest);
                return;
            }
            case KIND_READER_CONDITIONAL: {
                ReaderConditional rc = (ReaderConditional) x;
                dest.writeByte(WireTags.TAG_READER_CONDITIONAL);
                dest.writeByte(Boolean.TRUE.equals(rc.splicing) ? 1 : 0);
                writeValue(rc.form, dest);
                return;
            }
            case KIND_OBJECT_ARRAY: {
                Object[] arr = (Object[]) x;
                byte[] header = OBJECT_ARRAY_HEADER.get(arr.getClass());
                dest.writeBytes(header, 0, header.length);
                dest.writeVarInt(arr.length);
                for (int i = 0, n = arr.length; i < n; i++) {
                    writeValue(arr[i], dest);
                }
                return;
            }
            default:
                dispatchLeafBuiltin(kind, x, dest);
        }
    }

    private void dispatchLeafBuiltin(int kind, Object x, ByteBuf dest) {
        switch (kind) {
            case KIND_SHORT:
                if (numberPolicy != SerializerOptions.NUMBER_POLICY_STRICT) {
                    NumberEncoder.writeInteger(dest, ((Short) x).longValue());
                } else {
                    NumberEncoder.writeStrictShort(dest, (Short) x);
                }
                return;
            case KIND_BYTE:
                if (numberPolicy != SerializerOptions.NUMBER_POLICY_STRICT) {
                    NumberEncoder.writeInteger(dest, ((Byte) x).longValue());
                } else {
                    NumberEncoder.writeStrictByte(dest, (Byte) x);
                }
                return;
            case KIND_FLOAT:
                if (numberPolicy == SerializerOptions.NUMBER_POLICY_VALUE) {
                    NumberEncoder.writeDouble(dest, ((Float) x).doubleValue());
                } else if (numberPolicy == SerializerOptions.NUMBER_POLICY_CLOJURE) {
                    NumberEncoder.writeClojureDouble(dest, ((Float) x).doubleValue());
                } else {
                    NumberEncoder.writeStrictFloat(dest, (Float) x);
                }
                return;
            case KIND_BIGINT:
                if (numberPolicy != SerializerOptions.NUMBER_POLICY_STRICT) {
                    NumberEncoder.writeBigInt(dest, (BigInt) x);
                } else {
                    NumberEncoder.writeStrictBigInt(dest, (BigInt) x);
                }
                return;
            case KIND_BIGINTEGER:
                if (numberPolicy != SerializerOptions.NUMBER_POLICY_STRICT) {
                    NumberEncoder.writeBigInteger(dest, (BigInteger) x);
                } else {
                    NumberEncoder.writeStrictBigInteger(dest, (BigInteger) x);
                }
                return;
            case KIND_BIGDECIMAL:
                if (numberPolicy == SerializerOptions.NUMBER_POLICY_VALUE) {
                    NumberEncoder.writeBigDecimal(dest, (BigDecimal) x, options.maxBigDecimalScale);
                } else if (numberPolicy == SerializerOptions.NUMBER_POLICY_CLOJURE) {
                    NumberEncoder.writeClojureBigDecimal(dest, (BigDecimal) x);
                } else {
                    NumberEncoder.writeStrictBigDecimal(dest, (BigDecimal) x);
                }
                return;
            case KIND_RATIO:
                if (numberPolicy == SerializerOptions.NUMBER_POLICY_VALUE) {
                    NumberEncoder.writeRatio(dest, (Ratio) x);
                } else if (numberPolicy == SerializerOptions.NUMBER_POLICY_CLOJURE) {
                    NumberEncoder.writeClojureRatio(dest, (Ratio) x);
                } else {
                    NumberEncoder.writeStrictRatio(dest, (Ratio) x);
                }
                return;
            case KIND_UUID:
                ValueEncoders.writeUUID(dest, (UUID) x);
                return;
            case KIND_UTIL_DATE:
                ValueEncoders.writeUtilDate(dest, (Date) x);
                return;
            case KIND_SQL_TIMESTAMP:
                ValueEncoders.writeSqlTimestamp(dest, (Timestamp) x);
                return;
            case KIND_INSTANT:
                ValueEncoders.writeInstant(dest, (Instant) x);
                return;
            case KIND_LOCAL_DATE:
                ValueEncoders.writeLocalDate(dest, (LocalDate) x);
                return;
            case KIND_LOCAL_TIME:
                ValueEncoders.writeLocalTime(dest, (LocalTime) x);
                return;
            case KIND_LOCAL_DATE_TIME:
                ValueEncoders.writeLocalDateTime(dest, (LocalDateTime) x);
                return;
            case KIND_OFFSET_DATE_TIME:
                ValueEncoders.writeOffsetDateTime(dest, (OffsetDateTime) x);
                return;
            case KIND_OFFSET_TIME:
                ValueEncoders.writeOffsetTime(dest, (OffsetTime) x);
                return;
            case KIND_ZONED_DATE_TIME:
                ValueEncoders.writeZonedDateTime(dest, (ZonedDateTime) x);
                return;
            case KIND_ZONE_ID:
                ValueEncoders.writeZoneId(dest, (ZoneId) x);
                return;
            case KIND_DURATION:
                ValueEncoders.writeDuration(dest, (Duration) x);
                return;
            case KIND_PERIOD:
                ValueEncoders.writePeriod(dest, (Period) x);
                return;
            case KIND_YEAR:
                ValueEncoders.writeYear(dest, (Year) x);
                return;
            case KIND_YEAR_MONTH:
                ValueEncoders.writeYearMonth(dest, (YearMonth) x);
                return;
            case KIND_MONTH_DAY:
                ValueEncoders.writeMonthDay(dest, (MonthDay) x);
                return;
            case KIND_ENUM:
                ValueEncoders.writeEnum(dest, (Enum<?>) x);
                return;
            case KIND_PATTERN:
                ValueEncoders.writePattern(dest, (Pattern) x);
                return;
            case KIND_URI:
                ValueEncoders.writeURI(dest, (URI) x);
                return;
            case KIND_CLASS:
                ValueEncoders.writeClass(dest, (Class<?>) x);
                return;
            case KIND_VAR:
                ValueEncoders.writeVar(dest, (Var) x);
                return;
            case KIND_BYTE_ARRAY:
                ValueEncoders.writeByteArray(dest, (byte[]) x);
                return;
            case KIND_BOOLEAN_ARRAY:
                ValueEncoders.writeBooleanArray(dest, (boolean[]) x);
                return;
            case KIND_SHORT_ARRAY:
                ValueEncoders.writeShortArray(dest, (short[]) x);
                return;
            case KIND_CHAR_ARRAY:
                ValueEncoders.writeCharArray(dest, (char[]) x);
                return;
            case KIND_INT_ARRAY:
                ValueEncoders.writeIntArray(dest, (int[]) x);
                return;
            case KIND_LONG_ARRAY:
                ValueEncoders.writeLongArray(dest, (long[]) x);
                return;
            case KIND_FLOAT_ARRAY:
                ValueEncoders.writeFloatArray(dest, (float[]) x);
                return;
            case KIND_DOUBLE_ARRAY:
                ValueEncoders.writeDoubleArray(dest, (double[]) x);
                return;
            default:
                throw new IllegalArgumentException(
                        "Unsupported type for canonical serialization: " + x.getClass().getName());
        }
    }

    private void writeRtSeq(Object x, ByteBuf dest) {
        dest.writeByte(WireTags.TAG_SEQ);
        for (ISeq s = RT.seq(x); s != null; ) {
            if (s instanceof IChunkedSeq) {
                IChunkedSeq cs = (IChunkedSeq) s;
                IChunk chunk = cs.chunkedFirst();
                for (int i = 0, n = chunk.count(); i < n; i++) {
                    writeValue(chunk.nth(i), dest);
                }
                s = cs.chunkedNext();
            } else {
                writeValue(s.first(), dest);
                s = s.next();
            }
        }
        dest.writeByte(WireTags.END_MARKER);
    }

    private void writeJavaSetElements(Set<?> set, ByteBuf dest) {
        int size = set.size();
        if (size == 0) {
            return;
        }
        Iterator<?> it = set.iterator();
        if (!it.hasNext()) {
            return;
        }
        Object first = it.next();
        if (!it.hasNext()) {
            writeValue(first, dest);
            return;
        }
        SortFrame frame = acquireFrame(size, false);
        try {
            ByteBuf scratch = frame.scratch;
            long[] slices = frame.slices;
            int start = scratch.pos;
            writeValue(first, scratch);
            slices[0] = packSlice(start, scratch.pos);
            int count = 1;
            do {
                start = scratch.pos;
                writeValue(it.next(), scratch);
                int end = scratch.pos;
                if (count == slices.length) {
                    slices = frame.growSlices();
                }
                slices[count++] = packSlice(start, end);
            } while (it.hasNext());
            emitSortedSlices(frame, count, dest);
        } finally {
            releaseFrame();
        }
    }

    private void writePersistentSetElements(IPersistentSet set, ByteBuf dest) {
        int size = set.count();
        if (size == 0) {
            return;
        }
        ISeq s = RT.seq(set);
        if (s == null) {
            return;
        }
        ISeq next = s.next();
        if (next == null) {
            writeValue(s.first(), dest);
            return;
        }
        SortFrame frame = acquireFrame(size, false);
        try {
            ByteBuf scratch = frame.scratch;
            long[] slices = frame.slices;
            int start = scratch.pos;
            writeValue(s.first(), scratch);
            slices[0] = packSlice(start, scratch.pos);
            int count = 1;
            for (s = next; s != null; s = s.next()) {
                start = scratch.pos;
                writeValue(s.first(), scratch);
                int end = scratch.pos;
                if (count == slices.length) {
                    slices = frame.growSlices();
                }
                slices[count++] = packSlice(start, end);
            }
            emitSortedSlices(frame, count, dest);
        } finally {
            releaseFrame();
        }
    }

    private SortFrame collectIkvMapEntries(IPersistentMap map, ByteBuf dest) {
        int size = map.count();
        if (size == 0) {
            return null;
        }
        Class<?> cls = map.getClass();
        if (size == 1 && (cls == PersistentArrayMap.class || cls == PersistentHashMap.class)) {
            ((IKVReduce) map).kvreduce(singleEntryWriter(), dest);
            return null;
        }
        if (depth >= IKV_SEQ_FALLBACK_DEPTH && cls == PersistentHashMap.class) {
            // Avoid PersistentHashMap.kvreduce's internal HAMT recursion frames at deep nesting.
            return collectPersistentMapEntries(map, dest);
        }
        SortFrame frame = acquireFrame(size, true);
        try {
            ((IKVReduce) map).kvreduce(frame.collector, null);
            return frame;
        } catch (Throwable t) {
            releaseFrame();
            throw t;
        }
    }

    private SortFrame collectJavaMapEntries(Map<?, ?> map, ByteBuf dest) {
        int size = map.size();
        if (size == 0) {
            return null;
        }
        Iterable<?> entries = (map instanceof IPersistentMap) ? (IPersistentMap) map : map.entrySet();
        Iterator<?> it = entries.iterator();
        if (!it.hasNext()) {
            return null;
        }
        Map.Entry<?, ?> first = (Map.Entry<?, ?>) it.next();
        if (!it.hasNext()) {
            writeValue(first.getKey(), dest);
            writeValue(first.getValue(), dest);
            return null;
        }
        SortFrame frame = acquireFrame(size, true);
        try {
            ByteBuf scratch = frame.scratch;
            long[] slices = frame.slices;
            Object[] vals = frame.vals;
            int limit = frame.mapLimit;
            int start = scratch.pos;
            writeValue(first.getKey(), scratch);
            slices[0] = packSlice(start, scratch.pos);
            vals[0] = first.getValue();
            int count = 1;
            frame.count = 1;
            do {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) it.next();
                start = scratch.pos;
                writeValue(e.getKey(), scratch);
                int end = scratch.pos;
                if (count == limit) {
                    limit = frame.growSlicesAndVals(count);
                    slices = frame.slices;
                    vals = frame.vals;
                }
                slices[count] = packSlice(start, end);
                vals[count] = e.getValue();
                count++;
                frame.count = count;
            } while (it.hasNext());
            return frame;
        } catch (Throwable t) {
            releaseFrame();
            throw t;
        }
    }

    private SortFrame collectPersistentMapEntries(IPersistentMap map, ByteBuf dest) {
        int size = map.count();
        if (size == 0) {
            return null;
        }
        ISeq s = RT.seq(map);
        if (s == null) {
            return null;
        }
        ISeq next = s.next();
        if (next == null) {
            Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
            writeValue(e.getKey(), dest);
            writeValue(e.getValue(), dest);
            return null;
        }
        SortFrame frame = acquireFrame(size, true);
        try {
            ByteBuf scratch = frame.scratch;
            long[] slices = frame.slices;
            Object[] vals = frame.vals;
            int limit = frame.mapLimit;
            Map.Entry<?, ?> first = (Map.Entry<?, ?>) s.first();
            int start = scratch.pos;
            writeValue(first.getKey(), scratch);
            slices[0] = packSlice(start, scratch.pos);
            vals[0] = first.getValue();
            int count = 1;
            frame.count = 1;
            for (s = next; s != null; s = s.next()) {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
                start = scratch.pos;
                writeValue(e.getKey(), scratch);
                int end = scratch.pos;
                if (count == limit) {
                    limit = frame.growSlicesAndVals(count);
                    slices = frame.slices;
                    vals = frame.vals;
                }
                slices[count] = packSlice(start, end);
                vals[count] = e.getValue();
                count++;
                frame.count = count;
            }
            return frame;
        } catch (Throwable t) {
            releaseFrame();
            throw t;
        }
    }

    private final class SingleEntryWriter extends AFn {
        @Override
        public Object invoke(Object destObj, Object k, Object v) {
            ByteBuf dest = (ByteBuf) destObj;
            writeValue(k, dest);
            writeValue(v, dest);
            return dest;
        }
    }

    private final class SortFrame {
        final ByteBuf scratch = new ByteBuf(128);
        final MapKeyCollector collector = new MapKeyCollector(this);
        long[] slices;
        Object[] vals;
        long[] auxSlices;
        Object[] auxVals;
        int mapLimit;
        int count;

        void prepare(int minSize, boolean needVals) {
            scratch.reset();
            count = 0;
            int cap = Math.max(16, minSize);
            if (slices == null || slices.length < cap) {
                slices = new long[cap];
            }
            if (needVals) {
                if (vals == null || vals.length < cap) {
                    vals = new Object[cap];
                }
                mapLimit = Math.min(slices.length, vals.length);
            }
        }

        long[] growSlices() {
            int nextLen = slices.length << 1;
            slices = Arrays.copyOf(slices, nextLen);
            return slices;
        }

        int growSlicesAndVals(int requiredIndex) {
            int nextLen = Math.max(slices.length, vals.length);
            if (nextLen <= requiredIndex) {
                nextLen <<= 1;
            }
            if (slices.length < nextLen) {
                slices = Arrays.copyOf(slices, nextLen);
            }
            if (vals.length < nextLen) {
                vals = Arrays.copyOf(vals, nextLen);
            }
            mapLimit = nextLen;
            return nextLen;
        }

        long[] ensureAuxSlices(int n) {
            if (auxSlices == null || auxSlices.length < n) {
                auxSlices = new long[n];
            }
            return auxSlices;
        }

        Object[] ensureAuxVals(int n) {
            if (auxVals == null || auxVals.length < n) {
                auxVals = new Object[n];
            }
            return auxVals;
        }

        void resetAndTrim() {
            if (vals != null && count > 0) {
                Arrays.fill(vals, 0, Math.min(count, vals.length), null);
            }
            count = 0;
            scratch.resetAndTrim(MAX_RETAINED_SCRATCH, 128);
            if (slices != null && slices.length > MAX_RETAINED_SLOTS) {
                slices = null;
            }
            if (vals != null && vals.length > MAX_RETAINED_SLOTS) {
                vals = null;
            }
            if (auxSlices != null && auxSlices.length > MAX_RETAINED_SLOTS) {
                auxSlices = null;
            }
            if (auxVals != null && auxVals.length > MAX_RETAINED_SLOTS) {
                auxVals = null;
            }
        }
    }

    private final class MapKeyCollector extends AFn {
        private final SortFrame frame;

        MapKeyCollector(SortFrame frame) {
            this.frame = frame;
        }

        @Override
        public Object invoke(Object acc, Object k, Object v) {
            ByteBuf scratch = frame.scratch;
            int start = scratch.pos;
            writeValue(k, scratch);
            int end = scratch.pos;
            int c = frame.count;
            if (c == frame.mapLimit) {
                frame.growSlicesAndVals(c);
            }
            frame.slices[c] = packSlice(start, end);
            frame.vals[c] = v;
            frame.count = c + 1;
            return acc;
        }
    }

    private void emitAndReleaseSortedMapEntries(SortFrame frame, ByteBuf dest) {
        try {
            int count = frame.count;
            if (count == 0) {
                return;
            }
            byte[] keyData = frame.scratch.data;
            long[] keySlices = frame.slices;
            Object[] vals = frame.vals;
            sortMapEntries(frame, keyData, keySlices, vals, count);
            int i = 0;
            while (i < count) {
                long slice = keySlices[i];
                int start = (int) (slice >>> 32);
                int keyLen = ((int) slice) - start;

                int runEnd = i + 1;
                while (runEnd < count && compareSlices(keyData, slice, keySlices[runEnd]) == 0) {
                    runEnd++;
                }

                if (runEnd == i + 1) {
                    dest.writeBytes(keyData, start, keyLen);
                    Object val = vals[i];
                    vals[i] = null;
                    writeValue(val, dest);
                } else {
                    emitTiedMapValues(keyData, start, keyLen, vals, i, runEnd - i, dest);
                }
                i = runEnd;
            }
            frame.count = 0;
        } finally {
            releaseFrame();
        }
    }

    private void emitTiedMapValues(
            byte[] keyData, int keyStart, int keyLen,
            Object[] vals, int from, int tiedCount, ByteBuf dest) {
        SortFrame valFrame = acquireFrame(tiedCount, false);
        try {
            ByteBuf valScratch = valFrame.scratch;
            long[] valSlices = valFrame.slices;
            for (int t = 0; t < tiedCount; t++) {
                int vStart = valScratch.pos;
                Object val = vals[from + t];
                vals[from + t] = null;
                writeValue(val, valScratch);
                valSlices[t] = packSlice(vStart, valScratch.pos);
            }
            sortSlices(valFrame, valScratch.data, valSlices, tiedCount);
            byte[] valData = valScratch.data;
            for (int t = 0; t < tiedCount; t++) {
                dest.writeBytes(keyData, keyStart, keyLen);
                long vs = valSlices[t];
                int vStart = (int) (vs >>> 32);
                int vEnd = (int) vs;
                dest.writeBytes(valData, vStart, vEnd - vStart);
            }
        } finally {
            releaseFrame();
        }
    }

    private static long packSlice(int start, int end) {
        return (((long) start) << 32) | (end & 0xFFFFFFFFL);
    }

    private static int compareSlices(byte[] data, long a, long b) {
        return Arrays.compareUnsigned(
                data, (int) (a >>> 32), (int) a,
                data, (int) (b >>> 32), (int) b);
    }

    private static void sortSlices(SortFrame frame, byte[] data, long[] slices, int count) {
        if (count <= 16) {
            insertionSort(data, slices, 0, count);
        } else {
            long[] aux = frame.ensureAuxSlices(count);
            mergeSort(data, slices, aux, 0, count);
        }
    }

    private static void emitSortedSlices(SortFrame frame, int count, ByteBuf dest) {
        byte[] data = frame.scratch.data;
        long[] slices = frame.slices;
        sortSlices(frame, data, slices, count);
        for (int i = 0; i < count; i++) {
            long slice = slices[i];
            int start = (int) (slice >>> 32);
            int end = (int) slice;
            dest.writeBytes(data, start, end - start);
        }
    }

    private static void insertionSort(byte[] data, long[] slices, int lo, int hi) {
        for (int i = lo + 1; i < hi; i++) {
            long key = slices[i];
            int j = i - 1;
            while (j >= lo && compareSlices(data, slices[j], key) > 0) {
                slices[j + 1] = slices[j];
                j--;
            }
            slices[j + 1] = key;
        }
    }

    private static void mergeSort(byte[] data, long[] slices, long[] aux, int lo, int hi) {
        int len = hi - lo;
        if (len <= 16) {
            insertionSort(data, slices, lo, hi);
            return;
        }
        int mid = (lo + hi) >>> 1;
        mergeSort(data, slices, aux, lo, mid);
        mergeSort(data, slices, aux, mid, hi);
        if (compareSlices(data, slices[mid - 1], slices[mid]) <= 0) {
            return;
        }
        System.arraycopy(slices, lo, aux, lo, len);
        int i = lo;
        int j = mid;
        int k = lo;
        while (i < mid && j < hi) {
            if (compareSlices(data, aux[i], aux[j]) <= 0) {
                slices[k++] = aux[i++];
            } else {
                slices[k++] = aux[j++];
            }
        }
        if (i < mid) {
            System.arraycopy(aux, i, slices, k, mid - i);
        }
    }

    private static void sortMapEntries(SortFrame frame, byte[] data, long[] slices, Object[] vals, int count) {
        if (count <= 16) {
            insertionSortMap(data, slices, vals, 0, count);
        } else {
            long[] auxSlices = frame.ensureAuxSlices(count);
            Object[] auxVals = frame.ensureAuxVals(count);
            try {
                mergeSortMap(data, slices, vals, auxSlices, auxVals, 0, count);
            } finally {
                Arrays.fill(auxVals, 0, count, null);
            }
        }
    }

    private static void insertionSortMap(byte[] data, long[] slices, Object[] vals, int lo, int hi) {
        for (int i = lo + 1; i < hi; i++) {
            long key = slices[i];
            Object val = vals[i];
            int j = i - 1;
            while (j >= lo && compareSlices(data, slices[j], key) > 0) {
                slices[j + 1] = slices[j];
                vals[j + 1] = vals[j];
                j--;
            }
            slices[j + 1] = key;
            vals[j + 1] = val;
        }
    }

    private static void mergeSortMap(
            byte[] data, long[] slices, Object[] vals,
            long[] auxSlices, Object[] auxVals, int lo, int hi) {
        int len = hi - lo;
        if (len <= 16) {
            insertionSortMap(data, slices, vals, lo, hi);
            return;
        }
        int mid = (lo + hi) >>> 1;
        mergeSortMap(data, slices, vals, auxSlices, auxVals, lo, mid);
        mergeSortMap(data, slices, vals, auxSlices, auxVals, mid, hi);
        if (compareSlices(data, slices[mid - 1], slices[mid]) <= 0) {
            return;
        }
        System.arraycopy(slices, lo, auxSlices, lo, len);
        System.arraycopy(vals, lo, auxVals, lo, len);
        int i = lo;
        int j = mid;
        int k = lo;
        while (i < mid && j < hi) {
            if (compareSlices(data, auxSlices[i], auxSlices[j]) <= 0) {
                slices[k] = auxSlices[i];
                vals[k] = auxVals[i];
                i++;
            } else {
                slices[k] = auxSlices[j];
                vals[k] = auxVals[j];
                j++;
            }
            k++;
        }
        if (i < mid) {
            int rem = mid - i;
            System.arraycopy(auxSlices, i, slices, k, rem);
            System.arraycopy(auxVals, i, vals, k, rem);
        }
    }
}
