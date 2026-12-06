package model;

import controller.ProgramControlException;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/** Portrait images on disk. The database keeps only the generated file name. */
public final class PortraitStore {
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    private final Path directory;

    public PortraitStore(Path directory) {
        this.directory = Objects.requireNonNull(directory, "directory cannot be null");
    }

    public String save(byte[] bytes) throws ProgramControlException {
        throw new UnsupportedOperationException("Week two: portrait save");
    }

    public Optional<Portrait> load(String name) throws ProgramControlException {
        throw new UnsupportedOperationException("Week two: portrait load");
    }

    public void delete(String name) {
        throw new UnsupportedOperationException("Week two: portrait delete");
    }
}
