package finanzas;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkspaceTest {

    @Test
    void emptyFolderGetsStarterDataOnce(@TempDir Path root) throws Exception {
        Workspace w = new Workspace(root);
        assertTrue(w.createIfMissing());
        assertTrue(Files.isDirectory(root.resolve("raw")));
        assertEquals(Files.readAllLines(Path.of("ejemplo/data/categories.csv")), Files.readAllLines(root.resolve("data/categories.csv")));
        assertTrue(w.store().movements().isEmpty());

        Files.writeString(root.resolve("data/categories.csv"), "categoria,grupo\nMía,GASTO\n");
        assertFalse(w.createIfMissing());
        assertEquals("categoria,grupo\nMía,GASTO\n", Files.readString(root.resolve("data/categories.csv")));
    }
}
