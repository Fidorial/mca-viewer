package moe.fidorial.mcaviewer.nbt;

/**
 * The root of an NBT document: a tag together with its (usually empty) name.
 */
public record NamedTag(String name, NbtTag tag) {
}
