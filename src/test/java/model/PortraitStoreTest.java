package model;

import controller.ProgramControlException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class PortraitStoreTest {
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 4, 5, 6};

    @TempDir Path temporary;

    private Path folder() {
        return temporary.resolve("portraits");
    }

    private PortraitStore store() {
        return new PortraitStore(folder());
    }

    @Test
    void aPngIsStoredUnderAGeneratedName() throws Exception {
        String name = store().save(PNG);

        assertTrue(name.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.png"), name);
        assertArrayEquals(PNG, Files.readAllBytes(folder().resolve(name)));
    }

    @Test
    void aJpegIsStoredAsJpg() throws Exception {
        assertTrue(store().save(JPEG).endsWith(".jpg"));
    }

    @Test
    void loadAnswersTheBytesAndTheContentType() throws Exception {
        PortraitStore store = store();
        Portrait png = store.load(store.save(PNG)).orElseThrow();
        Portrait jpeg = store.load(store.save(JPEG)).orElseThrow();

        assertArrayEquals(PNG, png.bytes());
        assertEquals("image/png", png.contentType());
        assertEquals("image/jpeg", jpeg.contentType());
    }

    @Test
    void twoUploadsNeverShareAName() throws Exception {
        PortraitStore store = store();

        assertNotEquals(store.save(PNG), store.save(PNG));
    }

    @Test
    void anImageAtTheSizeLimitIsAcceptedAndOneByteOverIsNot() throws Exception {
        byte[] atLimit = new byte[PortraitStore.MAX_BYTES];
        System.arraycopy(PNG, 0, atLimit, 0, PNG.length);
        byte[] over = new byte[PortraitStore.MAX_BYTES + 1];
        System.arraycopy(PNG, 0, over, 0, PNG.length);

        assertNotNull(store().save(atLimit));
        assertThrows(ProgramControlException.class, () -> store().save(over));
    }

    @Test
    void emptyAndNonImageUploadsAreRefusedAndWriteNothing() throws Exception {
        PortraitStore store = store();

        assertThrows(ProgramControlException.class, () -> store.save(new byte[0]));
        assertThrows(ProgramControlException.class, () -> store.save("hello".getBytes()));
        assertThrows(ProgramControlException.class,
                () -> store.save("<html><script>alert(1)</script></html>".getBytes()));
        assertThrows(ProgramControlException.class,
                () -> store.save(new byte[] {'G', 'I', 'F', '8', '9', 'a', 0}));
        assertThrows(ProgramControlException.class, () -> store.save(new byte[] {(byte) 0xFF, (byte) 0xD8}));
        assertFalse(Files.exists(folder()), "a refused upload must not even create the folder");
    }

    @Test
    void loadNeverLeavesTheFolder() throws Exception {
        Files.write(temporary.resolve("secret.png"), PNG);
        PortraitStore store = store();
        store.save(PNG);

        assertEquals(Optional.empty(), store.load("../secret.png"));
        assertEquals(Optional.empty(), store.load(null));
        assertEquals(Optional.empty(), store.load(""));
        assertEquals(Optional.empty(), store.load("agent-1.png"));
        assertEquals(Optional.empty(), store.load("00000000-0000-0000-0000-000000000000.png"));
    }

    @Test
    void deleteRemovesTheFileAndIgnoresAnythingElse() throws Exception {
        Files.write(temporary.resolve("secret.png"), PNG);
        PortraitStore store = store();
        String name = store.save(PNG);

        store.delete(name);
        store.delete("../secret.png");
        store.delete(null);
        store.delete(name);   // already gone

        assertEquals(Optional.empty(), store.load(name));
        assertTrue(Files.exists(temporary.resolve("secret.png")));
    }

    @Test
    void aFolderThatCannotBeCreatedIsReported() throws Exception {
        Path blocker = temporary.resolve("blocker");
        Files.writeString(blocker, "a file where a folder is needed");

        assertThrows(ProgramControlException.class,
                () -> new PortraitStore(blocker.resolve("portraits")).save(PNG));
    }

    @Test
    void aStoreNeedsAFolder() {
        assertThrows(NullPointerException.class, () -> new PortraitStore(null));
    }
}
