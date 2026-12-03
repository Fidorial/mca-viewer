package moe.fidorial.mcaviewer.nbt;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Compression schemes found in Minecraft files.
 */
public enum NbtCompression {
    GZIP("GZip"),
    ZLIB("Zlib"),
    NONE("Uncompressed"),
    LZ4("LZ4");

    public final String displayName;

    NbtCompression(final String displayName) {
        this.displayName = displayName;
    }

    /**
     * Guesses the compression of a standalone NBT file (level.dat, structure .nbt,
     * .schem, external .mcc chunk...) from its first bytes.
     */
    public static NbtCompression detect(final byte[] head, final int length) {
        if (length >= 2 && (head[0] & 0xFF) == 0x1F && (head[1] & 0xFF) == 0x8B) {
            return GZIP;
        }
        if (length >= Lz4BlockInputStream.MAGIC.length) {
            boolean lz4 = true;
            for (int i = 0; i < Lz4BlockInputStream.MAGIC.length; i++) {
                if (head[i] != Lz4BlockInputStream.MAGIC[i]) {
                    lz4 = false;
                    break;
                }
            }
            if (lz4) return LZ4;
        }
        if (length >= 2) {
            final int cmf = head[0] & 0xFF;
            final int flg = head[1] & 0xFF;
            // zlib header: deflate method, window <= 32K, header checksum multiple of 31
            if ((cmf & 0x0F) == 8 && (cmf >>> 4) <= 7 && ((cmf << 8) | flg) % 31 == 0) {
                return ZLIB;
            }
        }
        return NONE;
    }

    /**
     * Region-file compression ids (byte 5 of a chunk, without the 0x80 "external" bit).
     */
    public static NbtCompression fromRegionId(final int id) {
        return switch (id) {
            case 1 -> GZIP;
            case 2 -> ZLIB;
            case 3 -> NONE;
            case 4 -> LZ4;
            default -> null;
        };
    }

    public static String regionIdName(final int id) {
        final NbtCompression c = fromRegionId(id);
        if (c != null) return c.displayName;
        if (id == 127) return "Custom";
        return "Unknown (" + id + ")";
    }

    public InputStream wrap(final InputStream raw) throws IOException {
        return switch (this) {
            case GZIP -> new GZIPInputStream(raw, 16 * 1024);
            case ZLIB -> new InflaterInputStream(raw);
            case NONE -> raw;
            case LZ4 -> new Lz4BlockInputStream(raw);
        };
    }

    /**
     * Compressing stream; closing it finishes the compressed data and closes {@code raw}.
     */
    public OutputStream wrapOutput(final OutputStream raw) throws IOException {
        return switch (this) {
            case GZIP -> new GZIPOutputStream(raw, 16 * 1024);
            case ZLIB -> new DeflaterOutputStream(raw);
            case NONE -> raw;
            case LZ4 -> new Lz4BlockOutputStream(raw);
        };
    }

    /**
     * Region-file id of this compression.
     */
    public int regionId() {
        return switch (this) {
            case GZIP -> 1;
            case ZLIB -> 2;
            case NONE -> 3;
            case LZ4 -> 4;
        };
    }
}
