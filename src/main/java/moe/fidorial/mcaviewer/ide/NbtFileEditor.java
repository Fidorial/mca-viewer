package moe.fidorial.mcaviewer.ide;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;

/**
 * Tree view and editor of a region or NBT file.
 */
public final class NbtFileEditor extends UserDataHolderBase implements FileEditor {

    /**
     * Value of {@code FileEditor.PROP_MODIFIED}, spelled out because its accessor changed across IDE versions.
     */
    private static final String PROP_MODIFIED = "modified";

    private final VirtualFile file;
    private final PropertyChangeSupport listeners = new PropertyChangeSupport(this);
    private final NbtViewerPanel panel;
    private boolean modified;

    NbtFileEditor(@NotNull final Project project, @NotNull final VirtualFile file) {
        this.file = file;
        this.panel = new NbtViewerPanel(project, file, this, this::modifiedChanged);
    }

    /**
     * Called by the panel, possibly while it is still being constructed (restored unsaved edits).
     */
    private void modifiedChanged(final boolean now) {
        final boolean old = modified;
        modified = now;
        listeners.firePropertyChange(PROP_MODIFIED, old, now);
    }

    @Override
    public @NotNull JComponent getComponent() {
        return panel;
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return panel.getTree();
    }

    @Override
    public @NotNull String getName() {
        return McaViewerBundle.message("editor.name");
    }

    @Override
    public void setState(@NotNull final FileEditorState state) {
        // nothing to restore: the tree state is rebuilt from the file
    }

    @Override
    public boolean isModified() {
        return modified;
    }

    @Override
    public boolean isValid() {
        return file.isValid();
    }

    @Override
    public void addPropertyChangeListener(@NotNull final PropertyChangeListener listener) {
        listeners.addPropertyChangeListener(listener);
    }

    @Override
    public void removePropertyChangeListener(@NotNull final PropertyChangeListener listener) {
        listeners.removePropertyChangeListener(listener);
    }

    @Override
    public @NotNull VirtualFile getFile() {
        return file;
    }

    @Override
    public void dispose() {
        // the panel's resources are registered on this disposable
    }
}
