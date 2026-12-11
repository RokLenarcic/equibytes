package equibytes;

import clojure.lang.BigInt;
import clojure.lang.IMapEntry;
import clojure.lang.IMeta;
import clojure.lang.IPersistentMap;
import clojure.lang.IPersistentSet;
import clojure.lang.IRecord;
import clojure.lang.ISeq;
import clojure.lang.Keyword;
import clojure.lang.RT;
import clojure.lang.Ratio;
import clojure.lang.Sequential;
import clojure.lang.Symbol;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.Set;

public final class CanonicalSerializer {
    static final int TAG_NIL = 0x00;
    static final int TAG_FALSE = 0x01;
    static final int TAG_TRUE = 0x02;
    // 0x03..0x07 reserved by NumberEncoder
    static final int TAG_CHAR = 0x08;
    static final int TAG_STRING = 0x09;
    static final int TAG_KEYWORD = 0x0A;
    static final int TAG_SYMBOL = 0x0B;
    static final int TAG_SEQ = 0x0C;
    static final int TAG_SET = 0x0D;
    static final int TAG_MAP = 0x0E;
    static final int TAG_RECORD = 0x0F;
    static final int TAG_META = 0x10;
    static final int END_MARKER = 0xFF;

    private final boolean includeMeta;
    private final ByteBuf rootBuf = new ByteBuf(256);
    private ByteBuf[] scratchBufs = new ByteBuf[4];
    private int depth = 0;

    private CanonicalSerializer(boolean includeMeta) {
        this.includeMeta = includeMeta;
    }

    public static byte[] serialize(Object value, boolean includeMeta) {
        CanonicalSerializer ser = new CanonicalSerializer(includeMeta);
        ser.writeValue(value, ser.rootBuf);
        return ser.rootBuf.toByteArray();
    }

    public static void writeTo(OutputStream out, Object value, boolean includeMeta) throws IOException {
        CanonicalSerializer ser = new CanonicalSerializer(includeMeta);
        ser.writeValue(value, ser.rootBuf);
        ser.rootBuf.writeTo(out);
    }

    public static void updateDigest(MessageDigest digest, Object value, boolean includeMeta) {
        CanonicalSerializer ser = new CanonicalSerializer(includeMeta);
        ser.writeValue(value, ser.rootBuf);
        ser.rootBuf.updateDigest(digest);
    }

    private ByteBuf acquireScratch() {
        if (depth >= scratchBufs.length) {
            scratchBufs = Arrays.copyOf(scratchBufs, scratchBufs.length << 1);
        }
        ByteBuf buf = scratchBufs[depth];
        if (buf == null) {
            buf = new ByteBuf(256);
            scratchBufs[depth] = buf;
        } else {
            buf.reset();
        }
        depth++;
        return buf;
    }

    private void releaseScratch() {
        depth--;
    }

    private void writeValue(Object x, ByteBuf dest) {
        if (x == null) {
            dest.writeByte(TAG_NIL);
            return;
        }
        if (includeMeta && x instanceof IMeta) {
            IPersistentMap m = ((IMeta) x).meta();
            if (m != null) {
                dest.writeByte(TAG_META);
                writeValue(m, dest);
                writeUnwrapped(x, dest);
                return;
            }
        }
        writeUnwrapped(x, dest);
    }

    private void writeUnwrapped(Object x, ByteBuf dest) {
        if (x instanceof String) {
            dest.writeByte(TAG_STRING);
            dest.writeString((String) x);
            return;
        }
        if (x instanceof Keyword) {
            Keyword kw = (Keyword) x;
            dest.writeByte(TAG_KEYWORD);
            dest.writeNullableString(kw.getNamespace());
            dest.writeString(kw.getName());
            return;
        }
        if (x instanceof Long || x instanceof Integer || x instanceof Short || x instanceof Byte) {
            NumberEncoder.writeInteger(dest, ((Number) x).longValue());
            return;
        }
        if (x instanceof Boolean) {
            dest.writeByte(((Boolean) x) ? TAG_TRUE : TAG_FALSE);
            return;
        }
        if (x instanceof Double) {
            NumberEncoder.writeDouble(dest, (Double) x);
            return;
        }
        if (x instanceof Float) {
            NumberEncoder.writeDouble(dest, ((Float) x).doubleValue());
            return;
        }
        if (x instanceof Symbol) {
            Symbol sym = (Symbol) x;
            dest.writeByte(TAG_SYMBOL);
            dest.writeNullableString(sym.getNamespace());
            dest.writeString(sym.getName());
            return;
        }
        if (x instanceof Character) {
            dest.writeByte(TAG_CHAR);
            dest.writeShortBE((Character) x);
            return;
        }
        if (x instanceof BigInt) {
            NumberEncoder.writeBigInt(dest, (BigInt) x);
            return;
        }
        if (x instanceof BigInteger) {
            NumberEncoder.writeBigInteger(dest, (BigInteger) x);
            return;
        }
        if (x instanceof BigDecimal) {
            NumberEncoder.writeBigDecimal(dest, (BigDecimal) x);
            return;
        }
        if (x instanceof Ratio) {
            NumberEncoder.writeRatio(dest, (Ratio) x);
            return;
        }
        // Records MUST be detected before Map
        if (x instanceof IRecord) {
            dest.writeByte(TAG_RECORD);
            dest.writeString(x.getClass().getName());
            writeMapEntries(x, dest);
            dest.writeByte(END_MARKER);
            return;
        }
        if (x instanceof Map || x instanceof IPersistentMap) {
            dest.writeByte(TAG_MAP);
            writeMapEntries(x, dest);
            dest.writeByte(END_MARKER);
            return;
        }
        if (x instanceof Set || x instanceof IPersistentSet) {
            dest.writeByte(TAG_SET);
            writeSetElements(x, dest);
            dest.writeByte(END_MARKER);
            return;
        }
        if (x instanceof Sequential || x instanceof List) {
            dest.writeByte(TAG_SEQ);
            writeSequential(x, dest);
            dest.writeByte(END_MARKER);
            return;
        }
        throw new IllegalArgumentException("Unsupported type for canonical serialization: " + x.getClass().getName());
    }

    private void writeSequential(Object x, ByteBuf dest) {
        if (x instanceof RandomAccess && x instanceof List) {
            List<?> list = (List<?>) x;
            for (int i = 0, n = list.size(); i < n; i++) {
                writeValue(list.get(i), dest);
            }
        } else if (x instanceof Iterable) {
            for (Object elem : (Iterable<?>) x) {
                writeValue(elem, dest);
            }
        } else {
            for (ISeq s = RT.seq(x); s != null; s = s.next()) {
                writeValue(s.first(), dest);
            }
        }
    }

    private void writeSetElements(Object x, ByteBuf dest) {
        if (x instanceof Set) {
            Set<?> set = (Set<?>) x;
            int size = set.size();
            if (size == 0) {
                return;
            }
            if (size == 1) {
                writeValue(set.iterator().next(), dest);
                return;
            }
            ByteBuf scratch = acquireScratch();
            long[] slices = new long[size];
            int count = 0;
            for (Object elem : set) {
                int start = scratch.pos;
                writeValue(elem, scratch);
                int end = scratch.pos;
                if (count == slices.length) {
                    slices = Arrays.copyOf(slices, slices.length << 1);
                }
                slices[count++] = packSlice(start, end);
            }
            emitSortedSlices(scratch.data, slices, count, dest);
            releaseScratch();
        } else {
            IPersistentSet set = (IPersistentSet) x;
            int size = set.count();
            if (size == 0) {
                return;
            }
            if (size == 1) {
                writeValue(RT.seq(set).first(), dest);
                return;
            }
            ByteBuf scratch = acquireScratch();
            long[] slices = new long[size];
            int count = 0;
            for (ISeq s = RT.seq(set); s != null; s = s.next()) {
                int start = scratch.pos;
                writeValue(s.first(), scratch);
                int end = scratch.pos;
                if (count == slices.length) {
                    slices = Arrays.copyOf(slices, slices.length << 1);
                }
                slices[count++] = packSlice(start, end);
            }
            emitSortedSlices(scratch.data, slices, count, dest);
            releaseScratch();
        }
    }

    private void writeMapEntries(Object x, ByteBuf dest) {
        if (x instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) x;
            int size = map.size();
            if (size == 0) {
                return;
            }
            if (size == 1) {
                Map.Entry<?, ?> e = map.entrySet().iterator().next();
                writeValue(e.getKey(), dest);
                writeValue(e.getValue(), dest);
                return;
            }
            ByteBuf scratch = acquireScratch();
            long[] slices = new long[size];
            int count = 0;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                int start = scratch.pos;
                writeValue(e.getKey(), scratch);
                writeValue(e.getValue(), scratch);
                int end = scratch.pos;
                if (count == slices.length) {
                    slices = Arrays.copyOf(slices, slices.length << 1);
                }
                slices[count++] = packSlice(start, end);
            }
            emitSortedSlices(scratch.data, slices, count, dest);
            releaseScratch();
        } else {
            IPersistentMap map = (IPersistentMap) x;
            int size = map.count();
            if (size == 0) {
                return;
            }
            if (size == 1) {
                IMapEntry e = (IMapEntry) RT.seq(map).first();
                writeValue(e.key(), dest);
                writeValue(e.val(), dest);
                return;
            }
            ByteBuf scratch = acquireScratch();
            long[] slices = new long[size];
            int count = 0;
            for (ISeq s = RT.seq(map); s != null; s = s.next()) {
                IMapEntry e = (IMapEntry) s.first();
                int start = scratch.pos;
                writeValue(e.key(), scratch);
                writeValue(e.val(), scratch);
                int end = scratch.pos;
                if (count == slices.length) {
                    slices = Arrays.copyOf(slices, slices.length << 1);
                }
                slices[count++] = packSlice(start, end);
            }
            emitSortedSlices(scratch.data, slices, count, dest);
            releaseScratch();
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

    private static void emitSortedSlices(byte[] data, long[] slices, int count, ByteBuf dest) {
        if (count <= 16) {
            insertionSort(data, slices, 0, count);
        } else {
            long[] aux = new long[count];
            mergeSort(data, slices, aux, 0, count);
        }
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
}
