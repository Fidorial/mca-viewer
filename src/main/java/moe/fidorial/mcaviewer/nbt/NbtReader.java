package moe.fidorial.mcaviewer.nbt;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UTFDataFormatException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads uncompressed, big-endian (Java Edition) NBT data.
 * <p>
 * The reader is defensive: nesting depth and the total amount of memory the
 * decoded tree may use are both bounded, so corrupted or hostile files produce an
 * {@link NbtException} instead of a {@link StackOverflowError} or an {@link OutOfMemoryError}.
 */
public final class NbtReader {

    /**
     * Same limit as Minecraft itself.
     */
    public static final int MAX_DEPTH = 512;
    /**
     * Default memory budget for one document.
     */
    public static final long DEFAULT_MAX_BYTES = 512L * 1024 * 1024;

    private final DataInputStream in;
    private final long maxBytes;
    private long accounted;

    private NbtReader(final InputStream in, final long maxBytes) {
        this.in = new DataInputStream(in instanceof BufferedInputStream ? in : new BufferedInputStream(in, 16 * 1024));
        this.maxBytes = maxBytes;
    }

    /**
     * Reads one named root tag from an uncompressed stream.
     */
    public static NamedTag readNamed(final InputStream in) throws NbtException {
        return readNamed(in, DEFAULT_MAX_BYTES);
    }

    public static NamedTag readNamed(final InputStream in, final long maxBytes) throws NbtException {
        final NbtReader reader = new NbtReader(in, maxBytes);
        try {
            return reader.readRoot();
        } catch (final NbtException e) {
            throw e;
        } catch (final EOFException e) {
            throw new NbtException("Unexpected end of NBT data", e);
        } catch (final UTFDataFormatException e) {
            throw new NbtException("Malformed string in NBT data", e);
        } catch (final IOException e) {
            throw new NbtException("Could not read NBT data: " + e.getMessage(), e);
        }
    }

    private NamedTag readRoot() throws IOException {
        final int typeId = in.readUnsignedByte();
        final NbtType type = NbtType.byId(typeId);
        if (type == NbtType.END) {
            throw new NbtException("NBT data starts with TAG_End (empty document)");
        }
        final String name = readString();
        final NbtTag tag = readPayload(type, 0);
        return new NamedTag(name, tag);
    }

    private NbtTag readPayload(final NbtType type, final int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new NbtException("NBT nesting is deeper than " + MAX_DEPTH + " levels");
        }
        return switch (type) {
            case END -> throw new NbtException("Unexpected TAG_End");
            case BYTE -> {
                account(9);
                yield new NbtTag.ByteTag(in.readByte());
            }
            case SHORT -> {
                account(10);
                yield new NbtTag.ShortTag(in.readShort());
            }
            case INT -> {
                account(12);
                yield new NbtTag.IntTag(in.readInt());
            }
            case LONG -> {
                account(16);
                yield new NbtTag.LongTag(in.readLong());
            }
            case FLOAT -> {
                account(12);
                yield new NbtTag.FloatTag(in.readFloat());
            }
            case DOUBLE -> {
                account(16);
                yield new NbtTag.DoubleTag(in.readDouble());
            }
            case STRING -> new NbtTag.StringTag(readString());
            case BYTE_ARRAY -> {
                final int length = readLength(1);
                final byte[] data = new byte[length];
                in.readFully(data);
                yield new NbtTag.ByteArrayTag(data);
            }
            case INT_ARRAY -> {
                final int length = readLength(4);
                final int[] data = new int[length];
                ByteBuffer.wrap(readBytes(length * 4)).asIntBuffer().get(data);
                yield new NbtTag.IntArrayTag(data);
            }
            case LONG_ARRAY -> {
                final int length = readLength(8);
                final long[] data = new long[length];
                ByteBuffer.wrap(readBytes(length * 8)).asLongBuffer().get(data);
                yield new NbtTag.LongArrayTag(data);
            }
            case LIST -> readList(depth);
            case COMPOUND -> readCompound(depth);
        };
    }

    private NbtTag readList(final int depth) throws IOException {
        final NbtType elementType = NbtType.byId(in.readUnsignedByte());
        final int length = in.readInt();
        if (length < 0) {
            throw new NbtException("Negative list length " + length);
        }
        account(40 + 8L * length);
        if (elementType == NbtType.END && length > 0) {
            throw new NbtException("List of TAG_End with " + length + " elements");
        }
        final List<NbtTag> elements = new ArrayList<>(Math.min(length, 1 << 16));
        for (int i = 0; i < length; i++) {
            elements.add(readPayload(elementType, depth + 1));
        }
        return new NbtTag.ListTag(elementType, elements);
    }

    private NbtTag readCompound(final int depth) throws IOException {
        account(48);
        final Map<String, NbtTag> entries = new LinkedHashMap<>();
        while (true) {
            final NbtType type = NbtType.byId(in.readUnsignedByte());
            if (type == NbtType.END) {
                break;
            }
            final String name = readString();
            account(36);
            final NbtTag value = readPayload(type, depth + 1);
            entries.put(name, value);
        }
        return new NbtTag.CompoundTag(entries);
    }

    private String readString() throws IOException {
        // Java's modified UTF-8, prefixed with an unsigned short length: exactly what NBT uses.
        final String s = in.readUTF();
        account(40 + 2L * s.length());
        return s;
    }

    private int readLength(final int elementSize) throws IOException {
        final int length = in.readInt();
        if (length < 0) {
            throw new NbtException("Negative array length " + length);
        }
        account(16 + (long) length * elementSize);
        return length;
    }

    private byte[] readBytes(final int count) throws IOException {
        final byte[] bytes = new byte[count];
        in.readFully(bytes);
        return bytes;
    }

    private void account(final long bytes) throws NbtException {
        accounted += bytes;
        if (accounted > maxBytes) {
            throw new NbtException("NBT data is too large (more than " + (maxBytes >> 20) + " MiB once decoded)");
        }
    }
}
