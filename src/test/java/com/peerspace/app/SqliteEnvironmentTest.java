package com.peerspace.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class SqliteEnvironmentTest {
    @TempDir Path temp;
    @Test void validatesOnlyExplicitAbsoluteDirectory() throws Exception {
        assertTrue(SqliteEnvironment.validate(null).isEmpty());
        assertThrows(IOException.class, () -> SqliteEnvironment.validate(""));
        assertThrows(IOException.class, () -> SqliteEnvironment.validate("relative"));
        Path directory = temp.resolve("sqlite-native");
        Path actual = SqliteEnvironment.validate(directory.toString()).orElseThrow();
        assertEquals(directory.toRealPath(), actual);
    }
}
