package moe.fidorial.mcaviewer.ide;

import moe.fidorial.mcaviewer.ide.ViewerNode.ChunkNode;
import moe.fidorial.mcaviewer.ide.ViewerNode.TagNode;
import moe.fidorial.mcaviewer.nbt.NbtTag;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JTree;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeNode;
import javax.swing.tree.TreePath;
import java.util.ArrayList;
import java.util.List;

/**
 * Edits of the NBT tree, each one undoable. The tree nodes are the document: saving serialises
 * them back ({@link TagNode#currentTag()}).
 * <p>
 * Edits remember the nodes they apply to by path (names and list indexes from the root), not by
 * reference: replacing a compound rebuilds its children, and an older edit inside it must still
 * find "the same" node when it is undone.
 */
final class TreeEditing {

    private final DefaultTreeModel model;
    private final JTree tree;
    private final Runnable onChange;
    private final List<Edit> edits = new ArrayList<>();
    private int position;
    private int savedPosition;
    TreeEditing(final DefaultTreeModel model, final JTree tree, final Runnable onChange) {
        this.model = model;
        this.tree = tree;
        this.onChange = onChange;
    }

    /**
     * The chunk containing {@code node} (or the node itself), if any.
     */
    static @Nullable ChunkNode chunkOf(@Nullable final TreeNode node) {
        for (TreeNode n = node; n != null; n = n.getParent()) {
            if (n instanceof final ChunkNode chunk) return chunk;
        }
        return null;
    }

    // ------------------------------------------------------------------------------------ state

    private static boolean touched(final TreeNode node) {
        final ChunkNode chunk = chunkOf(node);
        return chunk != null && chunk.touched;
    }

    static List<String> keysOf(@Nullable final TreeNode node) {
        final List<String> keys = new ArrayList<>();
        for (TreeNode n = node; n != null; n = n.getParent()) keys.add(0, ((ViewerNode) n).key());
        return keys;
    }

    private static List<String> child(final List<String> parent, final String key) {
        final List<String> keys = new ArrayList<>(parent);
        keys.add(key);
        return keys;
    }

    static TreePath pathOf(final TreeNode node) {
        final List<Object> path = new ArrayList<>();
        for (TreeNode n = node; n != null; n = n.getParent()) path.add(0, n);
        return new TreePath(path.toArray());
    }

    boolean isModified() {
        return position != savedPosition;
    }

    boolean canUndo() {
        return position > 0;
    }

    boolean canRedo() {
        return position < edits.size();
    }

    /**
     * Forgets every edit (after a save or a reload: the tree is rebuilt from disk).
     */
    void reset() {
        edits.clear();
        position = 0;
        savedPosition = 0;
    }

    // ------------------------------------------------------------------------------------ edits

    /**
     * The tree holds changes that are not on disk, but no edits to undo (restored after the tab was closed).
     */
    void markUnsavedWithoutHistory() {
        reset();
        savedPosition = -1;
    }

    void undo() {
        if (!canUndo()) return;
        edits.get(--position).undo().run();
        onChange.run();
    }

    void redo() {
        if (!canRedo()) return;
        edits.get(position++).redo().run();
        onChange.run();
    }

    private void perform(final Runnable redo, final Runnable undo) {
        redo.run();
        while (edits.size() > position) edits.remove(edits.size() - 1);
        if (savedPosition > position) savedPosition = -1; // the saved state can no longer be reached
        edits.add(new Edit(undo, redo));
        position++;
        onChange.run();
    }

    /**
     * Changes the value of a tag, and its name when {@code newName} differs. Children are rebuilt from the value.
     */
    void replace(@NotNull final TagNode node, @Nullable final String newName, @NotNull final NbtTag newTag) {
        final List<String> parent = keysOf(node.getParent());
        final String oldName = node.name;
        final NbtTag oldTag = node.currentTag();
        final boolean wasEdited = node.edited;
        final boolean wasTouched = touched(node);
        final List<String> before = child(parent, node.key());
        node.name = newName;
        final List<String> after = child(parent, node.key());
        node.name = oldName;
        perform(() -> setNode(after, before, newName, newTag, true, true),
                () -> setNode(before, after, oldName, oldTag, wasEdited, wasTouched));
    }

    private void setNode(final List<String> resultPath, final List<String> currentPath, @Nullable final String name, final NbtTag tag,
                         final boolean edited, final boolean touched) {
        if (!(resolve(currentPath) instanceof final TagNode node)) return;
        node.name = name;
        node.setTag(tag);
        node.edited = edited;
        setTouched(node, touched);
        model.nodeStructureChanged(node);
        refreshAncestors(node);
        select(resolve(resultPath));
    }

    void rename(@NotNull final TagNode node, @NotNull final String newName) {
        replace(node, newName, node.currentTag());
    }

    /**
     * Adds a new tag at {@code index} of a compound or list.
     */
    void insert(@NotNull final ViewerNode parent, final int index, @Nullable final String name, @NotNull final NbtTag tag) {
        final List<String> parentPath = keysOf(parent);
        final int at = Math.min(index, parent.getChildCount());
        final boolean wasTouched = touched(parent);
        perform(() -> insertAt(parentPath, at, name, tag, true, true),
                () -> removeAt(parentPath, at, wasTouched));
    }

    /**
     * Removes a tag, or a whole chunk from a region.
     */
    void delete(@NotNull final ViewerNode node) {
        final ViewerNode parent = (ViewerNode) node.getParent();
        if (parent == null) return;
        final List<String> parentPath = keysOf(parent);
        final int index = parent.getIndex(node);
        final boolean wasTouched = touched(parent);
        if (node instanceof final ChunkNode chunk) {
            // chunks only live under the root, which edits never rebuild: the node itself can be kept
            perform(() -> {
                model.removeNodeFromParent(chunk);
                refreshAncestors(parent);
                selectChildNear(parent, index);
            }, () -> {
                model.insertNodeInto(chunk, parent, index);
                refreshAncestors(parent);
                select(chunk);
            });
            return;
        }
        final TagNode tagNode = (TagNode) node;
        final String name = tagNode.name;
        final NbtTag tag = tagNode.currentTag();
        final boolean wasEdited = tagNode.edited;
        perform(() -> removeAt(parentPath, index, true),
                () -> insertAt(parentPath, index, name, tag, wasEdited, wasTouched));
    }

    // ------------------------------------------------------------------------------------ helpers

    void move(@NotNull final TagNode node, final int delta) {
        final ViewerNode parent = (ViewerNode) node.getParent();
        if (parent == null) return;
        final List<String> parentPath = keysOf(parent);
        final int from = parent.getIndex(node);
        final int to = from + delta;
        if (to < 0 || to >= parent.getChildCount()) return;
        final boolean wasTouched = touched(parent);
        perform(() -> moveChild(parentPath, from, to, true), () -> moveChild(parentPath, to, from, wasTouched));
    }

    private void insertAt(final List<String> parentPath, final int index, @Nullable final String name, final NbtTag tag, final boolean edited, final boolean touched) {
        if (!(resolve(parentPath) instanceof final ViewerNode parent)) return;
        final TagNode child = new TagNode(name, index, tag);
        child.edited = edited;
        model.insertNodeInto(child, parent, Math.min(index, parent.getChildCount()));
        setTouched(parent, touched);
        refreshAncestors(parent);
        refreshChildren(parent);
        tree.expandPath(pathOf(parent));
        select(child);
    }

    private void removeAt(final List<String> parentPath, final int index, final boolean touched) {
        if (!(resolve(parentPath) instanceof final ViewerNode parent) || index >= parent.getChildCount()) return;
        model.removeNodeFromParent((ViewerNode) parent.getChildAt(index));
        setTouched(parent, touched);
        refreshAncestors(parent);
        refreshChildren(parent);
        selectChildNear(parent, index);
    }

    private void moveChild(final List<String> parentPath, final int from, final int to, final boolean touched) {
        if (!(resolve(parentPath) instanceof final ViewerNode parent)) return;
        final ViewerNode node = (ViewerNode) parent.getChildAt(from);
        model.removeNodeFromParent(node);
        model.insertNodeInto(node, parent, to);
        setTouched(parent, touched);
        refreshAncestors(parent);
        refreshChildren(parent);
        select(node);
    }

    private void setTouched(final TreeNode node, final boolean touched) {
        final ChunkNode chunk = chunkOf(node);
        if (chunk != null && chunk.touched != touched) {
            chunk.touched = touched;
            model.nodeChanged(chunk);
        }
    }

    private void refreshAncestors(final TreeNode node) {
        for (TreeNode n = node; n != null; n = n.getParent()) {
            model.nodeChanged(n);
        }
    }

    /**
     * List elements show their index: repaint them all after an insertion, removal or move.
     */
    private void refreshChildren(final ViewerNode parent) {
        final int count = parent.getChildCount();
        if (count == 0) return;
        final int[] indexes = new int[count];
        for (int i = 0; i < count; i++) indexes[i] = i;
        model.nodesChanged(parent, indexes);
    }

    private @Nullable ViewerNode resolve(final List<String> keys) {
        final Object root = model.getRoot();
        if (!(root instanceof ViewerNode current) || keys.isEmpty() || !keys.get(0).equals(current.key())) return null;
        for (int i = 1; i < keys.size(); i++) {
            ViewerNode next = null;
            for (int c = 0; c < current.getChildCount(); c++) {
                final ViewerNode candidate = (ViewerNode) current.getChildAt(c);
                if (candidate.key().equals(keys.get(i))) {
                    next = candidate;
                    break;
                }
            }
            if (next == null) return null;
            current = next;
        }
        return current;
    }

    private void selectChildNear(final ViewerNode parent, final int index) {
        final int count = parent.getChildCount();
        select(count == 0 ? parent : parent.getChildAt(Math.min(index, count - 1)));
    }

    private void select(@Nullable final TreeNode node) {
        if (node == null) return;
        final TreePath path = pathOf(node);
        tree.setSelectionPath(path);
        tree.scrollPathToVisible(path);
    }

    private record Edit(Runnable undo, Runnable redo) {
    }
}
