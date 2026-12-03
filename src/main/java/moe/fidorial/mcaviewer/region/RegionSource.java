package moe.fidorial.mcaviewer.region;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Random access to the bytes of a region file, plus access to sibling {@code c.X.Z.mcc} files
 * that hold oversized chunks.
 */
public interface RegionSource {

    /**
     * Reads directly from disk. The file is opened for each read and closed right away, so
     * Minecraft can keep writing to it (important on Windows).
     */
    static RegionSource of(final Path path) {
        return new RegionSource() {
            @Override
            public long size() throws IOException {
                return Files.size(path);
            }

            @Override
            public byte[] read(final long offset, final int length) throws IOException {
                try (final FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
                    final ByteBuffer buffer = ByteBuffer.allocate(length);
                    long position = offset;
                    while (buffer.hasRemaining()) {
                        final int n = channel.read(buffer, position);
                        if (n < 0) throw new EOFException("Unexpected end of region file");
                        position += n;
                    }
                    return buffer.array();
                }
            }

            @Override
            public byte[] readSibling(final String fileName) throws IOException {
                final Path parent = path.getParent();
                if (parent == null) return null;
                try {
                    return Files.readAllBytes(parent.resolve(fileName));
                } catch (final NoSuchFileException e) {
                    return null;
                }
            }
        };
    }

    /**
     * In-memory region (e.g. a file inside an archive). Siblings are resolved through {@code siblings}.
     */
    static RegionSource of(final byte[] content, final SiblingReader siblings) {
        return new RegionSource() {
            @Override
            public long size() {
                return content.length;
            }

            @Override
            public byte[] read(final long offset, final int length) throws IOException {
                if (offset < 0 || offset + length > content.length) {
                    throw new EOFException("Unexpected end of region file");
                }
                final byte[] result = new byte[length];
                System.arraycopy(content, (int) offset, result, 0, length);
                return result;
            }

            @Override
            public byte[] readSibling(final String fileName) throws IOException {
                return siblings == null ? null : siblings.read(fileName);
            }
        };
    }

    long size() throws IOException;

    byte[] read(long offset, int length) throws IOException;

    /**
     * Contents of a file next to the region file, or {@code null} if it does not exist.
     */
    byte[] readSibling(String fileName) throws IOException;

    @FunctionalInterface
    interface SiblingReader {
        byte[] read(String fileName) throws IOException;
    }
}
