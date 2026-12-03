package moe.fidorial.mcaviewer.nbt;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Immutable in-memory representation of an NBT tag.
 */
public sealed interface NbtTag {

    /**
     * Number of direct children for containers, number of elements for arrays, -1 otherwise.
     */
    static int sizeOf(final NbtTag tag) {
        return switch (tag) {
            case final ListTag l -> l.size();
            case final CompoundTag c -> c.size();
            case final ByteArrayTag a -> a.value().length;
            case final IntArrayTag a -> a.value().length;
            case final LongArrayTag a -> a.value().length;
            default -> -1;
        };
    }

    NbtType type();

    record ByteTag(byte value) implements NbtTag {
        public NbtType type() {
            return NbtType.BYTE;
        }
    }

    record ShortTag(short value) implements NbtTag {
        public NbtType type() {
            return NbtType.SHORT;
        }
    }

    record IntTag(int value) implements NbtTag {
        public NbtType type() {
            return NbtType.INT;
        }
    }

    record LongTag(long value) implements NbtTag {
        public NbtType type() {
            return NbtType.LONG;
        }
    }

    record FloatTag(float value) implements NbtTag {
        public NbtType type() {
            return NbtType.FLOAT;
        }
    }

    record DoubleTag(double value) implements NbtTag {
        public NbtType type() {
            return NbtType.DOUBLE;
        }
    }

    record StringTag(String value) implements NbtTag {
        public NbtType type() {
            return NbtType.STRING;
        }
    }

    record ByteArrayTag(byte[] value) implements NbtTag {
        public NbtType type() {
            return NbtType.BYTE_ARRAY;
        }

        @Override
        public boolean equals(final Object o) {
            return o instanceof ByteArrayTag(final byte[] value1) && Arrays.equals(value, value1);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(value);
        }

        @Override
        public String toString() {
            return "ByteArrayTag[" + value.length + "]";
        }
    }

    record IntArrayTag(int[] value) implements NbtTag {
        public NbtType type() {
            return NbtType.INT_ARRAY;
        }

        @Override
        public boolean equals(final Object o) {
            return o instanceof IntArrayTag(final int[] value1) && Arrays.equals(value, value1);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(value);
        }

        @Override
        public String toString() {
            return "IntArrayTag[" + value.length + "]";
        }
    }

    record LongArrayTag(long[] value) implements NbtTag {
        public NbtType type() {
            return NbtType.LONG_ARRAY;
        }

        @Override
        public boolean equals(final Object o) {
            return o instanceof LongArrayTag(final long[] value1) && Arrays.equals(value, value1);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(value);
        }

        @Override
        public String toString() {
            return "LongArrayTag[" + value.length + "]";
        }
    }

    /**
     * A list of tags that all share {@code elementType}.
     */
    record ListTag(NbtType elementType, List<NbtTag> value) implements NbtTag {
        public ListTag {
            value = Collections.unmodifiableList(value);
        }

        public NbtType type() {
            return NbtType.LIST;
        }

        public int size() {
            return value.size();
        }
    }

    /**
     * An ordered map of named tags (insertion order = file order).
     */
    record CompoundTag(Map<String, NbtTag> value) implements NbtTag {
        public CompoundTag {
            value = Collections.unmodifiableMap(value);
        }

        public NbtType type() {
            return NbtType.COMPOUND;
        }

        public int size() {
            return value.size();
        }

        public NbtTag get(final String key) {
            return value.get(key);
        }
    }
}
