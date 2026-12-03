package moe.fidorial.mcaviewer.nbt;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * A standalone NBT document (level.dat, playerdata/*.dat, structure .nbt, .schem, .litematic, .mcc...).
 */
public record NbtFile(NamedTag root, NbtCompression compression) {

    /**
     * Parses a whole file, auto-detecting GZip / Zlib / LZ4 / uncompressed.
     */
    public static NbtFile parse(final byte[] content) throws NbtException {
        if (content.length == 0) {
            throw new NbtException("The file is empty");
        }
        final NbtCompression compression = NbtCompression.detect(content, content.length);
        return new NbtFile(parse(content, compression), compression);
    }

    public static NamedTag parse(final byte[] content, final NbtCompression compression) throws NbtException {
        try (final InputStream in = compression.wrap(new ByteArrayInputStream(content))) {
            return NbtReader.readNamed(in);
        } catch (final NbtException e) {
            throw e;
        } catch (final IOException e) {
            throw new NbtException(compression.displayName + " decompression failed: " + e.getMessage(), e);
        }
    }

    /**
     * Cheap check used for file-type detection: does this prefix look like the start of an NBT
     * document (a compound root, possibly compressed)?
     */
    public static boolean looksLikeNbt(final byte[] head, final int length) {
        final NbtCompression compression = NbtCompression.detect(head, length);
        if (compression == NbtCompression.LZ4) {
            // a prefix rarely contains a whole LZ4 block; the 8-byte magic is specific enough
            return true;
        }
        final byte[] plain = new byte[64];
        int read = 0;
        try (final InputStream in = compression.wrap(new ByteArrayInputStream(head, 0, length))) {
            while (read < plain.length) {
                final int n = in.read(plain, read, plain.length - read);
                if (n < 0) break;
                read += n;
            }
        } catch (final IOException | RuntimeException e) {
            // a truncated prefix may fail after the first bytes were produced
        }
        if (read < 3) return false;
        final int rootType = plain[0] & 0xFF;
        if (rootType != NbtType.COMPOUND.id) return false;
        final int nameLength = ((plain[1] & 0xFF) << 8) | (plain[2] & 0xFF);
        if (nameLength > 255) return false;
        final int afterName = 3 + nameLength;
        if (afterName < read) {
            // first child tag type (or TAG_End for an empty compound)
            return (plain[afterName] & 0xFF) <= NbtType.LONG_ARRAY.id;
        }
        return compression != NbtCompression.NONE;
    }
}
