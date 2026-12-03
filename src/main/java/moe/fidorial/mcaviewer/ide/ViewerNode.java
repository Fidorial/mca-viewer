package moe.fidorial.mcaviewer.ide;

import moe.fidorial.mcaviewer.nbt.NbtFile;
import moe.fidorial.mcaviewer.nbt.NbtTag;
import moe.fidorial.mcaviewer.nbt.NbtType;
import moe.fidorial.mcaviewer.region.RegionFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreeNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tree node whose children are created on first access, so a region with 1024 chunks only
 * decompresses the chunks the user actually opens.
 */
abstract class ViewerNode extends DefaultMutableTreeNode {

    /**
     * Changed by the user since the file was loaded (drawn in the "modified" color).
     */
    boolean edited;
    private boolean childrenLoaded;

    /**
     * Whether the node can have children, answered without loading them.
     */
    protected abstract boolean mayHaveChildren();

    protected abstract void loadChildren();

    /**
     * Stable identifier among siblings, used to restore expansion after a reload.
     */
    abstract @NotNull String key();

    final boolean areChildrenLoaded() {
        return childrenLoaded;
    }

    private void ensureChildren() {
        if (!childrenLoaded) {
            childrenLoaded = true;
            loadChildren();
        }
    }

    @Override
    public int getChildCount() {
        ensureChildren();
        return super.getChildCount();
    }

    @Override
    public TreeNode getChildAt(final int index) {
        ensureChildren();
        return super.getChildAt(index);
    }

    @Override
    public Enumeration<TreeNode> children() {
        ensureChildren();
        return super.children();
    }

    @Override
    public int getIndex(final TreeNode child) {
        ensureChildren();
        return super.getIndex(child);
    }

    @Override
    public boolean isLeaf() {
        return childrenLoaded ? super.getChildCount() == 0 : !mayHaveChildren();
    }

    /**
     * Drops the children so they are rebuilt from the data on next access.
     */
    final void resetChildren() {
        if (childrenLoaded) {
            super.removeAllChildren();
        }
        childrenLoaded = false;
    }

    /**
     * Current content of the tag children of this node, as a compound.
     */
    final Map<String, NbtTag> childrenAsMap() {
        final Map<String, NbtTag> map = new LinkedHashMap<>();
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i) instanceof final TagNode child && child.name != null) {
                map.put(child.name, child.currentTag());
            }
        }
        return map;
    }

    /**
     * Root tag rebuilt from the children once they were loaded (they may have been edited).
     */
    final NbtTag rootFrom(final NbtTag original) {
        if (!childrenLoaded) return original;
        if (original instanceof NbtTag.CompoundTag) return new NbtTag.CompoundTag(childrenAsMap());
        return getChildCount() > 0 && getChildAt(0) instanceof final TagNode only ? only.currentTag() : original;
    }

    /**
     * Names already used by the tag children of this node.
     */
    final Set<String> childNames() {
        final Set<String> names = new HashSet<>();
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i) instanceof final TagNode child && child.name != null) names.add(child.name);
        }
        return names;
    }

    /**
     * String value of a direct child tag, without building the whole compound.
     */
    final @Nullable String childString(final String name) {
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i) instanceof final TagNode child && name.equals(child.name) && child.tag instanceof NbtTag.StringTag(
                    final String value
            )) {
                return value;
            }
        }
        return null;
    }

    /**
     * Adds one node per tag of a root compound (or the root itself if it is not a compound).
     */
    protected final void addRootTags(@NotNull final NbtTag root) {
        if (root instanceof NbtTag.CompoundTag(final Map<String, NbtTag> value)) {
            for (final Map.Entry<String, NbtTag> e : value.entrySet()) {
                add(new TagNode(e.getKey(), -1, e.getValue()));
            }
        } else {
            add(new TagNode("", -1, root));
        }
    }

    // ------------------------------------------------------------------------------------------

    /**
     * Visible root: the opened file.
     */
    static final class FileRootNode extends ViewerNode {
        final String fileName;
        final long fileSize;
        final @Nullable RegionFile region;
        final @Nullable NbtFile nbt;
        final @Nullable String error;

        private FileRootNode(final String fileName, final long fileSize, @Nullable final RegionFile region, @Nullable final NbtFile nbt, @Nullable final String error) {
            this.fileName = fileName;
            this.fileSize = fileSize;
            this.region = region;
            this.nbt = nbt;
            this.error = error;
        }

        static FileRootNode forRegion(final String fileName, final RegionFile region) {
            return new FileRootNode(fileName, region.fileSize(), region, null, null);
        }

        static FileRootNode forNbt(final String fileName, final long size, final NbtFile nbt) {
            return new FileRootNode(fileName, size, null, nbt, null);
        }

        static FileRootNode forError(final String fileName, final long size, final String error) {
            return new FileRootNode(fileName, size, null, null, error);
        }

        @Override
        protected boolean mayHaveChildren() {
            return error != null || nbt != null || (region != null && !region.chunks().isEmpty());
        }

        @Override
        protected void loadChildren() {
            if (error != null) {
                add(new ErrorNode(error));
            } else if (region != null) {
                region.chunks().stream()
                        .sorted(Comparator.comparingInt(RegionFile.ChunkEntry::localX).thenComparingInt(RegionFile.ChunkEntry::localZ))
                        .forEach(entry -> add(new ChunkNode(region, entry)));
            } else if (nbt != null) {
                addRootTags(nbt.root().tag());
            }
        }

        /**
         * Current NBT root, including edits.
         */
        @Nullable NbtTag currentRoot() {
            return nbt == null ? null : rootFrom(nbt.root().tag());
        }

        @Override
        @NotNull String key() {
            return "root";
        }
    }

    /**
     * One chunk of a region file. Decompressed when expanded.
     */
    static final class ChunkNode extends ViewerNode {
        final RegionFile region;
        final RegionFile.ChunkEntry entry;
        @Nullable RegionFile.ChunkData data;
        @Nullable String error;
        /**
         * Something inside was edited: the chunk must be written on save.
         */
        boolean touched;

        ChunkNode(final RegionFile region, final RegionFile.ChunkEntry entry) {
            this.region = region;
            this.entry = entry;
        }

        @Override
        protected boolean mayHaveChildren() {
            return true;
        }

        @Override
        protected void loadChildren() {
            try {
                final RegionFile.ChunkData chunk = region.readChunk(entry);
                data = chunk;
                addRootTags(chunk.root().tag());
            } catch (final IOException | RuntimeException e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                add(new ErrorNode(error));
            }
        }

        /**
         * Loads the chunk if needed and returns its current root tag (with edits), or null on error.
         */
        @Nullable NbtTag rootTag() {
            getChildCount();
            return data == null ? null : rootFrom(data.root().tag());
        }

        @Override
        @NotNull String key() {
            return "c:" + entry.index();
        }
    }

    /**
     * A tag. {@code name} is null for list elements, which use {@code listIndex} instead.
     */
    static final class TagNode extends ViewerNode {
        /**
         * Position in the parent list when the node was created; use {@link #index()} for the current one.
         */
        final int listIndex;
        @Nullable String name;
        /**
         * The tag as loaded or last replaced. Once the children are loaded they hold the truth: see {@link #currentTag()}.
         */
        NbtTag tag;

        TagNode(@Nullable final String name, final int listIndex, final NbtTag tag) {
            this.name = name;
            this.listIndex = listIndex;
            this.tag = tag;
        }

        /**
         * Current position among the siblings (list elements move when others are added or removed).
         */
        int index() {
            return getParent() == null ? listIndex : getParent().getIndex(this);
        }

        boolean isCompound() {
            return tag instanceof NbtTag.CompoundTag;
        }

        boolean isList() {
            return tag instanceof NbtTag.ListTag;
        }

        /**
         * Number of entries, from the children if they were loaded (they may have been edited).
         */
        int size() {
            return areChildrenLoaded() ? getChildCount() : NbtTag.sizeOf(tag);
        }

        /**
         * The tag with every edit made in the subtree.
         */
        NbtTag currentTag() {
            if (!areChildrenLoaded()) return tag;
            if (tag instanceof NbtTag.CompoundTag) return new NbtTag.CompoundTag(childrenAsMap());
            if (tag instanceof final NbtTag.ListTag list) {
                final List<NbtTag> elements = new ArrayList<>(getChildCount());
                for (int i = 0; i < getChildCount(); i++) {
                    if (getChildAt(i) instanceof final TagNode child) elements.add(child.currentTag());
                }
                final NbtType type = elements.isEmpty() ? (list.size() == 0 ? list.elementType() : NbtType.END) : elements.get(0).type();
                return new NbtTag.ListTag(type, elements);
            }
            return tag;
        }

        /**
         * Element type of this list as it is now (END when empty).
         */
        @Nullable NbtType listElementType() {
            if (!(tag instanceof final NbtTag.ListTag list)) return null;
            if (!areChildrenLoaded()) return list.size() == 0 ? NbtType.END : list.elementType();
            return getChildCount() == 0 ? NbtType.END : ((TagNode) getChildAt(0)).tag.type();
        }

        /**
         * Replaces the value; children are rebuilt from it.
         */
        void setTag(final NbtTag newTag) {
            tag = newTag;
            resetChildren();
        }

        @Override
        protected boolean mayHaveChildren() {
            return tag instanceof final NbtTag.CompoundTag c && c.size() > 0
                    || tag instanceof final NbtTag.ListTag l && l.size() > 0;
        }

        @Override
        protected void loadChildren() {
            if (tag instanceof NbtTag.CompoundTag(final Map<String, NbtTag> value)) {
                for (final Map.Entry<String, NbtTag> e : value.entrySet()) {
                    add(new TagNode(e.getKey(), -1, e.getValue()));
                }
            } else if (tag instanceof final NbtTag.ListTag list) {
                final List<NbtTag> elements = list.value();
                for (int i = 0; i < elements.size(); i++) {
                    add(new TagNode(null, i, elements.get(i)));
                }
            }
        }

        @Override
        @NotNull String key() {
            return name != null ? "n:" + name : "i:" + index();
        }
    }

    /**
     * Displayed instead of content that could not be read.
     */
    static final class ErrorNode extends ViewerNode {
        final String message;

        ErrorNode(final String message) {
            this.message = message;
        }

        @Override
        protected boolean mayHaveChildren() {
            return false;
        }

        @Override
        protected void loadChildren() {
        }

        @Override
        @NotNull String key() {
            return "error";
        }
    }
}
