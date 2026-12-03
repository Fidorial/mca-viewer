package moe.fidorial.mcaviewer.nbt;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UTFDataFormatException;
import java.util.Map;

/**
 * Writes big-endian (Java Edition) NBT, the exact inverse of {@link NbtReader}.
 */
public final class NbtWriter {

    private final DataOutputStream out;

    private NbtWriter(final OutputStream out) {
        this.out = new DataOutputStream(out);
    }

    /**
     * Writes one named root tag, uncompressed.
     */
    public static void write(final OutputStream out, final NamedTag root) throws IOException {
        final NbtWriter writer = new NbtWriter(out);
        try {
            writer.out.writeByte(root.tag().type().id);
            writer.writeString(root.name());
            writer.payload(root.tag());
            writer.out.flush();
        } catch (final UTFDataFormatException e) {
            throw new NbtException("A string is longer than the 65535 bytes NBT allows", e);
        }
    }

    /**
     * Serialises and compresses a whole document.
     */
    public static byte[] toBytes(final NamedTag root, final NbtCompression compression) throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream(16 * 1024);
        try (final OutputStream out = compression.wrapOutput(bytes)) {
            write(out, root);
        }
        return bytes.toByteArray();
    }

    private void writeString(final String s) throws IOException {
        out.writeUTF(s); // modified UTF-8 with an unsigned short length, as NBT expects
    }

    private void payload(final NbtTag tag) throws IOException {
        switch (tag) {
            case final NbtTag.ByteTag t -> out.writeByte(t.value());
            case final NbtTag.ShortTag t -> out.writeShort(t.value());
            case final NbtTag.IntTag t -> out.writeInt(t.value());
            case final NbtTag.LongTag t -> out.writeLong(t.value());
            case final NbtTag.FloatTag t -> out.writeFloat(t.value());
            case final NbtTag.DoubleTag t -> out.writeDouble(t.value());
            case final NbtTag.StringTag t -> writeString(t.value());
            case final NbtTag.ByteArrayTag t -> {
                out.writeInt(t.value().length);
                out.write(t.value());
            }
            case final NbtTag.IntArrayTag t -> {
                out.writeInt(t.value().length);
                for (final int v : t.value()) out.writeInt(v);
            }
            case final NbtTag.LongArrayTag t -> {
                out.writeInt(t.value().length);
                for (final long v : t.value()) out.writeLong(v);
            }
            case final NbtTag.ListTag t -> {
                final NbtType elementType = t.size() == 0 ? t.elementType() : t.value().get(0).type();
                out.writeByte(elementType.id);
                out.writeInt(t.size());
                for (final NbtTag element : t.value()) {
                    if (element.type() != elementType) {
                        throw new NbtException("A list mixes " + elementType.tagName + " and " + element.type().tagName);
                    }
                    payload(element);
                }
            }
            case final NbtTag.CompoundTag t -> {
                for (final Map.Entry<String, NbtTag> e : t.value().entrySet()) {
                    out.writeByte(e.getValue().type().id);
                    writeString(e.getKey());
                    payload(e.getValue());
                }
                out.writeByte(NbtType.END.id);
            }
        }
    }
}
