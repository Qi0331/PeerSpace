package com.peerspace.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class DataDirectoryTest {
    @TempDir Path temp;
    @Test void exclusiveAndReopenable() throws Exception {
        Path path = temp.resolve("中文目录");
        try (DataDirectory first = DataDirectory.open(path)) {
            assertEquals(path.toRealPath(), first.path());
            assertThrows(IOException.class, () -> DataDirectory.open(path));
            first.close(); first.close();
        }
        try (DataDirectory second = DataDirectory.open(path)) { assertEquals(path.toRealPath(), second.path()); }
        assertThrows(IllegalArgumentException.class, () -> DataDirectory.open(Path.of("relative")));
    }
}
