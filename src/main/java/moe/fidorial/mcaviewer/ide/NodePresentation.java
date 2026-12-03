package moe.fidorial.mcaviewer.ide;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.ui.JBColor;
import com.intellij.ui.SimpleTextAttributes;
import moe.fidorial.mcaviewer.ide.ViewerNode.ChunkNode;
import moe.fidorial.mcaviewer.ide.ViewerNode.ErrorNode;
import moe.fidorial.mcaviewer.ide.ViewerNode.FileRootNode;
import moe.fidorial.mcaviewer.ide.ViewerNode.TagNode;
import moe.fidorial.mcaviewer.nbt.NbtTag;
import moe.fidorial.mcaviewer.nbt.Snbt;
import moe.fidorial.mcaviewer.region.RegionFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Icon and text fragments of a node, shared by the tree renderer and speed search.
 */
final class NodePresentation {

    static final SimpleTextAttributes NUMBER = new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN,
            new JBColor(new Color(0x1750EB), new Color(0x2AACB8)));
    static final SimpleTextAttributes STRING = new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN,
            new JBColor(new Color(0x067D17), new Color(0x6AAB73)));
    /**
     * Same colors as modified files in the project view.
     */
    static final SimpleTextAttributes MODIFIED = new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN,
            new JBColor(new Color(0x0032A0), new Color(0x6897BB)));
    private static final int MAX_INLINE_STRING = 300;
    private static final List<String> PREVIEW_KEYS = List.of("id", "Name", "name");
    final @Nullable Icon icon;
    final List<Fragment> fragments = new ArrayList<>();

    private NodePresentation(@Nullable final Icon icon) {
        this.icon = icon;
    }

    static @NotNull NodePresentation of(final Object node) {
        if (node instanceof final FileRootNode root) return file(root);
        if (node instanceof final ChunkNode chunk) return chunk(chunk);
        if (node instanceof final TagNode tag) return tag(tag);
        if (node instanceof final ErrorNode error) {
            return new NodePresentation(AllIcons.General.Error)
                    .add(McaViewerBundle.message("node.error", error.message), SimpleTextAttributes.ERROR_ATTRIBUTES);
        }
        return new NodePresentation(null).add(String.valueOf(node), SimpleTextAttributes.REGULAR_ATTRIBUTES);
    }

    private static NodePresentation file(final FileRootNode root) {
        final NodePresentation p = new NodePresentation(root.region != null ? McaIcons.REGION : McaIcons.NBT);
        p.add(root.fileName, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES);
        if (root.region != null) {
            final int chunks = root.areChildrenLoaded() ? root.getChildCount() : root.region.chunks().size();
            p.add("  " + McaViewerBundle.message("node.region.summary", chunks), SimpleTextAttributes.GRAYED_ATTRIBUTES);
        } else if (root.nbt != null) {
            final NbtTag tag = root.nbt.root().tag();
            String summary = root.nbt.compression().displayName;
            final int size = root.areChildrenLoaded() && tag instanceof NbtTag.CompoundTag ? root.getChildCount() : NbtTag.sizeOf(tag);
            if (size >= 0) summary += " \u00b7 " + McaViewerBundle.message("node.entries", size);
            p.add("  " + summary, SimpleTextAttributes.GRAYED_ATTRIBUTES);
        }
        return p;
    }

    private static NodePresentation chunk(final ChunkNode node) {
        final RegionFile.ChunkEntry e = node.entry;
        final NodePresentation p = new NodePresentation(node.error != null ? AllIcons.General.Error : McaIcons.CHUNK);
        p.add(McaViewerBundle.message("node.chunk", e.localX(), e.localZ()), node.touched ? MODIFIED : SimpleTextAttributes.REGULAR_ATTRIBUTES);
        if (node.region.hasWorldPosition()) {
            p.add("    " + McaViewerBundle.message("node.chunk.world", node.region.chunkX(e), node.region.chunkZ(e)),
                    SimpleTextAttributes.GRAYED_ATTRIBUTES);
        }
        if (node.data != null) {
            String info = "  \u00b7 " + StringUtil.formatFileSize(node.data.compressedSize()) + " " + node.data.compressionName().toLowerCase(Locale.ROOT);
            if (node.data.external()) info += " \u00b7 " + McaViewerBundle.message("node.chunk.external");
            p.add(info, SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES);
        }
        return p;
    }

    private static NodePresentation tag(final TagNode node) {
        final NodePresentation p = new NodePresentation(TagIcons.of(node.tag.type()));
        final SimpleTextAttributes nameStyle = node.edited ? MODIFIED : SimpleTextAttributes.REGULAR_ATTRIBUTES;
        if (node.name != null) {
            if (!node.name.isEmpty()) {
                p.add(node.name, nameStyle);
                p.add(": ", nameStyle);
            }
        } else {
            p.add("[" + node.index() + "]  ", node.edited ? MODIFIED : SimpleTextAttributes.GRAYED_ATTRIBUTES);
        }
        switch (node.tag) {
            case final NbtTag.CompoundTag c -> {
                // palette entries, entities, items and block entities are much easier to scan with their id
                final String preview = node.areChildrenLoaded() ? previewOf(node) : previewOf(c);
                if (preview != null) p.add(inlineString(preview) + "  ", STRING);
                p.add(McaViewerBundle.message("node.entries", node.size()), SimpleTextAttributes.GRAYED_ATTRIBUTES);
            }
            case final NbtTag.ListTag l ->
                    p.add(McaViewerBundle.message("node.entries", node.size()), SimpleTextAttributes.GRAYED_ATTRIBUTES);
            case final NbtTag.ByteArrayTag a ->
                    p.add(McaViewerBundle.message("node.bytes", a.value().length), SimpleTextAttributes.GRAYED_ATTRIBUTES);
            case final NbtTag.LongArrayTag a ->
                    p.add(McaViewerBundle.message("node.longs", a.value().length), SimpleTextAttributes.GRAYED_ATTRIBUTES);
            case final NbtTag.IntArrayTag a -> {
                if (isUuid(node.name, a)) {
                    p.add(Snbt.uuidOf(a.value()).toString(), STRING);
                    p.add("  " + McaViewerBundle.message("node.ints", 4), SimpleTextAttributes.GRAYED_ATTRIBUTES);
                } else {
                    p.add(McaViewerBundle.message("node.ints", a.value().length), SimpleTextAttributes.GRAYED_ATTRIBUTES);
                }
            }
            case final NbtTag.StringTag s -> p.add(inlineString(s.value()), STRING);
            default -> p.add(scalarValue(node.tag), NUMBER);
        }
        return p;
    }

    /**
     * Minecraft stores UUIDs as int[4]; the tag name says so (UUID, Owner, LoveCause, ...UUID).
     */
    static boolean isUuid(@Nullable final String name, final NbtTag.IntArrayTag tag) {
        if (tag.value().length != 4 || name == null) return false;
        final String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("uuid") || lower.equals("owner") || lower.equals("lovecause")
                || lower.equals("thrower") || lower.equals("angry_at") || lower.equals("angryat");
    }

    /**
     * The {@code id} or {@code Name} string of a compound (entity, item, block state...), if any.
     */
    static @Nullable String previewOf(final NbtTag.CompoundTag compound) {
        for (final String key : PREVIEW_KEYS) {
            if (compound.get(key) instanceof NbtTag.StringTag(final String value) && !value.isEmpty()) return value;
        }
        return null;
    }

    /**
     * Same as {@link #previewOf(NbtTag.CompoundTag)}, from the (possibly edited) children.
     */
    private static @Nullable String previewOf(final ViewerNode node) {
        for (final String key : PREVIEW_KEYS) {
            final String value = node.childString(key);
            if (value != null && !value.isEmpty()) return value;
        }
        return null;
    }

    /**
     * Plain value without SNBT type suffix.
     */
    static String scalarValue(final NbtTag tag) {
        return switch (tag) {
            case final NbtTag.ByteTag t -> Byte.toString(t.value());
            case final NbtTag.ShortTag t -> Short.toString(t.value());
            case final NbtTag.IntTag t -> Integer.toString(t.value());
            case final NbtTag.LongTag t -> Long.toString(t.value());
            case final NbtTag.FloatTag t -> Float.toString(t.value());
            case final NbtTag.DoubleTag t -> Double.toString(t.value());
            case final NbtTag.StringTag t -> t.value();
            default -> Snbt.compact(tag);
        };
    }

    private static String inlineString(final String value) {
        String s = value.replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t");
        if (s.length() > MAX_INLINE_STRING) s = s.substring(0, MAX_INLINE_STRING) + "\u2026";
        return s;
    }

    private NodePresentation add(final String text, final SimpleTextAttributes attributes) {
        fragments.add(new Fragment(text, attributes));
        return this;
    }

    String plainText() {
        final StringBuilder sb = new StringBuilder();
        for (final Fragment f : fragments) sb.append(f.text());
        return sb.toString();
    }

    record Fragment(String text, SimpleTextAttributes attributes) {
    }
}
