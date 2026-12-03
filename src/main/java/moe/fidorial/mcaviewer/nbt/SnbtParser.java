package moe.fidorial.mcaviewer.nbt;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Parses SNBT, the text form of NBT used by Minecraft commands:
 * {@code {id: "minecraft:diamond", count: 3, Pos: [1.5d, 64.0d, -2.5d], data: [L; 1L, 2L]}}.
 * <p>
 * Follows Minecraft's rules: number suffixes {@code b s L f d}, {@code true}/{@code false} as bytes,
 * decimals without suffix are doubles, other unquoted words are strings. Errors carry the line
 * and column of the problem.
 */
public final class SnbtParser {

    private static final Pattern BYTE = Pattern.compile("[-+]?(?:0|[1-9][0-9]*)b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SHORT = Pattern.compile("[-+]?(?:0|[1-9][0-9]*)s", Pattern.CASE_INSENSITIVE);
    private static final Pattern INT = Pattern.compile("[-+]?(?:0|[1-9][0-9]*)");
    private static final Pattern LONG = Pattern.compile("[-+]?(?:0|[1-9][0-9]*)l", Pattern.CASE_INSENSITIVE);
    private static final Pattern FLOAT = Pattern.compile("[-+]?(?:[0-9]+[.]?|[0-9]*[.][0-9]+)(?:e[-+]?[0-9]+)?f", Pattern.CASE_INSENSITIVE);
    private static final Pattern DOUBLE_SUFFIX = Pattern.compile("[-+]?(?:[0-9]+[.]?|[0-9]*[.][0-9]+)(?:e[-+]?[0-9]+)?d", Pattern.CASE_INSENSITIVE);
    private static final Pattern DOUBLE_DOT = Pattern.compile("[-+]?(?:[0-9]+[.]|[0-9]*[.][0-9]+)(?:e[-+]?[0-9]+)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern SPECIAL = Pattern.compile("([-+]?)(NaN|Infinity)([fd])", Pattern.CASE_INSENSITIVE);

    private final String text;
    private int pos;

    private SnbtParser(final String text) {
        this.text = text;
    }

    /**
     * Parses one complete SNBT value.
     */
    public static NbtTag parse(final String text) throws NbtException {
        final SnbtParser parser = new SnbtParser(text);
        parser.skipWhitespace();
        if (parser.pos >= text.length()) {
            throw parser.error("Nothing to read: the text is empty");
        }
        final NbtTag tag = parser.readValue(0);
        parser.skipWhitespace();
        if (parser.pos < text.length()) {
            throw parser.error("Unexpected text after the value");
        }
        return tag;
    }

    /**
     * Parses a word typed for a known type (the value field of the edit dialog): the type suffix
     * is optional, so {@code 5} is accepted for a TAG_Long.
     */
    public static NbtTag parseScalar(final NbtType type, final String raw) throws NbtException {
        final String s = raw.strip();
        if (s.isEmpty()) throw new NbtException("Enter a value");
        try {
            return switch (type) {
                case BYTE -> {
                    if (s.equalsIgnoreCase("true")) yield new NbtTag.ByteTag((byte) 1);
                    if (s.equalsIgnoreCase("false")) yield new NbtTag.ByteTag((byte) 0);
                    yield new NbtTag.ByteTag((byte) integer(stripSuffix(s, 'b'), Byte.MIN_VALUE, Byte.MAX_VALUE, type));
                }
                case SHORT ->
                        new NbtTag.ShortTag((short) integer(stripSuffix(s, 's'), Short.MIN_VALUE, Short.MAX_VALUE, type));
                case INT -> new NbtTag.IntTag((int) integer(s, Integer.MIN_VALUE, Integer.MAX_VALUE, type));
                case LONG -> new NbtTag.LongTag(integer(stripSuffix(s, 'l'), Long.MIN_VALUE, Long.MAX_VALUE, type));
                case FLOAT -> new NbtTag.FloatTag(Float.parseFloat(special(stripSuffix(s, 'f'))));
                case DOUBLE -> new NbtTag.DoubleTag(Double.parseDouble(special(stripSuffix(s, 'd'))));
                default -> throw new IllegalArgumentException(type.tagName + " is not a number type");
            };
        } catch (final NumberFormatException e) {
            throw new NbtException("\"" + s + "\" is not a valid " + type.tagName + " value");
        }
    }

    private static String stripSuffix(final String s, final char suffix) {
        return s.length() > 1 && Character.toLowerCase(s.charAt(s.length() - 1)) == suffix ? s.substring(0, s.length() - 1) : s;
    }

    private static String special(final String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "nan", "+nan", "-nan" -> "NaN";
            case "infinity", "+infinity" -> "Infinity";
            case "-infinity" -> "-Infinity";
            default -> s;
        };
    }

    private static long integer(final String s, final long min, final long max, final NbtType type) throws NbtException {
        final long value;
        try {
            value = Long.parseLong(s.startsWith("+") ? s.substring(1) : s);
        } catch (final NumberFormatException e) {
            throw new NbtException("\"" + s + "\" is not a valid " + type.tagName + " value");
        }
        if (value < min || value > max) {
            throw new NbtException(s + " is out of range for " + type.tagName + " (" + min + " to " + max + ")");
        }
        return value;
    }

    // ------------------------------------------------------------------------------------------

    private static boolean isUnquotedChar(final char c) {
        return c >= '0' && c <= '9' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z'
                || c == '_' || c == '-' || c == '.' || c == '+';
    }

    private NbtTag readValue(final int depth) throws NbtException {
        if (depth > NbtReader.MAX_DEPTH) throw error("Nesting is deeper than " + NbtReader.MAX_DEPTH + " levels");
        skipWhitespace();
        if (pos >= text.length()) throw error("Expected a value");
        final char c = text.charAt(pos);
        if (c == '{') return readCompound(depth);
        if (c == '[') return readListOrArray(depth);
        if (c == '"' || c == '\'') return new NbtTag.StringTag(readQuoted());
        final int start = pos;
        final String word = readUnquoted();
        if (word.isEmpty()) throw error("Expected a value but found '" + c + "'");
        return typed(word, start);
    }

    private NbtTag readCompound(final int depth) throws NbtException {
        expect('{');
        final Map<String, NbtTag> entries = new LinkedHashMap<>();
        skipWhitespace();
        if (peek() == '}') {
            pos++;
            return new NbtTag.CompoundTag(entries);
        }
        while (true) {
            skipWhitespace();
            final int keyStart = pos;
            final String key = readKey();
            skipWhitespace();
            expect(':');
            final NbtTag value = readValue(depth + 1);
            if (entries.containsKey(key)) {
                pos = keyStart;
                throw error("The key \"" + key + "\" appears twice");
            }
            entries.put(key, value);
            skipWhitespace();
            final char c = peek();
            if (c == ',') {
                pos++;
                skipWhitespace();
                if (peek() == '}') { // tolerate a trailing comma
                    pos++;
                    break;
                }
            } else if (c == '}') {
                pos++;
                break;
            } else {
                throw error("Expected ',' or '}'");
            }
        }
        return new NbtTag.CompoundTag(entries);
    }

    private NbtTag readListOrArray(final int depth) throws NbtException {
        expect('[');
        if (pos + 1 < text.length() && text.charAt(pos + 1) == ';' && "BILbil".indexOf(text.charAt(pos)) >= 0) {
            final char kind = Character.toUpperCase(text.charAt(pos));
            pos += 2;
            return readArray(kind);
        }
        final List<NbtTag> elements = new ArrayList<>();
        skipWhitespace();
        if (peek() == ']') {
            pos++;
            return new NbtTag.ListTag(NbtType.END, elements);
        }
        NbtType elementType = null;
        while (true) {
            skipWhitespace();
            final int start = pos;
            final NbtTag element = readValue(depth + 1);
            if (elementType == null) {
                elementType = element.type();
            } else if (element.type() != elementType) {
                pos = start;
                throw error("All elements of a list must have the same type: expected " + elementType.tagName
                        + ", found " + element.type().tagName);
            }
            elements.add(element);
            skipWhitespace();
            final char c = peek();
            if (c == ',') {
                pos++;
                skipWhitespace();
                if (peek() == ']') {
                    pos++;
                    break;
                }
            } else if (c == ']') {
                pos++;
                break;
            } else {
                throw error("Expected ',' or ']'");
            }
        }
        return new NbtTag.ListTag(elementType, elements);
    }

    private NbtTag readArray(final char kind) throws NbtException {
        final NbtType type = kind == 'B' ? NbtType.BYTE_ARRAY : kind == 'I' ? NbtType.INT_ARRAY : NbtType.LONG_ARRAY;
        final List<Long> values = new ArrayList<>();
        skipWhitespace();
        if (peek() == ']') {
            pos++;
        } else {
            while (true) {
                skipWhitespace();
                final int start = pos;
                final NbtTag element = readValue(NbtReader.MAX_DEPTH);
                final long value = switch (element) {
                    case final NbtTag.ByteTag t -> t.value();
                    case final NbtTag.ShortTag t -> t.value();
                    case final NbtTag.IntTag t -> t.value();
                    case final NbtTag.LongTag t -> t.value();
                    default -> {
                        pos = start;
                        throw error("Only integers are allowed in " + type.tagName);
                    }
                };
                final long min = kind == 'B' ? Byte.MIN_VALUE : kind == 'I' ? Integer.MIN_VALUE : Long.MIN_VALUE;
                final long max = kind == 'B' ? Byte.MAX_VALUE : kind == 'I' ? Integer.MAX_VALUE : Long.MAX_VALUE;
                if (value < min || value > max) {
                    pos = start;
                    throw error(value + " is out of range for " + type.tagName);
                }
                values.add(value);
                skipWhitespace();
                final char c = peek();
                if (c == ',') {
                    pos++;
                } else if (c == ']') {
                    pos++;
                    break;
                } else {
                    throw error("Expected ',' or ']'");
                }
            }
        }
        return switch (kind) {
            case 'B' -> {
                final byte[] a = new byte[values.size()];
                for (int i = 0; i < a.length; i++) a[i] = (byte) (long) values.get(i);
                yield new NbtTag.ByteArrayTag(a);
            }
            case 'I' -> {
                final int[] a = new int[values.size()];
                for (int i = 0; i < a.length; i++) a[i] = (int) (long) values.get(i);
                yield new NbtTag.IntArrayTag(a);
            }
            default -> {
                final long[] a = new long[values.size()];
                for (int i = 0; i < a.length; i++) a[i] = values.get(i);
                yield new NbtTag.LongArrayTag(a);
            }
        };
    }

    private NbtTag typed(final String word, final int start) throws NbtException {
        try {
            if (BYTE.matcher(word).matches()) {
                return new NbtTag.ByteTag((byte) integer(word.substring(0, word.length() - 1), Byte.MIN_VALUE, Byte.MAX_VALUE, NbtType.BYTE));
            }
            if (SHORT.matcher(word).matches()) {
                return new NbtTag.ShortTag((short) integer(word.substring(0, word.length() - 1), Short.MIN_VALUE, Short.MAX_VALUE, NbtType.SHORT));
            }
            if (LONG.matcher(word).matches()) {
                return new NbtTag.LongTag(integer(word.substring(0, word.length() - 1), Long.MIN_VALUE, Long.MAX_VALUE, NbtType.LONG));
            }
            if (INT.matcher(word).matches()) {
                try {
                    return new NbtTag.IntTag((int) integer(word, Integer.MIN_VALUE, Integer.MAX_VALUE, NbtType.INT));
                } catch (final NbtException e) {
                    throw new NbtException(word + " does not fit in TAG_Int: add the L suffix for a TAG_Long (" + word + "L)");
                }
            }
            if (FLOAT.matcher(word).matches()) {
                return new NbtTag.FloatTag(Float.parseFloat(word.substring(0, word.length() - 1)));
            }
            if (DOUBLE_SUFFIX.matcher(word).matches()) {
                return new NbtTag.DoubleTag(Double.parseDouble(word.substring(0, word.length() - 1)));
            }
            if (DOUBLE_DOT.matcher(word).matches()) {
                return new NbtTag.DoubleTag(Double.parseDouble(word));
            }
            final var special = SPECIAL.matcher(word);
            if (special.matches()) {
                final String number = special.group(1) + (special.group(2).equalsIgnoreCase("nan") ? "NaN" : "Infinity");
                return special.group(3).equalsIgnoreCase("f")
                        ? new NbtTag.FloatTag(Float.parseFloat(number))
                        : new NbtTag.DoubleTag(Double.parseDouble(number));
            }
        } catch (final NbtException e) {
            pos = start;
            throw error(e.getMessage());
        }
        if (word.equalsIgnoreCase("true")) return new NbtTag.ByteTag((byte) 1);
        if (word.equalsIgnoreCase("false")) return new NbtTag.ByteTag((byte) 0);
        return new NbtTag.StringTag(word);
    }

    private String readKey() throws NbtException {
        final char c = peek();
        if (c == '"' || c == '\'') return readQuoted();
        final String key = readUnquoted();
        if (key.isEmpty()) throw error("Expected a key");
        return key;
    }

    private String readUnquoted() {
        final int start = pos;
        while (pos < text.length() && isUnquotedChar(text.charAt(pos))) pos++;
        return text.substring(start, pos);
    }

    private String readQuoted() throws NbtException {
        final int start = pos;
        final char quote = text.charAt(pos++);
        final StringBuilder sb = new StringBuilder();
        while (pos < text.length()) {
            final char c = text.charAt(pos++);
            if (c == quote) return sb.toString();
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            if (pos >= text.length()) break;
            final char e = text.charAt(pos++);
            switch (e) {
                case '\\', '"', '\'' -> sb.append(e);
                case 'n' -> sb.append('\n');
                case 't' -> sb.append('\t');
                case 'r' -> sb.append('\r');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case 's' -> sb.append(' ');
                case 'u' -> {
                    if (pos + 4 > text.length()) throw error("Incomplete \\u escape");
                    try {
                        sb.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
                    } catch (final NumberFormatException ex) {
                        throw error("Invalid \\u escape");
                    }
                    pos += 4;
                }
                default -> {
                    pos -= 2;
                    throw error("Invalid escape sequence \\" + e);
                }
            }
        }
        pos = start;
        throw error("This string is never closed (missing " + quote + ")");
    }

    private void skipWhitespace() {
        while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
    }

    private char peek() {
        return pos < text.length() ? text.charAt(pos) : '\0';
    }

    private void expect(final char c) throws NbtException {
        if (peek() != c) {
            throw error(pos >= text.length() ? "Expected '" + c + "' but the text ends" : "Expected '" + c + "'");
        }
        pos++;
    }

    private NbtException error(final String message) {
        int line = 1;
        int column = 1;
        for (int i = 0; i < Math.min(pos, text.length()); i++) {
            if (text.charAt(i) == '\n') {
                line++;
                column = 1;
            } else {
                column++;
            }
        }
        return new SnbtException(message, line, column, pos);
    }

    /**
     * Parse error with its position (line and column start at 1).
     */
    public static final class SnbtException extends NbtException {
        public final int line;
        public final int column;
        public final int offset;

        SnbtException(final String message, final int line, final int column, final int offset) {
            super(message + " (line " + line + ", column " + column + ")");
            this.line = line;
            this.column = column;
            this.offset = offset;
        }
    }
}
