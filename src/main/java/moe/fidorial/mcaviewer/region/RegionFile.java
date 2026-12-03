package moe.fidorial.mcaviewer.region;

import moe.fidorial.mcaviewer.nbt.NamedTag;
import moe.fidorial.mcaviewer.nbt.NbtCompression;
import moe.fidorial.mcaviewer.nbt.NbtException;
import moe.fidorial.mcaviewer.nbt.NbtFile;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Minecraft region file: Anvil ({@code .mca}, 1.2+) or McRegion ({@code .mcr}, Beta 1.3 \u2013 1.1).
 * <p>
 * Layout: an 8 KiB header made of 1024 chunk locations (3-byte sector offset + 1-byte sector
 * count) followed by 1024 timestamps, then 4 KiB sectors. Each chunk starts with a 4-byte length,
 * a compression id (1 GZip, 2 Zlib, 3 none, 4 LZ4, 127 custom; +128 when the data lives in an
 * external {@code c.X.Z.mcc} file) and the compressed NBT.
 * The same format is used by {@code region/}, {@code entities/} and {@code poi/} folders.
 */
public final class RegionFile {

    public static final int SECTOR_SIZE = 4096;
    public static final int CHUNKS = 1024;
    private static final int HEADER_SIZE = 2 * SECTOR_SIZE;
    private static final int EXTERNAL_FLAG = 0x80;
    private static final Pattern NAME = Pattern.compile("^r\\.(-?\\d+)\\.(-?\\d+)\\.(mca|mcr)$");

    private final RegionSource source;
    private final long fileSize;
    private final Integer regionX;
    private final Integer regionZ;
    private final List<ChunkEntry> chunks;

    private RegionFile(final RegionSource source, final long fileSize, final Integer regionX, final Integer regionZ, final List<ChunkEntry> chunks) {
        this.source = source;
        this.fileSize = fileSize;
        this.regionX = regionX;
        this.regionZ = regionZ;
        this.chunks = chunks;
    }

    /**
     * Reads the header. {@code fileName} (e.g. {@code r.-1.2.mca}) gives the world position of the region.
     */
    public static RegionFile open(final RegionSource source, final String fileName) throws IOException {
        final long size = source.size();
        final int[] position = regionPosition(fileName);
        final Integer rx = position == null ? null : position[0];
        final Integer rz = position == null ? null : position[1];
        if (size == 0) {
            return new RegionFile(source, 0, rx, rz, List.of());
        }
        if (size < HEADER_SIZE) {
            throw new NbtException("Not a region file: " + size + " bytes is smaller than the 8 KiB header");
        }
        final ByteBuffer header = ByteBuffer.wrap(source.read(0, HEADER_SIZE));
        final List<ChunkEntry> entries = new ArrayList<>();
        for (int i = 0; i < CHUNKS; i++) {
            final int location = header.getInt(i * 4);
            if (location == 0) continue;
            final int sectorOffset = location >>> 8;
            final int sectorCount = location & 0xFF;
            final int timestamp = header.getInt(SECTOR_SIZE + i * 4);
            entries.add(new ChunkEntry(i, i & 31, i >> 5, sectorOffset, sectorCount, timestamp));
        }
        return new RegionFile(source, size, rx, rz, Collections.unmodifiableList(entries));
    }

    /**
     * Region coordinates {x, z} encoded in a {@code r.X.Z.mca} file name, or null.
     */
    public static int[] regionPosition(String fileName) {
        if (fileName.endsWith(".bak")) fileName = fileName.substring(0, fileName.length() - 4);
        final Matcher m = NAME.matcher(fileName);
        if (!m.matches()) return null;
        try {
            return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
        } catch (final NumberFormatException e) {
            return null; // absurd coordinates: treat the name as unknown
        }
    }

    /**
     * File holding an oversized chunk, next to the region file.
     */
    public static String externalChunkFileName(final int chunkX, final int chunkZ) {
        return "c." + chunkX + "." + chunkZ + ".mcc";
    }

    private static String customAlgorithmName(final byte[] payload) {
        if (payload.length < 2) return "?";
        final int len = ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF);
        if (len > payload.length - 2) return "?";
        return new String(payload, 2, len, StandardCharsets.UTF_8);
    }

    public List<ChunkEntry> chunks() {
        return chunks;
    }

    public long fileSize() {
        return fileSize;
    }

    public boolean hasWorldPosition() {
        return regionX != null;
    }

    public int regionX() {
        return regionX == null ? 0 : regionX;
    }

    public int regionZ() {
        return regionZ == null ? 0 : regionZ;
    }

    /**
     * World chunk X of a chunk of this region (equals local X when the file name is unknown).
     */
    public int chunkX(final ChunkEntry entry) {
        return regionX() * 32 + entry.localX();
    }

    public int chunkZ(final ChunkEntry entry) {
        return regionZ() * 32 + entry.localZ();
    }

    /**
     * Reads, decompresses and parses one chunk.
     */
    public ChunkData readChunk(final ChunkEntry entry) throws IOException {
        if (entry.sectorOffset() < 2) {
            throw new NbtException("Chunk points inside the region header (sector " + entry.sectorOffset() + ")");
        }
        final long start = (long) entry.sectorOffset() * SECTOR_SIZE;
        if (start + 5 > fileSize) {
            throw new NbtException("Chunk starts after the end of the file (sector " + entry.sectorOffset() + ")");
        }
        final ByteBuffer prefix = ByteBuffer.wrap(source.read(start, 5));
        final int length = prefix.getInt();
        final int compressionByte = prefix.get() & 0xFF;
        final boolean external = (compressionByte & EXTERNAL_FLAG) != 0;
        final int compressionId = compressionByte & ~EXTERNAL_FLAG;

        final byte[] payload;
        if (external) {
            final String mcc = externalChunkFileName(chunkX(entry), chunkZ(entry));
            payload = source.readSibling(mcc);
            if (payload == null) {
                throw new NbtException("This chunk is stored in the external file " + mcc + ", which was not found next to the region file");
            }
        } else {
            if (length <= 0) {
                throw new NbtException("Invalid chunk length " + length);
            }
            if (start + 4 + length > fileSize) {
                throw new NbtException("Chunk data is truncated (" + length + " bytes announced, file ends earlier)");
            }
            payload = source.read(start + 5, length - 1);
        }

        final NbtCompression compression = NbtCompression.fromRegionId(compressionId);
        if (compression == null) {
            if (compressionId == 127) {
                throw new NbtException("Chunk uses the custom compression \"" + customAlgorithmName(payload) + "\", which cannot be decoded");
            }
            throw new NbtException("Unknown chunk compression id " + compressionId);
        }
        final NamedTag root = NbtFile.parse(payload, compression);
        return new ChunkData(root, compressionId, external, payload.length);
    }

    /**
     * One populated slot of the region header.
     */
    public record ChunkEntry(int index, int localX, int localZ, int sectorOffset, int sectorCount, int timestamp) {
        /**
         * Last save time in epoch seconds (0 if never set).
         */
        public long timestampSeconds() {
            return timestamp & 0xFFFFFFFFL;
        }

        public int allocatedBytes() {
            return sectorCount * SECTOR_SIZE;
        }
    }

    /**
     * A decoded chunk.
     */
    public record ChunkData(NamedTag root, int compressionId, boolean external, int compressedSize) {
        public String compressionName() {
            return NbtCompression.regionIdName(compressionId);
        }
    }
}
