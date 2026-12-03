package moe.fidorial.mcaviewer.nbt;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Formats tags as SNBT (the text form used by Minecraft commands, e.g. {@code {Count: 1b, id: "minecraft:stone"}}).
 */
public final class Snbt {

    private static final Pattern SIMPLE_KEY = Pattern.compile("[A-Za-z0-9._+-]+");
    private static final String INDENT = "    ";

    private final boolean pretty;
    private final int maxLength;
    private final StringBuilder out = new StringBuilder();
    private boolean truncated;

    private Snbt(final boolean pretty, final int maxLength) {
        this.pretty = pretty;
        this.maxLength = maxLength;
    }

    /**
     * Single-line SNBT, suitable for commands such as {@code /data merge}.
     */
    public static String compact(final NbtTag tag) {
        return compact(tag, Integer.MAX_VALUE);
    }

    public static String compact(final NbtTag tag, final int maxLength) {
        return new Snbt(false, maxLength).format(tag);
    }

    /**
     * Indented, multi-line SNBT for reading. Output longer than {@code maxLength} is cut.
     */
    public static String pretty(final NbtTag tag, final int maxLength) {
        return new Snbt(true, maxLength).format(tag);
    }

    /**
     * SNBT form of a non-container tag (strings are quoted).
     */
    public static String scalar(final NbtTag tag) {
        return switch (tag) {
            case final NbtTag.ByteTag t -> t.value() + "b";
            case final NbtTag.ShortTag t -> t.value() + "s";
            case final NbtTag.IntTag t -> Integer.toString(t.value());
            case final NbtTag.LongTag t -> t.value() + "L";
            case final NbtTag.FloatTag t -> t.value() + "f";
            case final NbtTag.DoubleTag t -> t.value() + "d";
            case final NbtTag.StringTag t -> quote(t.value());
            default -> compact(tag);
        };
    }

    public static String key(final String key) {
        return SIMPLE_KEY.matcher(key).matches() ? key : quote(key);
    }

    public static String quote(final String s) {
        final char q = s.indexOf('"') >= 0 && s.indexOf('\'') < 0 ? '\'' : '"';
        final StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append(q);
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c == q) sb.append('\\');
                    sb.append(c);
                }
            }
        }
        return sb.append(q).toString();
    }

    /**
     * Minecraft stores UUIDs as int[4], most significant first.
     */
    public static UUID uuidOf(final int[] ints) {
        final long most = ((long) ints[0] << 32) | (ints[1] & 0xFFFFFFFFL);
        final long least = ((long) ints[2] << 32) | (ints[3] & 0xFFFFFFFFL);
        return new UUID(most, least);
    }

    private String format(final NbtTag tag) {
        try {
            write(tag, 0);
        } catch (final Truncated ignored) {
            truncated = true;
        }
        if (truncated) {
            out.append("\n\u2026 (truncated)");
        }
        return out.toString();
    }

    private void append(final String s) {
        if (out.length() + s.length() > maxLength) {
            out.append(s, 0, Math.max(0, maxLength - out.length()));
            throw Truncated.INSTANCE;
        }
        out.append(s);
    }

    private void newline(final int depth) {
        if (pretty) {
            append("\n");
            append(INDENT.repeat(depth));
        }
    }

    private void write(final NbtTag tag, final int depth) {
        switch (tag) {
            case final NbtTag.CompoundTag c -> {
                if (c.size() == 0) {
                    append("{}");
                    return;
                }
                append("{");
                final Iterator<Map.Entry<String, NbtTag>> it = c.value().entrySet().iterator();
                while (it.hasNext()) {
                    final Map.Entry<String, NbtTag> e = it.next();
                    newline(depth + 1);
                    append(key(e.getKey()));
                    append(": ");
                    write(e.getValue(), depth + 1);
                    if (it.hasNext()) append(pretty ? "," : ", ");
                }
                newline(depth);
                append("}");
            }
            case final NbtTag.ListTag l -> {
                if (l.size() == 0) {
                    append("[]");
                    return;
                }
                final boolean multiline = pretty && (l.elementType().isContainer() || l.elementType().isArray()
                        || l.elementType() == NbtType.STRING && l.size() > 4 || l.size() > 16);
                append("[");
                for (int i = 0; i < l.size(); i++) {
                    if (multiline) newline(depth + 1);
                    write(l.value().get(i), depth + 1);
                    if (i < l.size() - 1) append(multiline ? "," : ", ");
                }
                if (multiline) newline(depth);
                append("]");
            }
            case final NbtTag.ByteArrayTag a -> {
                append("[B;");
                final byte[] v = a.value();
                for (int i = 0; i < v.length; i++) {
                    append(i == 0 ? " " : ", ");
                    append(v[i] + "B");
                }
                append("]");
            }
            case final NbtTag.IntArrayTag a -> {
                append("[I;");
                final int[] v = a.value();
                for (int i = 0; i < v.length; i++) {
                    append(i == 0 ? " " : ", ");
                    append(Integer.toString(v[i]));
                }
                append("]");
            }
            case final NbtTag.LongArrayTag a -> {
                append("[L;");
                final long[] v = a.value();
                for (int i = 0; i < v.length; i++) {
                    append(i == 0 ? " " : ", ");
                    append(v[i] + "L");
                }
                append("]");
            }
            default -> append(scalar(tag));
        }
    }

    private static final class Truncated extends RuntimeException {
        static final Truncated INSTANCE = new Truncated();

        private Truncated() {
            super(null, null, false, false);
        }
    }
}
