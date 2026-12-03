package moe.fidorial.mcaviewer.ide;

import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NonNls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

/**
 * Standalone binary NBT files. Extensions shared with other plugins (.nbt, .dat) are not
 * registered here but recognised by content in {@link NbtFileTypeDetector}, so this plugin
 * can live next to Minecraft Development without file type conflicts.
 */
public final class NbtFileType implements FileType {

    public static final NbtFileType INSTANCE = new NbtFileType();

    private NbtFileType() {
    }

    @Override
    public @NonNls @NotNull String getName() {
        return "Minecraft NBT";
    }

    @Override
    public @NotNull String getDisplayName() {
        return McaViewerBundle.message("filetype.nbt.name");
    }

    @Override
    public @NotNull String getDescription() {
        return McaViewerBundle.message("filetype.nbt.description");
    }

    @Override
    public @NotNull String getDefaultExtension() {
        return "mcc";
    }

    @Override
    public Icon getIcon() {
        return McaIcons.NBT;
    }

    @Override
    public boolean isBinary() {
        return true;
    }

    @Override
    public boolean isReadOnly() {
        return true;
    }

    @Override
    public @Nullable String getCharset(@NotNull VirtualFile file, byte @NotNull [] content) {
        return null;
    }
}
