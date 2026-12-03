package moe.fidorial.mcaviewer.nbt;

/**
 * The 13 NBT tag types, with their on-disk ids (Java Edition, big-endian).
 */
public enum NbtType {
    END(0, "TAG_End"),
    BYTE(1, "TAG_Byte"),
    SHORT(2, "TAG_Short"),
    INT(3, "TAG_Int"),
    LONG(4, "TAG_Long"),
    FLOAT(5, "TAG_Float"),
    DOUBLE(6, "TAG_Double"),
    BYTE_ARRAY(7, "TAG_Byte_Array"),
    STRING(8, "TAG_String"),
    LIST(9, "TAG_List"),
    COMPOUND(10, "TAG_Compound"),
    INT_ARRAY(11, "TAG_Int_Array"),
    LONG_ARRAY(12, "TAG_Long_Array");

    private static final NbtType[] BY_ID = values();

    public final int id;
    public final String tagName;

    NbtType(int id, String tagName) {
        this.id = id;
        this.tagName = tagName;
    }

    public static NbtType byId(int id) throws NbtException {
        if (id < 0 || id >= BY_ID.length) {
            throw new NbtException("Unknown NBT tag type id " + id);
        }
        return BY_ID[id];
    }

    public boolean isContainer() {
        return this == LIST || this == COMPOUND;
    }

    public boolean isArray() {
        return this == BYTE_ARRAY || this == INT_ARRAY || this == LONG_ARRAY;
    }

    public boolean isNumber() {
        return id >= BYTE.id && id <= DOUBLE.id;
    }
}
