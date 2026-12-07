package model;

import controller.ProgramControlException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Portrait images on disk. The database keeps only the generated file name.
 * What a file is comes from its first bytes, never from the name or type the
 * browser reported, and the name on disk is always one this class generated.
 */
public final class PortraitStore {
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    /** The only shape a stored name can have, so no other string ever reaches the file system. */
    private static final Pattern STORED_NAME =
            Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.(png|jpg)");
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

    private final Path directory;

    public PortraitStore(Path directory) {
        this.directory = Objects.requireNonNull(directory, "directory cannot be null");
    }

    /** Check the bytes, write them under a new generated name, and answer that name. */
    public String save(byte[] bytes) throws ProgramControlException {
        Objects.requireNonNull(bytes, "bytes cannot be null");
        if (bytes.length == 0) {
            throw new ProgramControlException("Choose an image file to upload.");
        }
        if (bytes.length > MAX_BYTES) {
            throw new ProgramControlException("The image must be 2 MB or smaller.");
        }
        String extension = extensionFor(bytes);
        if (extension == null) {
            throw new ProgramControlException("Only PNG and JPEG images are accepted.");
        }
        String name = UUID.randomUUID() + "." + extension;
        try {
            Files.createDirectories(directory);
            Files.write(directory.resolve(name), bytes, StandardOpenOption.CREATE_NEW);
        } catch (IOException exception) {
            throw new ProgramControlException("The portrait could not be saved.", exception);
        }
        return name;
    }

    /** The stored portrait of that name, empty when the name is not one this store could have made. */
    public Optional<Portrait> load(String name) throws ProgramControlException {
        if (!valid(name)) {
            return Optional.empty();
        }
        Path file = directory.resolve(name);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(new Portrait(Files.readAllBytes(file),
                    name.endsWith(".png") ? "image/png" : "image/jpeg"));
        } catch (IOException exception) {
            throw new ProgramControlException("The portrait could not be read.", exception);
        }
    }

    /** Remove a stored portrait. Any other name, or a file already gone, is ignored. */
    public void delete(String name) {
        if (!valid(name)) {
            return;
        }
        try {
            Files.deleteIfExists(directory.resolve(name));
        } catch (IOException exception) {
            // an orphaned file is harmless, so failing to remove one never fails an upload
        }
    }

    private static boolean valid(String name) {
        return name != null && STORED_NAME.matcher(name).matches();
    }

    private static String extensionFor(byte[] bytes) {
        if (startsWith(bytes, PNG)) {
            return "png";
        }
        return startsWith(bytes, JPEG) ? "jpg" : null;
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        return bytes.length >= prefix.length
                && Arrays.equals(bytes, 0, prefix.length, prefix, 0, prefix.length);
    }
}
