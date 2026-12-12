package equibytes;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.Arrays;

final class ByteBuf {
    static final int SOFT_MAX_ARRAY_LENGTH = Integer.MAX_VALUE - 8;
    static final int STREAM_MAX_CHUNK = 16_384;
    private static final int SHORT_STRING_CHARS = 62;
    private static final int STRING_CHUNK_CHARS = 4096;

    static final VarHandle SHORT_BE =
            MethodHandles.byteArrayViewVarHandle(short[].class, ByteOrder.BIG_ENDIAN);
    static final VarHandle CHAR_BE =
            MethodHandles.byteArrayViewVarHandle(char[].class, ByteOrder.BIG_ENDIAN);
    static final VarHandle INT_BE =
            MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);
    static final VarHandle LONG_BE =
            MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);

    byte[] data;
    int pos;
    private OutputStream out;
    private MessageDigest digest;
    private boolean streaming;
    private byte[] stringCheckScratch;
    private char[] stringCharScratch;

    ByteBuf(int initialCapacity) {
        this.data = new byte[initialCapacity];
        this.pos = 0;
        this.out = null;
        this.digest = null;
        this.streaming = false;
    }

    void attachInMemory() {
        this.out = null;
        this.digest = null;
        this.streaming = false;
        this.pos = 0;
    }

    void attachOutputStream(OutputStream out) {
        this.out = out;
        this.digest = null;
        this.streaming = true;
        this.pos = 0;
        if (this.data.length > STREAM_MAX_CHUNK) {
            this.data = new byte[STREAM_MAX_CHUNK];
        }
    }

    void attachDigest(MessageDigest digest) {
        this.out = null;
        this.digest = digest;
        this.streaming = true;
        this.pos = 0;
        if (this.data.length > STREAM_MAX_CHUNK) {
            this.data = new byte[STREAM_MAX_CHUNK];
        }
    }

    void detachAndTrim(int maxRetained) {
        this.out = null;
        this.digest = null;
        this.streaming = false;
        this.pos = 0;
        if (this.data.length > maxRetained) {
            this.data = new byte[512];
        }
    }

    void reset() {
        this.pos = 0;
    }

    void ensureCapacity(int additional) {
        if (additional < 0) {
            throw new OutOfMemoryError("ByteBuf capacity overflow");
        }
        if (additional > data.length - pos) {
            growOrFlush(additional);
        }
    }

    void reserveIfInMemory(long additional) {
        if (streaming || additional <= 0L) {
            return;
        }
        long needed = (long) pos + additional;
        if (needed > SOFT_MAX_ARRAY_LENGTH) {
            throw new OutOfMemoryError("ByteBuf capacity overflow");
        }
        if (needed > data.length) {
            growInMemory(needed);
        }
    }

    private void growOrFlush(int additional) {
        long needed = (long) pos + additional;
        if (streaming) {
            if (needed <= STREAM_MAX_CHUNK) {
                int grown = data.length;
                while (grown < needed) {
                    grown <<= 1;
                }
                if (grown > STREAM_MAX_CHUNK) {
                    grown = STREAM_MAX_CHUNK;
                }
                data = Arrays.copyOf(data, grown);
                return;
            }
            flush();
            if (additional > data.length) {
                int grown = data.length;
                while (grown < additional && grown < STREAM_MAX_CHUNK) {
                    grown <<= 1;
                }
                if (grown > STREAM_MAX_CHUNK) {
                    grown = STREAM_MAX_CHUNK;
                }
                if (additional > grown) {
                    if (additional > SOFT_MAX_ARRAY_LENGTH) {
                        throw new OutOfMemoryError("ByteBuf capacity overflow");
                    }
                    grown = additional;
                }
                data = new byte[grown];
            }
            return;
        }
        growInMemory(needed);
    }

    private void growInMemory(long needed) {
        if (needed > SOFT_MAX_ARRAY_LENGTH) {
            throw new OutOfMemoryError("ByteBuf capacity overflow");
        }
        long grown = (long) data.length << 1;
        if (grown < needed) {
            grown = needed;
        }
        if (grown > SOFT_MAX_ARRAY_LENGTH) {
            grown = SOFT_MAX_ARRAY_LENGTH;
        }
        data = Arrays.copyOf(data, (int) grown);
    }

    void flush() {
        if (pos == 0) {
            return;
        }
        writeDirect(data, 0, pos);
        pos = 0;
    }

    private void writeDirect(byte[] src, int off, int len) {
        if (digest != null) {
            digest.update(src, off, len);
        } else {
            try {
                out.write(src, off, len);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    void writeByte(int b) {
        ensureCapacity(1);
        data[pos++] = (byte) b;
    }

    void writeShortBE(int v) {
        ensureCapacity(2);
        SHORT_BE.set(data, pos, (short) v);
        pos += 2;
    }

    void writeIntBE(int v) {
        ensureCapacity(4);
        INT_BE.set(data, pos, v);
        pos += 4;
    }

    void writeLongBE(long v) {
        ensureCapacity(8);
        LONG_BE.set(data, pos, v);
        pos += 8;
    }

    void writeVarInt(int v) {
        if ((v & ~0x7F) == 0) {
            ensureCapacity(1);
            data[pos++] = (byte) v;
            return;
        }
        ensureCapacity(5);
        int p = pos;
        byte[] d = data;
        while ((v & ~0x7F) != 0) {
            d[p++] = (byte) ((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        d[p++] = (byte) v;
        pos = p;
    }

    void writeVarLong(long v) {
        if ((v & ~0x7FL) == 0L) {
            ensureCapacity(1);
            data[pos++] = (byte) v;
            return;
        }
        ensureCapacity(10);
        int p = pos;
        byte[] d = data;
        while ((v & ~0x7FL) != 0L) {
            d[p++] = (byte) ((v & 0x7FL) | 0x80L);
            v >>>= 7;
        }
        d[p++] = (byte) v;
        pos = p;
    }

    void writeBytes(byte[] src, int off, int len) {
        if (len == 0) {
            return;
        }
        if (streaming && len >= STREAM_MAX_CHUNK) {
            flush();
            writeDirect(src, off, len);
            return;
        }
        ensureCapacity(len);
        System.arraycopy(src, off, data, pos, len);
        pos += len;
    }

    static byte[] encodeTaggedString(int tag, String s) {
        ByteBuf b = new ByteBuf(1 + 5 + s.length());
        b.writeByte(tag);
        b.writeString(s);
        return b.toByteArray();
    }

    /**
     * Writes a length-prefixed canonical compact encoding of a Java String:
     * header varint {@code (charLen << 1) | coder}, where {@code coder == 0}
     * iff every {@code char} is in {@code 0x00..0xFF} (Latin-1, 1 byte/char)
     * and {@code coder == 1} otherwise (UTF-16BE, 2 bytes/char).
     * Strictly injective over all Java {@code char} sequences (including
     * unpaired surrogates) and independent of JVM CompactStrings settings.
     */
    void writeString(String s) {
        writeStringWithBias(s, 0L);
    }

    /**
     * Writes an optional string (such as keyword/symbol namespace):
     * 0 for null, or {@code ((charLen << 1) | coder) + 1} followed by payload bytes.
     */
    void writeNullableString(String s) {
        if (s == null) {
            writeByte(0);
            return;
        }
        writeStringWithBias(s, 1L);
    }

    private void writeStringWithBias(String s, long headerBias) {
        int charLen = s.length();
        if (charLen == 0) {
            writeByte((int) headerBias);
            return;
        }
        if (charLen <= SHORT_STRING_CHARS) {
            writeShortString(s, charLen, headerBias);
            return;
        }
        if (streaming && charLen > STRING_CHUNK_CHARS) {
            writeLongStreamingString(s, charLen, headerBias);
            return;
        }
        writeMediumOrInMemoryString(s, charLen, headerBias);
    }

    private void writeShortString(String s, int charLen, long headerBias) {
        ensureCapacity(1 + charLen);
        byte[] d = data;
        int headerPos = pos;
        int p = headerPos + 1;
        for (int i = 0; i < charLen; i++) {
            char c = s.charAt(i);
            if (c > 0xFF) {
                // pos is still at headerPos, so if ensureCapacity flushes in streaming mode
                // it flushes only complete prior values and resets pos to 0.
                ensureCapacity(1 + (charLen << 1));
                d = data;
                headerPos = pos;
                p = headerPos + 1;
                for (int j = 0; j < charLen; j++) {
                    char cj = s.charAt(j);
                    d[p++] = (byte) (cj >>> 8);
                    d[p++] = (byte) cj;
                }
                d[headerPos] = (byte) ((((long) charLen << 1) | 1L) + headerBias);
                pos = p;
                return;
            }
            d[p++] = (byte) c;
        }
        d[headerPos] = (byte) (((long) charLen << 1) + headerBias);
        pos = p;
    }

    @SuppressWarnings("deprecation")
    private void writeMediumOrInMemoryString(String s, int charLen, long headerBias) {
        long latin1Header = ((long) charLen << 1) + headerBias;
        long utf16Header = (((long) charLen << 1) | 1L) + headerBias;

        // Quick prefix probe avoids wasted Latin-1 copy on strings that start with non-Latin-1 chars
        boolean prefixLatin1 = true;
        int probeEnd = Math.min(charLen, 32);
        for (int i = 0; i < probeEnd; i++) {
            if (s.charAt(i) > 0xFF) {
                prefixLatin1 = false;
                break;
            }
        }

        if (prefixLatin1) {
            if (streaming) {
                // charLen <= STRING_CHUNK_CHARS (4096), so 10 + charLen <= 4106 <= STREAM_MAX_CHUNK;
                // ensuring capacity upfront guarantees no flush occurs before Latin-1 verification.
                ensureCapacity(10 + charLen);
            } else {
                reserveIfInMemory(10L + charLen);
            }
            int headerPos = pos;
            writeVarLong(latin1Header);
            int payloadPos = pos;
            if (copyLatin1Verified(s, charLen, payloadPos)) {
                pos = payloadPos + charLen;
                return;
            }
            pos = headerPos;
        }

        writeVarLong(utf16Header);
        writeUtf16BE(s, charLen);
    }

    @SuppressWarnings("deprecation")
    private boolean copyLatin1Verified(String s, int charLen, int payloadPos) {
        if (charLen <= STRING_CHUNK_CHARS) {
            s.getBytes(0, charLen, data, payloadPos);
            return s.equals(new String(data, 0, payloadPos, charLen));
        }
        for (int i = 0; i < charLen; ) {
            int chunk = Math.min(STRING_CHUNK_CHARS, charLen - i);
            int end = i + chunk;
            s.getBytes(i, end, data, payloadPos + i);
            if (!s.regionMatches(i, new String(data, 0, payloadPos + i, chunk), 0, chunk)) {
                return false;
            }
            i = end;
        }
        return true;
    }

    @SuppressWarnings("deprecation")
    private void writeLongStreamingString(String s, int charLen, long headerBias) {
        if (isLatin1Chunked(s, charLen)) {
            writeVarLong(((long) charLen << 1) + headerBias);
            for (int i = 0; i < charLen; ) {
                int chunk = Math.min(STRING_CHUNK_CHARS, charLen - i);
                int end = i + chunk;
                ensureCapacity(chunk);
                s.getBytes(i, end, data, pos);
                pos += chunk;
                i = end;
            }
        } else {
            writeVarLong((((long) charLen << 1) | 1L) + headerBias);
            writeUtf16BE(s, charLen);
        }
    }

    @SuppressWarnings("deprecation")
    private boolean isLatin1Chunked(String s, int charLen) {
        if (stringCheckScratch == null) {
            stringCheckScratch = new byte[STRING_CHUNK_CHARS];
        }
        byte[] scratch = stringCheckScratch;
        for (int i = 0; i < charLen; ) {
            int chunk = Math.min(STRING_CHUNK_CHARS, charLen - i);
            int end = i + chunk;
            s.getBytes(i, end, scratch, 0);
            if (!s.regionMatches(i, new String(scratch, 0, 0, chunk), 0, chunk)) {
                return false;
            }
            i = end;
        }
        return true;
    }

    private void writeUtf16BE(String s, int charLen) {
        if (!streaming) {
            reserveIfInMemory((long) charLen << 1);
        }
        if (stringCharScratch == null) {
            stringCharScratch = new char[STRING_CHUNK_CHARS];
        }
        char[] cbuf = stringCharScratch;
        for (int i = 0; i < charLen; ) {
            int chunk = Math.min(STRING_CHUNK_CHARS, charLen - i);
            int end = i + chunk;
            s.getChars(i, end, cbuf, 0);
            ensureCapacity(chunk << 1);
            byte[] d = data;
            int p = pos;
            for (int j = 0; j < chunk; j++) {
                CHAR_BE.set(d, p, cbuf[j]);
                p += 2;
            }
            pos = p;
            i = end;
        }
    }

    byte[] toByteArray() {
        return Arrays.copyOf(data, pos);
    }
}
