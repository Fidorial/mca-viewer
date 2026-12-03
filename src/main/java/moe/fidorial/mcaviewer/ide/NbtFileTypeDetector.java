package moe.fidorial.mcaviewer.ide;

import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.FileTypeRegistry;
import com.intellij.openapi.util.io.ByteSequence;
import com.intellij.openapi.vfs.VirtualFile;
import moe.fidorial.mcaviewer.nbt.NbtFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Set;

/**
 * Recognises NBT files by content, for extensions that are too generic (or used by other
 * plugins) to be claimed outright: level.dat, playerdata/*.dat, structure .nbt files...
 */
public final class NbtFileTypeDetector implements FileTypeRegistry.FileTypeDetector {

    /**
     * Extensions NBT Explorer opens, plus modern schematic formats and external chunks.
     */
    static final Set<String> NBT_EXTENSIONS = Set.of(
            "nbt", "dat", "dat_old", "dat_mcr", "schem", "schematic", "litematic", "mcc", "bpt", "rc");

    /**
     * {@code r.0.0.mca.bak} and friends, written by this plugin before saving.
     */
    static boolean isBackup(@NotNull final VirtualFile file) {
        return file.getName().toLowerCase(Locale.ROOT).endsWith(".bak");
    }

    private static boolean isRegionBackup(@NotNull final VirtualFile file) {
        final String name = file.getName().toLowerCase(Locale.ROOT);
        return name.endsWith(".mca.bak") || name.endsWith(".mcr.bak");
    }

    private static boolean isNbtBackup(@NotNull final VirtualFile file) {
        final String name = file.getName().toLowerCase(Locale.ROOT);
        if (!name.endsWith(".bak")) return false;
        final String inner = name.substring(0, name.length() - 4);
        final int dot = inner.lastIndexOf('.');
        return dot >= 0 && NBT_EXTENSIONS.contains(inner.substring(dot + 1));
    }

    static boolean hasNbtExtension(@NotNull final VirtualFile file) {
        final String extension = file.getExtension();
        return extension != null && NBT_EXTENSIONS.contains(extension.toLowerCase(Locale.ROOT));
    }

    @Override
    public @Nullable FileType detect(@NotNull final VirtualFile file, @NotNull final ByteSequence firstBytes, @Nullable final CharSequence firstCharsIfText) {
        if (isRegionBackup(file)) {
            return RegionFileType.INSTANCE;
        }
        if (!hasNbtExtension(file) && !isNbtBackup(file)) {
            return null;
        }
        final byte[] head = firstBytes.toBytes();
        return NbtFile.looksLikeNbt(head, head.length) ? NbtFileType.INSTANCE : null;
    }

    @Override
    public int getDesiredContentPrefixLength() {
        return 512;
    }
}
