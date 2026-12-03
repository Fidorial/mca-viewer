package moe.fidorial.mcaviewer.ide;

import com.intellij.icons.AllIcons;
import com.intellij.ui.JBColor;
import com.intellij.ui.scale.JBUIScale;
import com.intellij.util.ui.JBFont;
import moe.fidorial.mcaviewer.nbt.NbtType;

import javax.swing.Icon;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.EnumMap;
import java.util.Map;

/**
 * One small badge icon per NBT tag type, drawn in code so it scales and follows the theme.
 */
final class TagIcons {

    private static final JBColor INTEGER = new JBColor(new Color(0x3574F0), new Color(0x548AF7));
    private static final JBColor DECIMAL = new JBColor(new Color(0x8F5AD9), new Color(0xA77FE6));
    private static final JBColor STRING = new JBColor(new Color(0x208A3C), new Color(0x5FA068));
    private static final JBColor ARRAY = new JBColor(new Color(0xD9661A), new Color(0xC98250));

    private static final Map<NbtType, Icon> ICONS = new EnumMap<>(NbtType.class);

    static {
        ICONS.put(NbtType.BYTE, new BadgeIcon("B", INTEGER));
        ICONS.put(NbtType.SHORT, new BadgeIcon("S", INTEGER));
        ICONS.put(NbtType.INT, new BadgeIcon("I", INTEGER));
        ICONS.put(NbtType.LONG, new BadgeIcon("L", INTEGER));
        ICONS.put(NbtType.FLOAT, new BadgeIcon("F", DECIMAL));
        ICONS.put(NbtType.DOUBLE, new BadgeIcon("D", DECIMAL));
        ICONS.put(NbtType.STRING, new BadgeIcon("T", STRING));
        ICONS.put(NbtType.BYTE_ARRAY, new BadgeIcon("[B", ARRAY));
        ICONS.put(NbtType.INT_ARRAY, new BadgeIcon("[I", ARRAY));
        ICONS.put(NbtType.LONG_ARRAY, new BadgeIcon("[L", ARRAY));
        ICONS.put(NbtType.LIST, AllIcons.Json.Array);
        ICONS.put(NbtType.COMPOUND, AllIcons.Json.Object);
        ICONS.put(NbtType.END, AllIcons.General.Error);
    }

    private TagIcons() {
    }

    static Icon of(final NbtType type) {
        return ICONS.get(type);
    }

    private record BadgeIcon(String text, Color color) implements Icon {

        @Override
        public void paintIcon(final Component c, final Graphics g, final int x, final int y) {
            final Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
                final int size = getIconWidth();
                final int inset = JBUIScale.scale(1);
                final int arc = JBUIScale.scale(5);
                g2.setColor(color);
                g2.fillRoundRect(x + inset, y + inset, size - 2 * inset, size - 2 * inset, arc, arc);

                final float fontSize = JBUIScale.scale(text.length() > 1 ? 8.5f : 10f);
                final Font font = JBFont.label().deriveFont(Font.BOLD, fontSize);
                g2.setFont(font);
                g2.setColor(Color.WHITE);
                final FontMetrics fm = g2.getFontMetrics();
                final float textX = x + (size - (float) fm.getStringBounds(text, g2).getWidth()) / 2f;
                final float textY = y + (size - fm.getAscent() - fm.getDescent()) / 2f + fm.getAscent();
                g2.drawString(text, textX, textY);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return JBUIScale.scale(16);
        }

        @Override
        public int getIconHeight() {
            return JBUIScale.scale(16);
        }
    }
}
