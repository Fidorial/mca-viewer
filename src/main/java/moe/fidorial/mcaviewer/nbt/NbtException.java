package moe.fidorial.mcaviewer.nbt;

import java.io.IOException;

/**
 * Thrown when NBT or region data is malformed or cannot be decoded.
 */
public class NbtException extends IOException {
    public NbtException(String message) {
        super(message);
    }

    public NbtException(String message, Throwable cause) {
        super(message, cause);
    }
}
