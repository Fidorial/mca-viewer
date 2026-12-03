package moe.fidorial.mcaviewer.ide;

import com.intellij.openapi.util.text.StringUtil;
import moe.fidorial.mcaviewer.ide.ViewerNode.ChunkNode;
import moe.fidorial.mcaviewer.ide.ViewerNode.ErrorNode;
import moe.fidorial.mcaviewer.ide.ViewerNode.FileRootNode;
import moe.fidorial.mcaviewer.ide.ViewerNode.TagNode;
import moe.fidorial.mcaviewer.nbt.NbtTag;
import moe.fidorial.mcaviewer.nbt.Snbt;
import moe.fidorial.mcaviewer.region.RegionFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.tree.TreeNode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Text shown in the details pane for the selected node.
 */
final class NodeDetails {

    static final int MAX_CONTENT = 500_000;
    private final List<String[]> properties = new ArrayList<>();
    private String content = "";
    private boolean table;
    private NodeDetails() {
    }

    static @NotNull Text describe(@Nullable final Object node) {
        final NodeDetails d = new NodeDetails();
        if (node instanceof final TagNode tag) d.tag(tag);
        else if (node instanceof final ChunkNode chunk) d.chunk(chunk);
        else if (node instanceof final FileRootNode root) d.file(root);
        else if (node instanceof final ErrorNode error)
            d.content = McaViewerBundle.message("details.error") + ": " + error.message;
        return new Text(d.render(), !d.table);
    }

    /**
     * NBT path of a tag, as accepted by {@code /data get}: {@code sections[3].block_states.palette[0].Name}.
     */
    static @NotNull String pathOf(@NotNull final TreeNode node) {
        final Deque<String> parts = new ArrayDeque<>();
        TreeNode current = node;
        while (current instanceof final TagNode tag) {
            if (tag.name != null) {
                if (!tag.name.isEmpty() || !(tag.getParent() instanceof FileRootNode))
                    parts.addFirst("." + Snbt.key(tag.name));
            } else {
                parts.addFirst("[" + tag.index() + "]");
            }
            current = current.getParent();
        }
        final String path = String.join("", parts);
        return path.startsWith(".") ? path.substring(1) : path;
    }

    /**
     * Array as a table: an index column, then {@code perRow} right-aligned values per line.
     */
    private static String rows(final int length, final int perRow, final int valueWidth, final IndexFormatter value) {
        final StringBuilder sb = new StringBuilder();
        final int indexWidth = Integer.toString(Math.max(0, length - 1)).length();
        for (int i = 0; i < length; i++) {
            if (i % perRow == 0) {
                if (i > 0) sb.append('\n');
                final String index = Integer.toString(i);
                sb.append(" ".repeat(indexWidth - index.length())).append(index).append(" \u2502");
            }
            final String v = value.format(i);
            sb.append(" ".repeat(Math.max(1, valueWidth + 1 - v.length()))).append(v);
            if (sb.length() > MAX_CONTENT) {
                sb.append('\n').append(McaViewerBundle.message("details.truncated", length - i - 1));
                break;
            }
        }
        return sb.toString();
    }

    private static String truncate(final String s) {
        if (s.length() <= MAX_CONTENT) return s;
        return s.substring(0, MAX_CONTENT) + "\n" + McaViewerBundle.message("details.truncated", s.length() - MAX_CONTENT);
    }

    // ------------------------------------------------------------------------------------------

    private static String formatTime(final long epochSeconds) {
        final String text = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
                .format(Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.systemDefault()));
        // recent JDKs put U+202F / U+00A0 in localized times, which editor fonts show as "NNBSP"
        return text.replace('\u202F', ' ').replace('\u00A0', ' ');
    }

    private void prop(final String key, final Object value) {
        properties.add(new String[]{McaViewerBundle.message(key), String.valueOf(value)});
    }

    private String render() {
        int width = 0;
        for (final String[] p : properties) width = Math.max(width, p[0].length());
        final StringBuilder sb = new StringBuilder();
        for (final String[] p : properties) {
            sb.append(p[0]).append(" ".repeat(width - p[0].length() + 2)).append(p[1]).append('\n');
        }
        if (!content.isEmpty()) {
            if (!properties.isEmpty()) sb.append('\n');
            sb.append(content);
        }
        // documents only accept \n line separators
        return StringUtil.convertLineSeparators(sb.toString());
    }

    // ------------------------------------------------------------------------------------------

    private void tag(final TagNode node) {
        final NbtTag tag = node.currentTag();
        final String path = pathOf(node);
        if (!path.isEmpty()) prop("details.path", path);
        String type = tag.type().tagName;
        if (tag instanceof final NbtTag.ListTag list && list.size() > 0)
            type += " (" + list.elementType().tagName + ")";
        final int size = NbtTag.sizeOf(tag);
        if (size >= 0) type += " \u00B7 " + size;
        prop("details.type", type);
        switch (tag) {
            case final NbtTag.CompoundTag c -> content = Snbt.pretty(c, MAX_CONTENT);
            case final NbtTag.ListTag l -> content = Snbt.pretty(l, MAX_CONTENT);
            case final NbtTag.StringTag s -> {
                prop("details.size", s.value().length());
                content = truncate(s.value());
            }
            case final NbtTag.ByteArrayTag a -> {
                table = true;
                content = rows(a.value().length, 8, 4, i -> Byte.toString(a.value()[i]));
            }
            case final NbtTag.IntArrayTag a -> {
                if (NodePresentation.isUuid(node.name, a)) prop("details.uuid", Snbt.uuidOf(a.value()));
                table = true;
                content = rows(a.value().length, 4, 11, i -> Integer.toString(a.value()[i]));
            }
            case final NbtTag.LongArrayTag a -> {
                table = true;
                content = rows(a.value().length, 2, 20, i -> Long.toString(a.value()[i]));
            }
            default -> {
                prop("details.value", NodePresentation.scalarValue(tag));
                content = "SNBT: " + Snbt.scalar(tag);
            }
        }
    }

    private void chunk(final ChunkNode node) {
        final RegionFile region = node.region;
        final RegionFile.ChunkEntry e = node.entry;
        prop("details.chunk.local", e.localX() + ", " + e.localZ());
        if (region.hasWorldPosition()) {
            final int cx = region.chunkX(e);
            final int cz = region.chunkZ(e);
            prop("details.chunk.world", cx + ", " + cz);
            prop("details.chunk.blocks", "X " + (cx * 16) + " \u2192 " + (cx * 16 + 15) + ",  Z " + (cz * 16) + " \u2192 " + (cz * 16 + 15));
        }
        prop("details.chunk.sectors", McaViewerBundle.message("details.chunk.sectors.value", e.sectorOffset(), e.sectorCount()));
        if (e.timestampSeconds() > 0) prop("details.chunk.saved", formatTime(e.timestampSeconds()));
        if (node.data != null) {
            prop("details.compression", node.data.compressionName());
            prop("details.chunk.compressed", StringUtil.formatFileSize(node.data.compressedSize()));
            if (node.data.external())
                prop("details.chunk.external", "c." + region.chunkX(e) + "." + region.chunkZ(e) + ".mcc");
            final NbtTag root = node.rootFrom(node.data.root().tag());
            if (root instanceof final NbtTag.CompoundTag c) {
                if (c.get("DataVersion") instanceof NbtTag.IntTag(final int value1))
                    prop("details.chunk.dataVersion", value1);
                NbtTag status = c.get("Status");
                if (status == null && c.get("Level") instanceof final NbtTag.CompoundTag level)
                    status = level.get("Status");
                if (status instanceof NbtTag.StringTag(final String value)) prop("details.chunk.status", value);
            }
            content = Snbt.pretty(root, MAX_CONTENT);
        } else if (node.error != null) {
            content = McaViewerBundle.message("details.error") + ": " + node.error;
        } else {
            content = McaViewerBundle.message("details.chunk.notLoaded");
        }
    }

    private void file(final FileRootNode root) {
        prop("details.file", root.fileName);
        prop("details.fileSize", StringUtil.formatFileSize(root.fileSize));
        if (root.region != null) {
            final RegionFile r = root.region;
            if (r.hasWorldPosition()) {
                prop("details.region", r.regionX() + ", " + r.regionZ());
                final int cx = r.regionX() * 32;
                final int cz = r.regionZ() * 32;
                prop("details.chunkRange", "X " + cx + " \u2192 " + (cx + 31) + ",  Z " + cz + " \u2192 " + (cz + 31));
                prop("details.blockRange", "X " + (cx * 16) + " \u2192 " + (cx * 16 + 511) + ",  Z " + (cz * 16) + " \u2192 " + (cz * 16 + 511));
            }
            final int chunks = root.areChildrenLoaded() ? root.getChildCount() : r.chunks().size();
            prop("details.chunks", chunks + " / " + RegionFile.CHUNKS);
            if (chunks == 0) content = McaViewerBundle.message("editor.empty.region");
        } else if (root.nbt != null) {
            prop("details.compression", root.nbt.compression().displayName);
            if (!root.nbt.root().name().isEmpty()) prop("details.rootName", root.nbt.root().name());
            final NbtTag current = root.currentRoot();
            prop("details.type", current.type().tagName);
            content = Snbt.pretty(current, MAX_CONTENT);
        } else if (root.error != null) {
            content = McaViewerBundle.message("details.error") + ": " + root.error;
        }
    }

    private interface IndexFormatter {
        String format(int index);
    }

    /**
     * Text of the pane; tables (arrays) are shown without soft wraps so their columns stay aligned.
     */
    record Text(@NotNull String text, boolean softWrap) {
    }
}
