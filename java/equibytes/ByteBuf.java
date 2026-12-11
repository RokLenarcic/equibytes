package equibytes;

import java.io.IOException;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Arrays;

final class ByteBuf {
    byte[] data;
    int pos;

    ByteBuf() {
        this(256);
    }

    ByteBuf(int initialCapacity) {
        this.data = new byte[initialCapacity];
        this.pos = 0;
    }

    void reset() {
        this.pos = 0;
    }

    void ensureCapacity(int additional) {
        int needed = pos + additional;
        if (needed < 0) {
            throw new OutOfMemoryError("ByteBuf capacity overflow");
        }
        if (needed > data.length) {
            int grown = data.length << 1;
            if (grown < 0 || grown < needed) {
                grown = needed;
            }
            data = Arrays.copyOf(data, grown);
        }
    }

    void writeByte(int b) {
        ensureCapacity(1);
        data[pos++] = (byte) b;
    }

    void writeShortBE(int v) {
        ensureCapacity(2);
        data[pos++] = (byte) (v >>> 8);
        data[pos++] = (byte) v;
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

    void writeBytes(byte[] src, int off, int len) {
        if (len == 0) {
            return;
        }
        ensureCapacity(len);
        System.arraycopy(src, off, data, pos, len);
        pos += len;
    }

    /**
     * Writes a length-prefixed canonical CESU-8 / UTF-8 encoding of a Java String.
     * Identical to UTF-8 for BMP Unicode, zero-allocation, and strictly injective
     * over all Java char sequences (including unpaired surrogates).
     */
    void writeString(String s) {
        int charLen = s.length();
        int byteLen = 0;
        for (int i = 0; i < charLen; i++) {
            char c = s.charAt(i);
            if (c < 0x80) {
                byteLen += 1;
            } else if (c < 0x800) {
                byteLen += 2;
            } else {
                byteLen += 3;
            }
        }
        writeVarInt(byteLen);
        writeStringRaw(s, charLen, byteLen);
    }

    /**
     * Writes an optional string (such as keyword/symbol namespace):
     * 0 for null, or (byteLen + 1) followed by the encoded bytes.
     */
    void writeNullableString(String s) {
        if (s == null) {
            writeByte(0);
            return;
        }
        int charLen = s.length();
        int byteLen = 0;
        for (int i = 0; i < charLen; i++) {
            char c = s.charAt(i);
            if (c < 0x80) {
                byteLen += 1;
            } else if (c < 0x800) {
                byteLen += 2;
            } else {
                byteLen += 3;
            }
        }
        writeVarInt(byteLen + 1);
        writeStringRaw(s, charLen, byteLen);
    }

    private void writeStringRaw(String s, int charLen, int byteLen) {
        if (byteLen == 0) {
            return;
        }
        ensureCapacity(byteLen);
        byte[] d = data;
        int p = pos;
        if (byteLen == charLen) {
            for (int i = 0; i < charLen; i++) {
                d[p++] = (byte) s.charAt(i);
            }
        } else {
            for (int i = 0; i < charLen; i++) {
                char c = s.charAt(i);
                if (c < 0x80) {
                    d[p++] = (byte) c;
                } else if (c < 0x800) {
                    d[p++] = (byte) (0xC0 | (c >>> 6));
                    d[p++] = (byte) (0x80 | (c & 0x3F));
                } else {
                    d[p++] = (byte) (0xE0 | (c >>> 12));
                    d[p++] = (byte) (0x80 | ((c >>> 6) & 0x3F));
                    d[p++] = (byte) (0x80 | (c & 0x3F));
                }
            }
        }
        pos = p;
    }

    byte[] toByteArray() {
        return Arrays.copyOf(data, pos);
    }

    void writeTo(OutputStream out) throws IOException {
        out.write(data, 0, pos);
    }

    void updateDigest(MessageDigest digest) {
        digest.update(data, 0, pos);
    }
}
