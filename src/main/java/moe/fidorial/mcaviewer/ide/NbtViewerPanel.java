package moe.fidorial.mcaviewer.ide;

import com.intellij.icons.AllIcons;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonShortcuts;
import com.intellij.openapi.actionSystem.CustomShortcutSet;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.actionSystem.ShortcutSet;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.EditorSettings;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.keymap.KeymapUtil;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.InputValidatorEx;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.ThrowableComputable;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.openapi.wm.IdeFocusManager;
import com.intellij.ui.ColoredTreeCellRenderer;
import com.intellij.ui.DoubleClickListener;
import com.intellij.ui.JBColor;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.PopupHandler;
import com.intellij.ui.ScrollPaneFactory;
import com.intellij.ui.TreeSpeedSearch;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.speedSearch.SpeedSearchUtil;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.DocumentUtil;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import moe.fidorial.mcaviewer.ide.ViewerNode.ChunkNode;
import moe.fidorial.mcaviewer.ide.ViewerNode.FileRootNode;
import moe.fidorial.mcaviewer.ide.ViewerNode.TagNode;
import moe.fidorial.mcaviewer.io.SafeFileWriter;
import moe.fidorial.mcaviewer.io.WorldLock;
import moe.fidorial.mcaviewer.nbt.NamedTag;
import moe.fidorial.mcaviewer.nbt.NbtFile;
import moe.fidorial.mcaviewer.nbt.NbtTag;
import moe.fidorial.mcaviewer.nbt.NbtType;
import moe.fidorial.mcaviewer.nbt.NbtWriter;
import moe.fidorial.mcaviewer.nbt.Snbt;
import moe.fidorial.mcaviewer.region.RegionFile;
import moe.fidorial.mcaviewer.region.RegionSource;
import moe.fidorial.mcaviewer.region.RegionWriter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import javax.swing.JPanel;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.Timer;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreeNode;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.BorderLayout;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Toolbar + lazy, editable NBT tree + details pane.
 */
final class NbtViewerPanel extends JPanel {

    private static final int EXPAND_ALL_LIMIT = 5_000;
    private static final String NOTIFICATION_GROUP = "MCA Viewer";
    private static final JBColor MODIFIED_COLOR = new JBColor(0x0032A0, 0x6897BB);
    private static final JBColor WARNING_COLOR = new JBColor(0xB05E00, 0xE0A458);
    private static final Key<Unsaved> UNSAVED = Key.create("moe.fidorial.mcaviewer.unsaved");
    private final Project project;
    private final VirtualFile file;
    private final boolean regionFile;
    private final Consumer<Boolean> modifiedListener;
    private final DefaultTreeModel model = new DefaultTreeModel(null);
    private final Tree tree = new Tree(model);
    private final JBLabel status = new JBLabel();
    private final JBLabel modifiedLabel = new JBLabel();
    private final Document detailsDocument;
    private final Editor detailsEditor;
    private final Timer reloadTimer;
    private final TreeEditing editing;
    private boolean disposed;
    private int loadGeneration;
    private boolean editable;
    private boolean backupDone;
    private boolean changedOnDisk;
    private boolean lastModified;
    private @Nullable FileStamp loadedStamp;
    NbtViewerPanel(@NotNull final Project project, @NotNull final VirtualFile file, @NotNull final Disposable parent,
                   @NotNull final Consumer<Boolean> modifiedListener) {
        super(new BorderLayout());
        this.project = project;
        this.file = file;
        this.modifiedListener = modifiedListener;
        final String extension = StringUtil.notNullize(file.getExtension()).toLowerCase(Locale.ROOT);
        this.regionFile = file.getFileType() == RegionFileType.INSTANCE || extension.equals("mca") || extension.equals("mcr");
        this.editing = new TreeEditing(model, tree, this::afterEdit);

        // ---- tree
        tree.setRootVisible(true);
        tree.setShowsRootHandles(true);
        tree.setCellRenderer(new Renderer());
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.getEmptyText().setText(McaViewerBundle.message("editor.loading"));
        tree.addTreeSelectionListener(e -> updateDetails());
        tree.addTreeExpansionListener(new TreeExpansionListener() {
            @Override
            public void treeExpanded(final TreeExpansionEvent event) {
                final Object node = event.getPath().getLastPathComponent();
                if (node instanceof final ChunkNode chunk) {
                    model.nodeChanged(chunk); // label now shows size / error
                    if (event.getPath().equals(tree.getSelectionPath())) updateDetails();
                }
            }

            @Override
            public void treeCollapsed(final TreeExpansionEvent event) {
            }
        });
        TreeSpeedSearch.installOn(tree, false, path -> NodePresentation.of(path.getLastPathComponent()).plainText());
        new DoubleClickListener() {
            @Override
            protected boolean onDoubleClick(@NotNull final MouseEvent event) {
                final TreePath path = tree.getPathForLocation(event.getX(), event.getY());
                if (path != null && path.getLastPathComponent() instanceof final TagNode node && node.isLeaf() && canEdit(node)) {
                    editValue(node);
                    return true;
                }
                return false;
            }
        }.installOn(tree);

        // ---- details pane
        final EditorFactory editorFactory = EditorFactory.getInstance();
        detailsDocument = editorFactory.createDocument("");
        detailsEditor = editorFactory.createViewer(detailsDocument, project);
        final EditorSettings settings = detailsEditor.getSettings();
        settings.setLineNumbersShown(false);
        settings.setFoldingOutlineShown(false);
        settings.setLineMarkerAreaShown(false);
        settings.setIndentGuidesShown(false);
        settings.setGutterIconsShown(false);
        settings.setRightMarginShown(false);
        settings.setCaretRowShown(false);
        settings.setAdditionalLinesCount(0);
        settings.setAdditionalColumnsCount(0);
        settings.setUseSoftWraps(true);
        Disposer.register(parent, () -> editorFactory.releaseEditor(detailsEditor));

        // ---- actions: file
        final AnAction save = action("action.save.text", "action.save.description", AllIcons.Actions.MenuSaveall,
                node -> editable && editing.isModified(), node -> save());
        final AnAction reload = action("action.reload.text", "action.reload.description", AllIcons.Actions.Refresh,
                node -> true, node -> reloadFromDisk(true));
        // ---- actions: editing
        final AnAction add = action("action.add.text", "action.add.description", AllIcons.General.Add,
                node -> editable && insertionTarget(node, false) != null, node -> addTag(null));
        final AnAction paste = action("action.paste.text", "action.paste.description", null,
                node -> editable && insertionTarget(node, false) != null && clipboardText() != null, node -> addTag(clipboardText()));
        final AnAction edit = action("action.edit.text", "action.edit.description", AllIcons.Actions.Edit,
                node -> node instanceof final TagNode t && canEdit(t), node -> editValue((TagNode) node));
        final AnAction editSnbt = action("action.editSnbt.text", "action.editSnbt.description", null,
                node -> node instanceof final TagNode t && canEdit(t), node -> editSnbt((TagNode) node));
        final AnAction rename = action("action.rename.text", null, null,
                node -> node instanceof final TagNode t && canEdit(t) && isNamed(t), node -> rename((TagNode) node));
        final AnAction delete = action("action.delete.text", "action.delete.description", AllIcons.General.Remove,
                node -> editable && (node instanceof final TagNode t && canEdit(t) || node instanceof ChunkNode),
                node -> editing.delete((ViewerNode) node));
        final AnAction moveUp = action("action.moveUp.text", null, AllIcons.Actions.MoveUp,
                node -> node instanceof final TagNode t && canEdit(t) && t.index() > 0, node -> editing.move((TagNode) node, -1));
        final AnAction moveDown = action("action.moveDown.text", null, AllIcons.Actions.MoveDown,
                node -> node instanceof final TagNode t && canEdit(t) && t.getParent() != null && t.index() < t.getParent().getChildCount() - 1,
                node -> editing.move((TagNode) node, 1));
        final AnAction undo = action("action.undo.text", null, AllIcons.Actions.Undo,
                node -> editable && editing.canUndo(), node -> editing.undo());
        final AnAction redo = action("action.redo.text", null, AllIcons.Actions.Redo,
                node -> editable && editing.canRedo(), node -> editing.redo());
        // ---- actions: view and clipboard
        final AnAction expandAll = action("action.expandAll.text", "action.expandAll.description", AllIcons.Actions.Expandall,
                node -> model.getRoot() != null, node -> expandAll());
        final AnAction collapseAll = action("action.collapseAll.text", null, AllIcons.Actions.Collapseall,
                node -> model.getRoot() != null, node -> collapseAll());
        final AnAction copySnbt = copyAction("action.copySnbt.text", "action.copySnbt.description", AllIcons.Actions.Copy,
                NbtViewerPanel::canProvideTag, node -> {
                    final NbtTag tag = tagOf(node);
                    return tag == null ? null : Snbt.compact(tag);
                });
        final AnAction copyPretty = copyAction("action.copyPrettySnbt.text", null, null,
                NbtViewerPanel::canProvideTag, node -> {
                    final NbtTag tag = tagOf(node);
                    return tag == null ? null : Snbt.pretty(tag, Integer.MAX_VALUE);
                });
        final AnAction copyValue = copyAction("action.copyValue.text", null, null,
                node -> node instanceof TagNode, node -> node instanceof final TagNode t ? NodePresentation.scalarValue(t.currentTag()) : null);
        final AnAction copyName = copyAction("action.copyName.text", null, null,
                node -> node instanceof TagNode, node -> node instanceof final TagNode t ? (t.name != null ? t.name : Integer.toString(t.index())) : null);
        final AnAction copyPath = copyAction("action.copyPath.text", "action.copyPath.description", null,
                node -> node instanceof TagNode, node -> node instanceof final TagNode t ? NodeDetails.pathOf(t) : null);

        // ---- shortcuts (tree only, so typing in the details pane behaves normally; save works everywhere)
        save.registerCustomShortcutSet(keymapShortcuts("SaveAll", KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK)), this);
        copySnbt.registerCustomShortcutSet(CommonShortcuts.getCopy(), tree);
        paste.registerCustomShortcutSet(CommonShortcuts.getPaste(), tree);
        delete.registerCustomShortcutSet(CommonShortcuts.getDelete(), tree);
        rename.registerCustomShortcutSet(CommonShortcuts.getRename(), tree);
        edit.registerCustomShortcutSet(new CustomShortcutSet(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0)), tree);
        add.registerCustomShortcutSet(new CustomShortcutSet(merge(CommonShortcuts.getNew(), CommonShortcuts.getInsert())), tree);
        moveUp.registerCustomShortcutSet(new CustomShortcutSet(KeyStroke.getKeyStroke(KeyEvent.VK_UP, InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK)), tree);
        moveDown.registerCustomShortcutSet(new CustomShortcutSet(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK)), tree);
        undo.registerCustomShortcutSet(keymapShortcuts(IdeActions.ACTION_UNDO, KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK)), tree);
        redo.registerCustomShortcutSet(keymapShortcuts(IdeActions.ACTION_REDO,
                KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK)), tree);

        final DefaultActionGroup toolbarGroup = new DefaultActionGroup();
        toolbarGroup.add(save);
        toolbarGroup.add(reload);
        toolbarGroup.addSeparator();
        toolbarGroup.add(add);
        toolbarGroup.add(edit);
        toolbarGroup.add(delete);
        toolbarGroup.addSeparator();
        toolbarGroup.add(undo);
        toolbarGroup.add(redo);
        toolbarGroup.addSeparator();
        toolbarGroup.add(expandAll);
        toolbarGroup.add(collapseAll);
        toolbarGroup.addSeparator();
        toolbarGroup.add(copySnbt);
        final ActionToolbar toolbar = ActionManager.getInstance().createActionToolbar("McaViewerToolbar", toolbarGroup, true);
        toolbar.setTargetComponent(tree);

        final DefaultActionGroup popupGroup = new DefaultActionGroup();
        popupGroup.add(edit);
        popupGroup.add(editSnbt);
        popupGroup.add(rename);
        popupGroup.add(add);
        popupGroup.add(paste);
        popupGroup.add(delete);
        popupGroup.add(moveUp);
        popupGroup.add(moveDown);
        popupGroup.addSeparator();
        popupGroup.add(copySnbt);
        popupGroup.add(copyPretty);
        popupGroup.add(copyValue);
        popupGroup.add(copyName);
        popupGroup.add(copyPath);
        popupGroup.addSeparator();
        popupGroup.add(expandAll);
        popupGroup.add(collapseAll);
        PopupHandler.installPopupMenu(tree, popupGroup, "McaViewerPopup");

        // ---- layout
        status.setForeground(UIUtil.getContextHelpForeground());
        status.setBorder(JBUI.Borders.emptyRight(10));
        modifiedLabel.setBorder(JBUI.Borders.emptyRight(12));
        final JPanel right = new JPanel(new BorderLayout());
        right.add(modifiedLabel, BorderLayout.WEST);
        right.add(status, BorderLayout.EAST);
        final JPanel header = new JPanel(new BorderLayout());
        header.add(toolbar.getComponent(), BorderLayout.WEST);
        header.add(right, BorderLayout.EAST);
        header.setBorder(JBUI.Borders.customLine(JBColor.border(), 0, 0, 1, 0));

        final JBSplitter splitter = new JBSplitter(false, "McaViewer.Splitter", 0.5f);
        splitter.setFirstComponent(ScrollPaneFactory.createScrollPane(tree, true));
        splitter.setSecondComponent(detailsEditor.getComponent());
        add(header, BorderLayout.NORTH);
        add(splitter, BorderLayout.CENTER);

        // ---- follow changes on disk (Minecraft saves regions while the game runs)
        reloadTimer = new Timer(500, e -> reloadFromDisk(false));
        reloadTimer.setRepeats(false);
        project.getMessageBus().connect(parent).subscribe(VirtualFileManager.VFS_CHANGES, new BulkFileListener() {
            @Override
            public void after(@NotNull final List<? extends VFileEvent> events) {
                for (final VFileEvent event : events) {
                    if (affectsThisFile(event)) {
                        reloadTimer.restart();
                        return;
                    }
                }
            }
        });
        Disposer.register(parent, () -> {
            disposed = true;
            reloadTimer.stop();
            if (editing.isModified() && model.getRoot() instanceof final FileRootNode root) {
                keepUnsavedChanges(root);
            }
        });

        final Unsaved unsaved = file.getUserData(UNSAVED);
        if (unsaved != null) {
            backupDone = unsaved.backupDone();
            apply(new Loaded(unsaved.root(), unsaved.stamp()), true);
            file.putUserData(UNSAVED, null); // only once restored: a failure must not lose the edits
        } else {
            reload();
        }
    }

    private static @Nullable FileStamp stampOf(final Path path) {
        try {
            return new FileStamp(Files.getLastModifiedTime(path).toMillis(), Files.size(path));
        } catch (final IOException e) {
            return null;
        }
    }

    private static List<String> keysOf(final TreePath path) {
        final List<String> keys = new ArrayList<>();
        for (final Object component : path.getPath()) keys.add(((ViewerNode) component).key());
        return keys;
    }

    private static @Nullable TreePath findPath(final ViewerNode root, final List<String> keys) {
        if (keys.isEmpty() || !keys.get(0).equals(root.key())) return null;
        TreePath path = new TreePath(root);
        ViewerNode current = root;
        for (int i = 1; i < keys.size(); i++) {
            ViewerNode next = null;
            for (int c = 0; c < current.getChildCount(); c++) {
                final ViewerNode child = (ViewerNode) current.getChildAt(c);
                if (child.key().equals(keys.get(i))) {
                    next = child;
                    break;
                }
            }
            if (next == null) return null;
            path = path.pathByAddingChild(next);
            current = next;
        }
        return path;
    }

    /**
     * Edited chunks with their new content, and chunks removed from the tree.
     */
    private static Map<Integer, RegionWriter.ChunkChange> regionChanges(final FileRootNode root) {
        final Map<Integer, RegionWriter.ChunkChange> changes = new HashMap<>();
        final Set<Integer> present = new HashSet<>();
        for (int i = 0; i < root.getChildCount(); i++) {
            if (!(root.getChildAt(i) instanceof final ChunkNode chunk)) continue;
            present.add(chunk.entry.index());
            if (chunk.touched && chunk.data != null) {
                final NamedTag named = new NamedTag(chunk.data.root().name(), Objects.requireNonNull(chunk.rootTag()));
                changes.put(chunk.entry.index(), new RegionWriter.ChunkChange(named, chunk.data.compressionId()));
            }
        }
        for (final RegionFile.ChunkEntry entry : Objects.requireNonNull(root.region).chunks()) {
            if (!present.contains(entry.index())) changes.put(entry.index(), RegionWriter.ChunkChange.delete());
        }
        return changes;
    }

    /**
     * A tag inside a compound (as opposed to a list element or a non-compound root).
     */
    private static boolean isNamed(final TagNode node) {
        return node.name != null && isCompoundContainer((ViewerNode) node.getParent());
    }

    private static boolean isCompoundContainer(@Nullable final ViewerNode node) {
        if (node instanceof final TagNode t) return t.isCompound();
        if (node instanceof final ChunkNode c)
            return c.data != null && c.data.root().tag() instanceof NbtTag.CompoundTag;
        if (node instanceof final FileRootNode r)
            return r.nbt != null && r.nbt.root().tag() instanceof NbtTag.CompoundTag;
        return false;
    }

    private static boolean isContainer(@Nullable final ViewerNode node) {
        return isCompoundContainer(node) || node instanceof final TagNode t && t.isList();
    }

    // ------------------------------------------------------------------------------------------ loading

    private static Set<String> siblingNames(final TagNode node) {
        if (!(node.getParent() instanceof final ViewerNode parent)) return Set.of();
        final Set<String> names = parent.childNames();
        names.remove(node.name);
        return names;
    }

    private static String label(final TagNode node) {
        return node.name != null && !node.name.isEmpty() ? node.name : "[" + node.index() + "]";
    }

    private static @Nullable String clipboardText() {
        final String text = CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor);
        return text == null || text.isBlank() ? null : text;
    }

    private static String statusText(final FileRootNode root) {
        final String size = StringUtil.formatFileSize(root.fileSize);
        if (root.region != null) {
            final RegionFile r = root.region;
            final int chunks = root.areChildrenLoaded() ? root.getChildCount() : r.chunks().size();
            return r.hasWorldPosition()
                    ? McaViewerBundle.message("status.region", chunks, r.regionX(), r.regionZ(), size)
                    : McaViewerBundle.message("status.region.noPosition", chunks, size);
        }
        if (root.nbt != null) {
            return McaViewerBundle.message("status.nbt", root.nbt.compression().displayName, size);
        }
        return McaViewerBundle.message("status.error");
    }

    private static @Nullable NbtTag tagOf(@Nullable final Object node) {
        if (node instanceof final TagNode t) return t.currentTag();
        if (node instanceof final ChunkNode c) return c.rootTag();
        if (node instanceof final FileRootNode r) return r.currentRoot();
        return null;
    }

    private static boolean canProvideTag(@Nullable final Object node) {
        return node instanceof TagNode || node instanceof ChunkNode || node instanceof final FileRootNode r && r.nbt != null;
    }

    private static ShortcutSet keymapShortcuts(final String actionId, final KeyStroke fallback) {
        final AnAction action = ActionManager.getInstance().getAction(actionId);
        final ShortcutSet set = action == null ? null : action.getShortcutSet();
        return set != null && set.getShortcuts().length > 0 ? set : new CustomShortcutSet(fallback);
    }

    private static com.intellij.openapi.actionSystem.Shortcut[] merge(final ShortcutSet a, final ShortcutSet b) {
        final List<com.intellij.openapi.actionSystem.Shortcut> all = new ArrayList<>(List.of(a.getShortcuts()));
        all.addAll(List.of(b.getShortcuts()));
        return all.toArray(new com.intellij.openapi.actionSystem.Shortcut[0]);
    }

    // ------------------------------------------------------------------------------------------ saving

    @NotNull JTree getTree() {
        return tree;
    }

    boolean isModified() {
        return editing.isModified();
    }

    private boolean affectsThisFile(final VFileEvent event) {
        final VirtualFile changed = event.getFile();
        if (changed == null) return false;
        if (changed.equals(file)) return event instanceof VFileContentChangeEvent;
        // an oversized chunk of this region was rewritten
        return regionFile && "mcc".equalsIgnoreCase(changed.getExtension())
                && file.getParent() != null && file.getParent().equals(changed.getParent());
    }

    // ------------------------------------------------------------------------------------------ editing

    private void reloadFromDisk(final boolean byUser) {
        if (editing.isModified()) {
            if (!byUser) {
                // never throw edits away on our own: tell the user instead
                changedOnDisk = true;
                updateStatus();
                return;
            }
            final int answer = Messages.showYesNoDialog(project, McaViewerBundle.message("reload.discard", file.getName()),
                    McaViewerBundle.message("action.reload.text"), Messages.getWarningIcon());
            if (answer != Messages.YES) return;
        }
        reload();
    }

    private void reload() {
        final int generation = ++loadGeneration;
        status.setText(McaViewerBundle.message("editor.loading"));
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            final Loaded loaded = load();
            ApplicationManager.getApplication().invokeLater(() -> {
                if (!disposed && generation == loadGeneration) {
                    apply(loaded, false);
                }
            }, ModalityState.defaultModalityState());
        });
    }

    private Loaded load() {
        final String name = file.getName();
        final long size = file.getLength();
        FileStamp stamp = null;
        try {
            if (file.isInLocalFileSystem()) stamp = stampOf(file.toNioPath());
            if (regionFile) {
                final RegionSource source = file.isInLocalFileSystem()
                        ? RegionSource.of(file.toNioPath())
                        : RegionSource.of(file.contentsToByteArray(), this::readSibling);
                return new Loaded(FileRootNode.forRegion(name, RegionFile.open(source, name)), stamp);
            }
            final byte[] content = file.isInLocalFileSystem() ? Files.readAllBytes(file.toNioPath()) : file.contentsToByteArray();
            return new Loaded(FileRootNode.forNbt(name, content.length, NbtFile.parse(content)), stamp);
        } catch (final IOException | RuntimeException e) {
            final String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return new Loaded(FileRootNode.forError(name, size, message), stamp);
        }
    }

    private byte @Nullable [] readSibling(final String name) throws IOException {
        final VirtualFile parent = file.getParent();
        final VirtualFile sibling = parent == null ? null : parent.findChild(name);
        return sibling == null ? null : sibling.contentsToByteArray();
    }

    private void apply(final Loaded loaded, final boolean restoredUnsaved) {
        final FileRootNode root = loaded.root();
        final Object oldRoot = model.getRoot();
        final List<List<String>> expanded = new ArrayList<>();
        List<String> selected = null;
        if (oldRoot != null) {
            final Enumeration<TreePath> paths = tree.getExpandedDescendants(new TreePath(oldRoot));
            if (paths != null) {
                while (paths.hasMoreElements()) expanded.add(keysOf(paths.nextElement()));
            }
            final TreePath selection = tree.getSelectionPath();
            if (selection != null) selected = keysOf(selection);
        }

        model.setRoot(root);
        loadedStamp = loaded.stamp();
        changedOnDisk = false;
        // backups are only viewed: saving one could also rewrite the live .mcc files next to it
        editable = file.isInLocalFileSystem() && file.isWritable() && !NbtFileTypeDetector.isBackup(file)
                && root.error == null && (root.region != null || root.nbt != null);
        editing.reset();
        if (restoredUnsaved) editing.markUnsavedWithoutHistory();

        if (expanded.isEmpty()) {
            tree.expandPath(new TreePath(root));
        } else {
            expanded.sort(Comparator.comparingInt(List::size));
            for (final List<String> keys : expanded) {
                final TreePath path = findPath(root, keys);
                if (path != null) tree.expandPath(path);
            }
        }
        final TreePath toSelect = selected == null ? null : findPath(root, selected);
        tree.setSelectionPath(toSelect != null ? toSelect : new TreePath(root));
        if (toSelect != null) tree.scrollPathToVisible(toSelect);

        updateStatus();
        updateDetails();
        notifyModified();
    }

    private void save() {
        if (!editable || !editing.isModified() || !(model.getRoot() instanceof final FileRootNode root)) return;
        final Path path = file.toNioPath();
        final String title = McaViewerBundle.message("save.title");

        final Path lock = WorldLock.findHeldLock(path);
        if (lock != null) {
            Messages.showErrorDialog(project, McaViewerBundle.message("save.locked", lock.getParent().getFileName()), title);
            return;
        }
        if (loadedStamp != null && !loadedStamp.equals(stampOf(path))) {
            final int answer = Messages.showYesNoDialog(project, McaViewerBundle.message("save.diskChanged", file.getName()), title,
                    Messages.getWarningIcon());
            if (answer != Messages.YES) return;
        }

        final boolean backup = !backupDone;
        try {
            if (root.region != null) {
                final Map<Integer, RegionWriter.ChunkChange> changes = regionChanges(root);
                final long now = System.currentTimeMillis() / 1000;
                ProgressManager.getInstance().runProcessWithProgressSynchronously(
                        (ThrowableComputable<RegionWriter.Result, IOException>) () -> RegionWriter.write(path, changes, now, backup),
                        McaViewerBundle.message("save.progress", file.getName()), false, project);
            } else if (root.nbt != null) {
                final NamedTag named = new NamedTag(root.nbt.root().name(), Objects.requireNonNull(root.currentRoot()));
                SafeFileWriter.write(path, NbtWriter.toBytes(named, root.nbt.compression()), backup);
            }
        } catch (final IOException | RuntimeException e) {
            Messages.showErrorDialog(project, McaViewerBundle.message("save.failed", file.getName(),
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), title);
            return;
        }
        backupDone = true;
        editing.reset();
        notifyModified();
        final VirtualFile dir = file.getParent();
        VfsUtil.markDirtyAndRefresh(true, false, true, dir != null ? dir : file); // .bak / .mcc files
        reload();
    }

    /**
     * The tab is closing with unsaved edits: keep them on the file and tell the user how to get them back.
     */
    private void keepUnsavedChanges(final FileRootNode root) {
        file.putUserData(UNSAVED, new Unsaved(root, loadedStamp, backupDone));
        if (project.isDisposed()) return;
        NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATION_GROUP)
                .createNotification(McaViewerBundle.message("notification.unsaved.title"),
                        McaViewerBundle.message("notification.unsaved.content", file.getName()), NotificationType.WARNING)
                .addAction(NotificationAction.createSimpleExpiring(McaViewerBundle.message("notification.unsaved.reopen"),
                        () -> FileEditorManager.getInstance(project).openFile(file, true)))
                .notify(project);
    }

    private void afterEdit() {
        updateStatus();
        updateDetails();
        notifyModified();
    }

    private void notifyModified() {
        final boolean modified = editing.isModified();
        if (modified != lastModified) {
            lastModified = modified;
            modifiedListener.accept(modified);
        }
        updateStatus();
    }

    private boolean canEdit(final TagNode node) {
        if (!editable) return false;
        final ChunkNode chunk = TreeEditing.chunkOf(node);
        return chunk == null || chunk.data != null;
    }

    /**
     * Where a new tag goes: inside the selected compound / list, or after the selected tag.
     */
    private @Nullable Target insertionTarget(@Nullable final Object node, final boolean loadChunk) {
        if (node instanceof final ChunkNode chunk) {
            if (chunk.error != null) return null;
            if (!loadChunk && chunk.data == null) return new Target(chunk, 0); // decided once loaded
            chunk.getChildCount();
        }
        if (node instanceof final ViewerNode container && isContainer(container)) {
            return new Target(container, container.getChildCount());
        }
        if (node instanceof final TagNode tag && canEdit(tag) && tag.getParent() instanceof final ViewerNode parent && isContainer(parent)) {
            return new Target(parent, parent.getIndex(tag) + 1);
        }
        return null;
    }

    private void addTag(@Nullable final String snbt) {
        final Target target = insertionTarget(selectedNode(), true);
        if (target == null) return;
        final ViewerNode container = target.container();
        final boolean named = isCompoundContainer(container);
        final NbtType listType = container instanceof final TagNode t ? t.listElementType() : null;
        final NbtType required = listType == null || listType == NbtType.END ? null : listType;
        final Set<String> taken = named ? container.childNames() : Set.of();
        final NbtType type = required != null ? required
                : selectedNode() instanceof final TagNode selected && !selected.isCompound() && !selected.isList() ? selected.tag.type()
                : NbtType.STRING;
        final TagDialog dialog = snbt != null
                ? new TagDialog(project, McaViewerBundle.message("dialog.paste.title"), TagDialog.Mode.SNBT,
                named ? "" : null, taken, NbtType.COMPOUND, required, snbt)
                : new TagDialog(project, McaViewerBundle.message("dialog.add.title"), TagDialog.Mode.ADD,
                named ? "" : null, taken, type, required, TagDialog.defaultValue(type));
        if (dialog.showAndGet() && dialog.getResult() != null) {
            editing.insert(container, target.index(), dialog.getResult().name(), dialog.getResult().tag());
        }
        focusTree();
    }

    private void editValue(final TagNode node) {
        if (node.isCompound() || node.isList()) {
            editSnbt(node);
            return;
        }
        final NbtTag current = node.currentTag();
        final TagDialog dialog = new TagDialog(project, McaViewerBundle.message("dialog.edit.title", label(node)), TagDialog.Mode.VALUE,
                isNamed(node) ? node.name : null, siblingNames(node), current.type(), null, TagDialog.formatForEdit(current));
        applyDialog(node, dialog, current);
    }

    private void editSnbt(final TagNode node) {
        final NbtTag current = node.currentTag();
        NbtType required = null;
        if (node.getParent() instanceof final TagNode list && list.isList() && list.getChildCount() > 1) {
            required = list.listElementType();
        }
        final TagDialog dialog = new TagDialog(project, McaViewerBundle.message("dialog.editSnbt.title", label(node)), TagDialog.Mode.SNBT,
                isNamed(node) ? node.name : null, siblingNames(node), current.type(), required, Snbt.pretty(current, Integer.MAX_VALUE));
        applyDialog(node, dialog, current);
    }

    private void applyDialog(final TagNode node, final TagDialog dialog, final NbtTag current) {
        final boolean ok = dialog.showAndGet() && dialog.getResult() != null;
        focusTree();
        if (!ok) return;
        final TagDialog.Result result = dialog.getResult();
        final String newName = isNamed(node) ? result.name() : node.name;
        if (!Objects.equals(newName, node.name) || !result.tag().equals(current)) {
            editing.replace(node, newName, result.tag());
        }
    }

    private void rename(final TagNode node) {
        final Set<String> taken = siblingNames(node);
        final String newName = Messages.showInputDialog(project, McaViewerBundle.message("dialog.rename.prompt"),
                McaViewerBundle.message("dialog.rename.title"), null, node.name, new InputValidatorEx() {
                    @Override
                    public @Nullable String getErrorText(@NotNull final String input) {
                        if (input.isEmpty()) return McaViewerBundle.message("validation.name.empty");
                        if (taken.contains(input)) return McaViewerBundle.message("validation.name.taken", input);
                        return null;
                    }

                    @Override
                    public boolean checkInput(@NotNull final String input) {
                        return getErrorText(input) == null;
                    }

                    @Override
                    public boolean canClose(@NotNull final String input) {
                        return checkInput(input);
                    }
                });
        if (newName != null && !newName.equals(node.name)) editing.rename(node, newName);
        focusTree();
    }

    // ------------------------------------------------------------------------------------------ status & details

    private void focusTree() {
        IdeFocusManager.getInstance(project).requestFocus(tree, true);
    }

    private void updateStatus() {
        if (!(model.getRoot() instanceof final FileRootNode root)) return;
        status.setText(statusText(root));
        if (changedOnDisk) {
            modifiedLabel.setText(McaViewerBundle.message("status.diskChanged"));
            modifiedLabel.setForeground(WARNING_COLOR);
        } else if (editing.isModified()) {
            final String shortcut = KeymapUtil.getFirstKeyboardShortcutText("SaveAll");
            modifiedLabel.setText(McaViewerBundle.message("status.modified", shortcut.isEmpty() ? "Ctrl+S" : shortcut));
            modifiedLabel.setForeground(MODIFIED_COLOR);
        } else {
            modifiedLabel.setText("");
        }
    }

    private void updateDetails() {
        Object node = tree.getLastSelectedPathComponent();
        if (node == null) node = model.getRoot();
        final NodeDetails.Text details = NodeDetails.describe(node);
        detailsEditor.getSettings().setUseSoftWraps(details.softWrap());
        DocumentUtil.writeInRunUndoTransparentAction(() -> detailsDocument.setText(details.text()));
        detailsEditor.getCaretModel().moveToOffset(0);
        detailsEditor.getScrollingModel().scrollVertically(0);
    }

    // ------------------------------------------------------------------------------------------ tree actions

    private void expandAll() {
        TreePath start = tree.getSelectionPath();
        if (start == null) start = new TreePath(model.getRoot());
        final int[] budget = {EXPAND_ALL_LIMIT};
        expandRecursively(start, true, budget);
    }

    private void expandRecursively(final TreePath path, final boolean isStart, final int[] budget) {
        final Object node = path.getLastPathComponent();
        if (budget[0]-- <= 0 || !(node instanceof final ViewerNode viewerNode) || viewerNode.isLeaf()) return;
        // never decompress chunks the user did not open, unless the chunk itself is the target
        if (node instanceof final ChunkNode chunk && !isStart && !chunk.areChildrenLoaded()) return;
        tree.expandPath(path);
        for (int i = 0; i < viewerNode.getChildCount(); i++) {
            expandRecursively(path.pathByAddingChild(viewerNode.getChildAt(i)), false, budget);
        }
    }

    private void collapseAll() {
        for (int row = tree.getRowCount() - 1; row >= 1; row--) {
            tree.collapseRow(row);
        }
    }

    private AnAction copyAction(final String textKey, @Nullable final String descriptionKey, @Nullable final Icon icon,
                                final Predicate<Object> enabled, final Function<Object, String> text) {
        return action(textKey, descriptionKey, icon, enabled, node -> {
            final String value = text.apply(node);
            if (value != null) CopyPasteManager.getInstance().setContents(new StringSelection(value));
        });
    }

    private AnAction action(final String textKey, @Nullable final String descriptionKey, @Nullable final Icon icon,
                            final Predicate<Object> enabled, final Consumer<Object> perform) {
        return new DumbAwareAction(McaViewerBundle.message(textKey),
                descriptionKey == null ? null : McaViewerBundle.message(descriptionKey), icon) {
            @Override
            public void update(@NotNull final AnActionEvent e) {
                e.getPresentation().setEnabled(enabled.test(selectedNode()));
            }

            @Override
            public void actionPerformed(@NotNull final AnActionEvent e) {
                if (enabled.test(selectedNode())) perform.accept(selectedNode());
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }
        };
    }

    private @Nullable Object selectedNode() {
        final Object node = tree.getLastSelectedPathComponent();
        return node instanceof TreeNode ? node : null;
    }

    /**
     * Unsaved edits of a closed tab, kept on the file until it is opened again.
     */
    private record Unsaved(FileRootNode root, @Nullable FileStamp stamp, boolean backupDone) {
    }

    private record FileStamp(long modified, long size) {
    }

    private record Loaded(FileRootNode root, @Nullable FileStamp stamp) {
    }

    private record Target(ViewerNode container, int index) {
    }

    // ------------------------------------------------------------------------------------------ rendering

    private static final class Renderer extends ColoredTreeCellRenderer {
        @Override
        public void customizeCellRenderer(@NotNull final JTree tree, final Object value, final boolean selected, final boolean expanded,
                                          final boolean leaf, final int row, final boolean hasFocus) {
            final NodePresentation presentation = NodePresentation.of(value);
            setIcon(presentation.icon);
            for (final NodePresentation.Fragment fragment : presentation.fragments) {
                append(fragment.text(), fragment.attributes());
            }
            SpeedSearchUtil.applySpeedSearchHighlighting(tree, this, false, selected);
        }
    }
}
