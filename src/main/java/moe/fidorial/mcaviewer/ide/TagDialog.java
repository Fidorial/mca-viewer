package moe.fidorial.mcaviewer.ide;

import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorFontType;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.ColoredListCellRenderer;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import moe.fidorial.mcaviewer.nbt.NbtException;
import moe.fidorial.mcaviewer.nbt.NbtTag;
import moe.fidorial.mcaviewer.nbt.NbtType;
import moe.fidorial.mcaviewer.nbt.Snbt;
import moe.fidorial.mcaviewer.nbt.SnbtParser;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Font;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;

/**
 * Edits or creates one tag: name (inside a compound), type (when creating) and value.
 * Numbers are typed plainly, strings as raw text, compounds / lists / arrays as SNBT.
 */
final class TagDialog extends DialogWrapper {

    private final Mode mode;
    private final @Nullable JBTextField nameField;
    private final Set<String> takenNames;
    private final @Nullable NbtType requiredType;
    private final ComboBox<NbtType> typeCombo;
    private final JBTextField valueField = new JBTextField();
    private final JBTextArea valueArea = new JBTextArea();
    private final JBScrollPane valueScroll = new JBScrollPane(valueArea);
    private final JPanel valueHolder = new JPanel(new BorderLayout());
    private final JBLabel hint = new JBLabel();
    private NbtType lastType;
    private @Nullable Result result;
    /**
     * Where the last SNBT error is, or -1.
     */
    private int errorOffset = -1;
    /**
     * @param name         current name, or null for a list element (no name field)
     * @param takenNames   names already used by the siblings (the current name excluded)
     * @param requiredType type every element of the parent list must have, or null
     */
    TagDialog(@Nullable final Project project, @NotNull final String title, @NotNull final Mode mode, @Nullable final String name,
              @NotNull final Set<String> takenNames, @NotNull final NbtType type, @Nullable final NbtType requiredType, @NotNull final String value) {
        super(project, true);
        this.mode = mode;
        this.takenNames = takenNames;
        this.requiredType = requiredType;
        this.nameField = name == null ? null : new JBTextField(name, 30);

        typeCombo = new ComboBox<>(Arrays.stream(NbtType.values()).filter(t -> t != NbtType.END).toArray(NbtType[]::new));
        typeCombo.setRenderer(new ColoredListCellRenderer<>() {
            @Override
            protected void customizeCellRenderer(@NotNull final JList<? extends NbtType> list, final NbtType t, final int index,
                                                 final boolean selected, final boolean hasFocus) {
                if (t == null) return;
                setIcon(TagIcons.of(t));
                append(t.tagName);
            }
        });
        final NbtType initialType = requiredType != null && requiredType != NbtType.END ? requiredType : type;
        typeCombo.setSelectedItem(initialType);
        typeCombo.setEnabled(mode == Mode.ADD && (requiredType == null || requiredType == NbtType.END));
        typeCombo.addActionListener(e -> typeChanged());

        final Font font = EditorColorsManager.getInstance().getGlobalScheme().getFont(EditorFontType.PLAIN);
        valueArea.setFont(font);
        valueArea.setTabSize(4);
        valueField.setFont(font);
        hint.setForeground(UIUtil.getContextHelpForeground());
        hint.setFont(JBUI.Fonts.smallFont());

        lastType = initialType;
        showValue(initialType, value);
        setTitle(title);
        init();
    }

    /**
     * Text shown for a value when it is edited with its type fixed.
     */
    static String formatForEdit(final NbtTag tag) {
        return switch (tag) {
            case final NbtTag.StringTag s -> s.value();
            case final NbtTag.CompoundTag c -> Snbt.pretty(c, Integer.MAX_VALUE);
            case final NbtTag.ListTag l -> Snbt.pretty(l, Integer.MAX_VALUE);
            case final NbtTag.ByteArrayTag a -> Snbt.compact(a);
            case final NbtTag.IntArrayTag a -> Snbt.compact(a);
            case final NbtTag.LongArrayTag a -> Snbt.compact(a);
            default -> NodePresentation.scalarValue(tag);
        };
    }

    static String defaultValue(final NbtType type) {
        return switch (type) {
            case STRING -> "";
            case COMPOUND -> "{}";
            case LIST -> "[]";
            case BYTE_ARRAY -> "[B;]";
            case INT_ARRAY -> "[I;]";
            case LONG_ARRAY -> "[L;]";
            default -> "0";
        };
    }

    /**
     * Parses text typed for a known type. Arrays also accept plain numbers separated by commas or spaces.
     */
    static NbtTag parse(final NbtType type, final String text) throws NbtException {
        if (type.isNumber()) return SnbtParser.parseScalar(type, text);
        if (type == NbtType.STRING) {
            if (text.getBytes(StandardCharsets.UTF_8).length > 65535)
                throw new NbtException("Text too long for a TAG_String");
            return new NbtTag.StringTag(text);
        }
        String trimmed = text.strip();
        if (type.isArray() && !trimmed.startsWith("[")) {
            final char kind = type == NbtType.BYTE_ARRAY ? 'B' : type == NbtType.INT_ARRAY ? 'I' : 'L';
            trimmed = "[" + kind + ";" + String.join(",", trimmed.isEmpty() ? new String[0] : trimmed.split("[\\s,]+")) + "]";
        }
        final NbtTag tag = SnbtParser.parse(trimmed);
        if (tag.type() != type && !(type == NbtType.LIST && tag.type() == NbtType.LIST)) {
            throw new NbtException(McaViewerBundle.message("validation.wrong.type", type.tagName, tag.type().tagName));
        }
        return tag;
    }

    // ------------------------------------------------------------------------------------ layout

    @Nullable Result getResult() {
        return result;
    }

    @Override
    protected @Nullable JComponent createCenterPanel() {
        final FormBuilder form = FormBuilder.createFormBuilder();
        if (nameField != null) form.addLabeledComponent(McaViewerBundle.message("dialog.name"), nameField);
        if (mode != Mode.SNBT) form.addLabeledComponent(McaViewerBundle.message("dialog.type"), typeCombo);
        form.addLabeledComponent(McaViewerBundle.message("dialog.value"), valueHolder, true);
        form.addComponent(hint);
        final JPanel panel = form.getPanel();
        panel.setPreferredSize(null);
        return panel;
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        if (nameField != null && nameField.getText().isEmpty()) return nameField;
        return usesArea(selectedType()) ? valueArea : valueField;
    }

    private NbtType selectedType() {
        return mode == Mode.SNBT ? NbtType.COMPOUND : (NbtType) typeCombo.getSelectedItem();
    }

    /**
     * Strings and anything structured get a multi-line area; numbers a single field.
     */
    private boolean usesArea(final NbtType type) {
        return mode == Mode.SNBT || !type.isNumber();
    }

    private void showValue(final NbtType type, final String value) {
        final boolean area = usesArea(type);
        valueHolder.removeAll();
        if (area) {
            // a few lines for text and arrays, a real editing area for SNBT structures
            final boolean structured = mode == Mode.SNBT || type.isContainer();
            valueScroll.setPreferredSize(JBUI.size(640, structured ? 360 : type.isArray() ? 200 : 130));
            valueHolder.add(valueScroll, BorderLayout.CENTER);
        } else {
            valueField.setPreferredSize(JBUI.size(420, valueField.getPreferredSize().height));
            valueHolder.add(valueField, BorderLayout.CENTER);
        }
        if (area) {
            valueArea.setText(value);
            valueArea.setCaretPosition(0);
            valueArea.setLineWrap(type.isArray() || type == NbtType.STRING);
        } else {
            valueField.setText(value);
            valueField.selectAll();
        }
        final String hintKey = mode == Mode.SNBT || type.isContainer() ? "dialog.hint.snbt"
                : type.isArray() ? "dialog.hint.array"
                : type == NbtType.STRING ? "dialog.hint.string"
                : "dialog.hint.number";
        final String example = hintKey.equals("dialog.hint.snbt") ? "  {id: \"minecraft:diamond\", count: 3, Pos: [1.5d, 64.0d, -2.5d]}" : "";
        hint.setText(McaViewerBundle.message(hintKey) + example);
        valueHolder.revalidate();
        valueHolder.repaint();
        if (isShowing()) pack(); // the value input changed size with the type
    }

    // ------------------------------------------------------------------------------------ validation

    private void typeChanged() {
        final NbtType type = selectedType();
        if (type == lastType) return;
        final String current = usesArea(lastType) ? valueArea.getText() : valueField.getText();
        final boolean keep = lastType.isNumber() && type.isNumber() || lastType.isArray() && type.isArray();
        lastType = type;
        showValue(type, keep ? current : defaultValue(type));
    }

    @Override
    protected @Nullable ValidationInfo doValidate() {
        String name = null;
        if (nameField != null) {
            name = nameField.getText();
            if (name.isEmpty()) return new ValidationInfo(McaViewerBundle.message("validation.name.empty"), nameField);
            if (takenNames.contains(name))
                return new ValidationInfo(McaViewerBundle.message("validation.name.taken", name), nameField);
            if (name.getBytes(StandardCharsets.UTF_8).length > 65535)
                return new ValidationInfo("Name too long", nameField);
        }
        final NbtType type = selectedType();
        final JComponent input = usesArea(type) ? valueArea : valueField;
        final String text = usesArea(type) ? valueArea.getText() : valueField.getText();
        final NbtTag tag;
        errorOffset = -1;
        try {
            tag = mode == Mode.SNBT ? SnbtParser.parse(text) : parse(type, text);
        } catch (final SnbtParser.SnbtException e) {
            // validation also runs while typing: only remember the position, OK moves the caret there
            if (input == valueArea) errorOffset = e.offset;
            return new ValidationInfo(e.getMessage(), input);
        } catch (final NbtException e) {
            return new ValidationInfo(e.getMessage(), input);
        }
        if (requiredType != null && requiredType != NbtType.END && tag.type() != requiredType) {
            return new ValidationInfo(McaViewerBundle.message("validation.list.type", requiredType.tagName, tag.type().tagName), input);
        }
        result = new Result(name, tag);
        return null;
    }

    // ------------------------------------------------------------------------------------ values

    @Override
    protected void doOKAction() {
        if (doValidate() != null && errorOffset >= 0) {
            valueArea.setCaretPosition(Math.min(errorOffset, valueArea.getText().length()));
            valueArea.requestFocusInWindow();
        }
        super.doOKAction();
    }

    enum Mode {
        /**
         * Edit the value of an existing tag; its type is fixed.
         */
        VALUE,
        /**
         * Edit any tag as SNBT text; the type follows the text.
         */
        SNBT,
        /**
         * Create a tag: the type is chosen in a combo box.
         */
        ADD
    }

    record Result(@Nullable String name, @NotNull NbtTag tag) {
    }
}
