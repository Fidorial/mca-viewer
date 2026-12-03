package moe.fidorial.mcaviewer.region;

import moe.fidorial.mcaviewer.io.SafeFileWriter;
import moe.fidorial.mcaviewer.nbt.NamedTag;
import moe.fidorial.mcaviewer.nbt.NbtCompression;
import moe.fidorial.mcaviewer.nbt.NbtException;
import moe.fidorial.mcaviewer.nbt.NbtWriter;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Saves edited chunks into a region file.
 * <p>
 * The file is re-read at save time: every chunk that was not edited is copied byte for byte from
 * what is on disk <i>now</i>, edited chunks are serialised with their original compression, and the
 * result is laid out compactly and written atomically. Like Minecraft, a chunk needing 256 sectors
 * (1 MiB) or more goes to an external {@code c.X.Z.mcc} file; an external file that is no longer
 * needed is renamed to {@code c.X.Z.mcc.bak}.
 */
public final class RegionWriter {

    private static final int SECTOR = RegionFile.SECTOR_SIZE;
    private static final int HEADER = 2 * SECTOR;
    private static final int EXTERNAL_FLAG = 0x80;
    private static final int MAX_INLINE_SECTORS = 256;

    private RegionWriter() {
    }

    /**
     * @param changes chunk index (x + z * 32) to change
     * @param now     timestamp stored for edited chunks, in epoch seconds
     * @param backup  copy the region (and rewritten .mcc files) to {@code .bak} first
     */
    public static Result write(final Path regionPath, final Map<Integer, ChunkChange> changes, final long now, final boolean backup) throws IOException {
        final byte[] old = Files.exists(regionPath) ? Files.readAllBytes(regionPath) : new byte[0];
        if (old.length != 0 && old.length < HEADER) {
            throw new NbtException("Not a region file: " + old.length + " bytes is smaller than the 8 KiB header");
        }
        final ByteBuffer oldHeader = old.length == 0 ? ByteBuffer.allocate(HEADER) : ByteBuffer.wrap(old, 0, HEADER);
        final int[] position = RegionFile.regionPosition(regionPath.getFileName().toString());
        final Path dir = regionPath.toAbsolutePath().getParent();

        final byte[][] records = new byte[RegionFile.CHUNKS][];
        final int[] timestamps = new int[RegionFile.CHUNKS];
        final List<Path> externalWritten = new ArrayList<>();
        final List<Path> externalToDelete = new ArrayList<>();
        int written = 0;
        int deleted = 0;

        for (int i = 0; i < RegionFile.CHUNKS; i++) {
            final int location = oldHeader.getInt(i * 4);
            final int sectorOffset = location >>> 8;
            final int sectorCount = location & 0xFF;
            final long start = (long) sectorOffset * SECTOR;
            final boolean valid = location != 0 && sectorOffset >= 2 && sectorCount > 0 && start + 5 <= old.length;
            final boolean wasExternal = valid && (old[(int) start + 4] & EXTERNAL_FLAG) != 0;
            final ChunkChange change = changes.get(i);

            if (change == null) {
                if (valid) { // untouched: same bytes as on disk
                    records[i] = Arrays.copyOfRange(old, (int) start, (int) start + sectorCount * SECTOR);
                    timestamps[i] = oldHeader.getInt(SECTOR + i * 4);
                }
                continue;
            }
            final Path mcc = externalPath(dir, position, i);
            if (change.isDelete()) {
                if (wasExternal && mcc != null) externalToDelete.add(mcc);
                deleted++;
                continue;
            }

            NbtCompression compression = NbtCompression.fromRegionId(change.compressionId());
            if (compression == null) compression = NbtCompression.ZLIB;
            final byte[] data = NbtWriter.toBytes(change.root(), compression);
            final int sectors = (data.length + 5 + SECTOR - 1) / SECTOR;
            final ByteBuffer record;
            if (sectors >= MAX_INLINE_SECTORS) {
                if (mcc == null) {
                    throw new NbtException("Chunk " + i + " is larger than 1 MiB and needs an external .mcc file, "
                            + "which requires a region file named r.X.Z.mca");
                }
                SafeFileWriter.write(mcc, data, backup && Files.exists(mcc));
                externalWritten.add(mcc);
                record = ByteBuffer.allocate(SECTOR);
                record.putInt(1).put((byte) (compression.regionId() | EXTERNAL_FLAG));
            } else {
                record = ByteBuffer.allocate(sectors * SECTOR);
                record.putInt(data.length + 1).put((byte) compression.regionId()).put(data);
                if (wasExternal && mcc != null) externalToDelete.add(mcc);
            }
            records[i] = record.array();
            timestamps[i] = (int) now;
            written++;
        }

        // compact layout: header, then the chunks in index order
        long totalSectors = 2;
        for (final byte[] r : records) if (r != null) totalSectors += r.length / SECTOR;
        if (totalSectors * SECTOR > Integer.MAX_VALUE) throw new NbtException("Region file would be too large");
        final ByteBuffer out = ByteBuffer.allocate((int) totalSectors * SECTOR);
        int sector = 2;
        for (int i = 0; i < RegionFile.CHUNKS; i++) {
            if (records[i] == null) continue;
            final int count = records[i].length / SECTOR;
            out.putInt(i * 4, (sector << 8) | count);
            out.putInt(SECTOR + i * 4, timestamps[i]);
            out.put(sector * SECTOR, records[i]);
            sector += count;
        }
        SafeFileWriter.write(regionPath, out.array(), backup);

        // the chunk is back inside the region (or deleted): its old .mcc is no longer read, keep it as a backup
        final List<Path> externalRetired = new ArrayList<>();
        for (final Path mcc : externalToDelete) {
            if (Files.exists(mcc)) {
                Files.move(mcc, SafeFileWriter.backupOf(mcc), StandardCopyOption.REPLACE_EXISTING);
                externalRetired.add(mcc);
            }
        }
        return new Result(written, deleted, externalWritten, externalRetired);
    }

    private static Path externalPath(final Path dir, final int[] position, final int index) {
        if (position == null || dir == null) return null;
        final int chunkX = position[0] * 32 + (index & 31);
        final int chunkZ = position[1] * 32 + (index >> 5);
        return dir.resolve(RegionFile.externalChunkFileName(chunkX, chunkZ));
    }

    /**
     * New content of a chunk; a null root deletes the chunk.
     */
    public record ChunkChange(NamedTag root, int compressionId) {
        public static ChunkChange delete() {
            return new ChunkChange(null, 0);
        }

        public boolean isDelete() {
            return root == null;
        }
    }

    /**
     * {@code externalRetired}: .mcc files no longer used, renamed to {@code .mcc.bak}.
     */
    public record Result(int written, int deleted, List<Path> externalWritten, List<Path> externalRetired) {
    }
}
