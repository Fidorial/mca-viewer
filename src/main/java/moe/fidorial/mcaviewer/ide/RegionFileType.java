package moe.fidorial.mcaviewer.ide;

import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NonNls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

/**
 * Anvil (.mca) and McRegion (.mcr) region files.
 */
public final class RegionFileType implements FileType {

    public static final RegionFileType INSTANCE = new RegionFileType();

    private RegionFileType() {
    }

    @Override
    public @NonNls @NotNull String getName() {
        return "Minecraft Region";
    }

    @Override
    public @NotNull String getDisplayName() {
        return McaViewerBundle.message("filetype.region.name");
    }

    @Override
    public @NotNull String getDescription() {
        return McaViewerBundle.message("filetype.region.description");
    }

    @Override
    public @NotNull String getDefaultExtension() {
        return "mca";
    }

    @Override
    public Icon getIcon() {
        return McaIcons.REGION;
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
    public @Nullable String getCharset(@NotNull final VirtualFile file, final byte @NotNull [] content) {
        return null;
    }
}
