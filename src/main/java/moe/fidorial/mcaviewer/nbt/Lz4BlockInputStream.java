package moe.fidorial.mcaviewer.nbt;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

/**
 * Decoder for the "LZ4Block" framing written by lz4-java's {@code LZ4BlockOutputStream},
 * which Minecraft uses for region compression type 4 (since 24w04a / 1.20.5).
 * <p>
 * Each block is: magic {@code "LZ4Block"}, a token byte (method | level), the compressed
 * length, the decompressed length and an xxHash32 checksum (all little-endian ints),
 * followed by the block data. A block with a decompressed length of 0 marks the end.
 * Checksums are verified, like Minecraft does.
 */
public final class Lz4BlockInputStream extends InputStream {

    static final byte[] MAGIC = {'L', 'Z', '4', 'B', 'l', 'o', 'c', 'k'};
    private static final int METHOD_RAW = 0x10;
    private static final int METHOD_LZ4 = 0x20;
    /**
     * Largest block lz4-java can produce (compression level 15 => 1 << 25).
     */
    private static final int MAX_BLOCK_SIZE = 1 << 25;

    private final DataInputStream in;
    private byte[] buffer = new byte[0];
    private int position;
    private int limit;
    private boolean finished;

    public Lz4BlockInputStream(final InputStream in) {
        this.in = new DataInputStream(in);
    }

    /**
     * Decompresses one raw LZ4 block whose decompressed size is known.
     */
    static void decompress(final byte[] src, final byte[] dst, final int dstLength) throws NbtException {
        int ip = 0;
        int op = 0;
        try {
            while (ip < src.length) {
                final int token = src[ip++] & 0xFF;

                int literalLength = token >>> 4;
                if (literalLength == 15) {
                    int b;
                    do {
                        b = src[ip++] & 0xFF;
                        literalLength += b;
                    } while (b == 255);
                }
                if (op + literalLength > dstLength || ip + literalLength > src.length) {
                    throw new NbtException("Corrupted LZ4 data (literal overflow)");
                }
                System.arraycopy(src, ip, dst, op, literalLength);
                ip += literalLength;
                op += literalLength;

                if (ip >= src.length) {
                    break; // the last sequence only has literals
                }

                final int offset = (src[ip] & 0xFF) | ((src[ip + 1] & 0xFF) << 8);
                ip += 2;
                if (offset == 0 || offset > op) {
                    throw new NbtException("Corrupted LZ4 data (bad match offset)");
                }
                int matchLength = token & 0x0F;
                if (matchLength == 15) {
                    int b;
                    do {
                        b = src[ip++] & 0xFF;
                        matchLength += b;
                    } while (b == 255);
                }
                matchLength += 4;
                if (op + matchLength > dstLength) {
                    throw new NbtException("Corrupted LZ4 data (match overflow)");
                }
                int from = op - offset;
                if (offset >= matchLength) {
                    System.arraycopy(dst, from, dst, op, matchLength);
                    op += matchLength;
                } else {
                    for (int i = 0; i < matchLength; i++) {
                        dst[op++] = dst[from++];
                    }
                }
            }
        } catch (final ArrayIndexOutOfBoundsException e) {
            throw new NbtException("Corrupted LZ4 data (truncated)", e);
        }
        if (op != dstLength) {
            throw new NbtException("Corrupted LZ4 data (expected " + dstLength + " bytes, got " + op + ")");
        }
    }

    @Override
    public int read() throws IOException {
        if (!ensureData()) return -1;
        return buffer[position++] & 0xFF;
    }

    @Override
    public int read(final byte[] b, final int off, final int len) throws IOException {
        if (len == 0) return 0;
        if (!ensureData()) return -1;
        final int n = Math.min(len, limit - position);
        System.arraycopy(buffer, position, b, off, n);
        position += n;
        return n;
    }

    @Override
    public int available() {
        return limit - position;
    }

    @Override
    public void close() throws IOException {
        in.close();
    }

    private boolean ensureData() throws IOException {
        while (position >= limit) {
            if (finished || !readBlock()) {
                finished = true;
                return false;
            }
        }
        return true;
    }

    private boolean readBlock() throws IOException {
        final byte[] magic = new byte[MAGIC.length];
        final int first = in.read();
        if (first < 0) {
            return false; // clean end of stream without explicit end mark
        }
        magic[0] = (byte) first;
        try {
            in.readFully(magic, 1, MAGIC.length - 1);
        } catch (final EOFException e) {
            throw new NbtException("Truncated LZ4 block header", e);
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (magic[i] != MAGIC[i]) throw new NbtException("Invalid LZ4 block magic");
        }
        final int token = in.readUnsignedByte();
        final int method = token & 0xF0;
        final int compressedLength = readIntLE();
        final int originalLength = readIntLE();
        final int checksum = readIntLE();

        if (originalLength == 0 && compressedLength == 0) {
            return false; // end mark
        }
        if (compressedLength < 0 || originalLength < 0 || originalLength > MAX_BLOCK_SIZE || compressedLength > MAX_BLOCK_SIZE) {
            throw new NbtException("Invalid LZ4 block lengths");
        }
        final byte[] compressed = new byte[compressedLength];
        in.readFully(compressed);
        if (buffer.length < originalLength) {
            buffer = new byte[originalLength];
        }
        switch (method) {
            case METHOD_RAW -> {
                if (compressedLength != originalLength) throw new NbtException("Invalid raw LZ4 block");
                System.arraycopy(compressed, 0, buffer, 0, originalLength);
            }
            case METHOD_LZ4 -> decompress(compressed, buffer, originalLength);
            default -> throw new NbtException("Unknown LZ4 block method 0x" + Integer.toHexString(method));
        }
        final int actual = XxHash32.hash(buffer, 0, originalLength, Lz4BlockOutputStream.CHECKSUM_SEED) & Lz4BlockOutputStream.CHECKSUM_MASK;
        if (actual != checksum) {
            throw new NbtException("Corrupted LZ4 data (checksum mismatch)");
        }
        position = 0;
        limit = originalLength;
        return true;
    }

    private int readIntLE() throws IOException {
        final int b0 = in.readUnsignedByte();
        final int b1 = in.readUnsignedByte();
        final int b2 = in.readUnsignedByte();
        final int b3 = in.readUnsignedByte();
        return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
    }
}
