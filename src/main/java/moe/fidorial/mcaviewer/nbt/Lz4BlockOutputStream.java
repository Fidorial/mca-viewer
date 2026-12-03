package moe.fidorial.mcaviewer.nbt;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;

/**
 * Writes the "LZ4Block" framing of lz4-java's {@code LZ4BlockOutputStream} with its default
 * settings (64 KiB blocks, xxHash32 checksums), which is what Minecraft uses for region
 * compression type 4. The compressor is a simple greedy LZ4 matcher: output is valid LZ4 that any
 * decoder reads, a little larger than lz4-java's.
 */
public final class Lz4BlockOutputStream extends OutputStream {

    static final int BLOCK_SIZE = 1 << 16;
    static final int CHECKSUM_SEED = 0x9747B28C;
    static final int CHECKSUM_MASK = 0xFFFFFFF;
    private static final int COMPRESSION_LEVEL = 6; // log2(64 KiB) - 10, as lz4-java computes it
    private static final int METHOD_RAW = 0x10;
    private static final int METHOD_LZ4 = 0x20;
    private static final int HEADER_LENGTH = Lz4BlockInputStream.MAGIC.length + 13;
    private static final int MIN_MATCH = 4;
    private static final int LAST_LITERALS = 5;
    private static final int MF_LIMIT = 12;
    private static final int MAX_DISTANCE = 65535;
    private static final int HASH_LOG = 14;
    private final OutputStream out;
    private final byte[] buffer = new byte[BLOCK_SIZE];
    private final byte[] compressed = new byte[HEADER_LENGTH + maxCompressedLength(BLOCK_SIZE)];
    private int buffered;
    private boolean finished;

    public Lz4BlockOutputStream(final OutputStream out) {
        this.out = out;
    }

    private static void writeIntLE(final byte[] b, final int i, final int v) {
        b[i] = (byte) v;
        b[i + 1] = (byte) (v >>> 8);
        b[i + 2] = (byte) (v >>> 16);
        b[i + 3] = (byte) (v >>> 24);
    }

    static int maxCompressedLength(final int length) {
        return length + length / 255 + 16;
    }

    // ------------------------------------------------------------------------------------ LZ4 block

    /**
     * Compresses {@code src[0, srcLength)} into {@code dst} at {@code dstOffset}; returns the compressed size.
     */
    static int compress(final byte[] src, final int srcLength, final byte[] dst, final int dstOffset) {
        int op = dstOffset;
        int anchor = 0;
        if (srcLength >= MF_LIMIT + 1) {
            final int[] table = new int[1 << HASH_LOG];
            Arrays.fill(table, -1);
            int ip = 0;
            final int limit = srcLength - MF_LIMIT;
            final int matchLimit = srcLength - LAST_LITERALS;
            while (ip < limit) {
                final int sequence = readInt(src, ip);
                final int h = (sequence * 0x9E3779B1) >>> (32 - HASH_LOG);
                final int ref = table[h];
                table[h] = ip;
                if (ref < 0 || ip - ref > MAX_DISTANCE || readInt(src, ref) != sequence) {
                    ip++;
                    continue;
                }
                int matchLength = MIN_MATCH;
                while (ip + matchLength < matchLimit && src[ref + matchLength] == src[ip + matchLength]) {
                    matchLength++;
                }
                op = writeSequence(src, anchor, ip - anchor, ip - ref, matchLength, dst, op);
                ip += matchLength;
                anchor = ip;
                if (ip - 2 >= 0 && ip - 2 < limit) {
                    table[(readInt(src, ip - 2) * 0x9E3779B1) >>> (32 - HASH_LOG)] = ip - 2;
                }
            }
        }
        // last literals
        final int literals = srcLength - anchor;
        final int token = Math.min(literals, 15) << 4;
        dst[op++] = (byte) token;
        op = writeLength(literals, dst, op);
        System.arraycopy(src, anchor, dst, op, literals);
        return op + literals - dstOffset;
    }

    private static int writeSequence(final byte[] src, final int literalStart, final int literals, final int offset, final int matchLength, final byte[] dst, int op) {
        final int matchCode = matchLength - MIN_MATCH;
        dst[op++] = (byte) ((Math.min(literals, 15) << 4) | Math.min(matchCode, 15));
        op = writeLength(literals, dst, op);
        System.arraycopy(src, literalStart, dst, op, literals);
        op += literals;
        dst[op++] = (byte) offset;
        dst[op++] = (byte) (offset >>> 8);
        return writeLength(matchCode, dst, op);
    }

    /**
     * Extra length bytes once the 4-bit field (15) is full.
     */
    private static int writeLength(final int length, final byte[] dst, int op) {
        if (length < 15) return op;
        int rest = length - 15;
        while (rest >= 255) {
            dst[op++] = (byte) 255;
            rest -= 255;
        }
        dst[op++] = (byte) rest;
        return op;
    }

    private static int readInt(final byte[] b, final int i) {
        return (b[i] & 0xFF) | (b[i + 1] & 0xFF) << 8 | (b[i + 2] & 0xFF) << 16 | (b[i + 3] & 0xFF) << 24;
    }

    @Override
    public void write(final int b) throws IOException {
        if (buffered == BLOCK_SIZE) flushBlock();
        buffer[buffered++] = (byte) b;
    }

    @Override
    public void write(final byte[] b, int off, int len) throws IOException {
        while (len > 0) {
            if (buffered == BLOCK_SIZE) flushBlock();
            final int n = Math.min(len, BLOCK_SIZE - buffered);
            System.arraycopy(b, off, buffer, buffered, n);
            buffered += n;
            off += n;
            len -= n;
        }
    }

    @Override
    public void flush() throws IOException {
        if (buffered > 0) flushBlock();
        out.flush();
    }

    /**
     * Writes the last block and the end mark.
     */
    public void finish() throws IOException {
        if (finished) return;
        if (buffered > 0) flushBlock();
        System.arraycopy(Lz4BlockInputStream.MAGIC, 0, compressed, 0, Lz4BlockInputStream.MAGIC.length);
        compressed[Lz4BlockInputStream.MAGIC.length] = (byte) (METHOD_RAW | COMPRESSION_LEVEL);
        Arrays.fill(compressed, Lz4BlockInputStream.MAGIC.length + 1, HEADER_LENGTH, (byte) 0);
        out.write(compressed, 0, HEADER_LENGTH);
        out.flush();
        finished = true;
    }

    @Override
    public void close() throws IOException {
        try {
            finish();
        } finally {
            out.close();
        }
    }

    private void flushBlock() throws IOException {
        final int checksum = XxHash32.hash(buffer, 0, buffered, CHECKSUM_SEED) & CHECKSUM_MASK;
        int length = compress(buffer, buffered, compressed, HEADER_LENGTH);
        int method = METHOD_LZ4;
        if (length >= buffered) {
            method = METHOD_RAW;
            length = buffered;
            System.arraycopy(buffer, 0, compressed, HEADER_LENGTH, buffered);
        }
        final int m = Lz4BlockInputStream.MAGIC.length;
        System.arraycopy(Lz4BlockInputStream.MAGIC, 0, compressed, 0, m);
        compressed[m] = (byte) (method | COMPRESSION_LEVEL);
        writeIntLE(compressed, m + 1, length);
        writeIntLE(compressed, m + 5, buffered);
        writeIntLE(compressed, m + 9, checksum);
        out.write(compressed, 0, HEADER_LENGTH + length);
        buffered = 0;
    }
}
