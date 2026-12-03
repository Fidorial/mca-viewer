package moe.fidorial.mcaviewer.ide;

import com.intellij.openapi.util.IconLoader;

import javax.swing.Icon;

public final class McaIcons {
    public static final Icon REGION = IconLoader.getIcon("/icons/region.svg", McaIcons.class);
    public static final Icon NBT = IconLoader.getIcon("/icons/nbt.svg", McaIcons.class);
    public static final Icon CHUNK = IconLoader.getIcon("/icons/chunk.svg", McaIcons.class);

    private McaIcons() {
    }
}
