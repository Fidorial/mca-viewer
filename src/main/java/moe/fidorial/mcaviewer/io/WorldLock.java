package moe.fidorial.mcaviewer.io;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Detects a world that is currently open in Minecraft (or a server): the game holds a lock on
 * {@code session.lock} in the world folder for as long as the world is loaded, and keeps region
 * files open, so writing them at that moment would be overwritten or corrupt the world.
 */
public final class WorldLock {

    public static final String LOCK_FILE = "session.lock";
    /**
     * world/region/r.0.0.mca, world/DIM-1/region/r.0.0.mca, world/dimensions/ns/name/region/...
     */
    private static final int MAX_LEVELS_UP = 5;

    private WorldLock() {
    }

    /**
     * The {@code session.lock} of the world containing {@code file} if that world is open, else null.
     */
    public static Path findHeldLock(final Path file) {
        Path dir = file.toAbsolutePath().getParent();
        for (int i = 0; i < MAX_LEVELS_UP && dir != null; i++, dir = dir.getParent()) {
            final Path lock = dir.resolve(LOCK_FILE);
            if (Files.isRegularFile(lock)) {
                return isHeld(lock) ? lock : null;
            }
        }
        return null;
    }

    static boolean isHeld(final Path lock) {
        try (final FileChannel channel = FileChannel.open(lock, StandardOpenOption.WRITE)) {
            final FileLock fileLock = channel.tryLock();
            if (fileLock == null) return true;
            fileLock.release();
            return false;
        } catch (final OverlappingFileLockException e) {
            return true; // held by this very JVM (integrated server in a dev run)
        } catch (final IOException e) {
            return true; // cannot check: assume the game has it
        }
    }
}
