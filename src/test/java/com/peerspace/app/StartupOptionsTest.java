package com.peerspace.app;

import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class StartupOptionsTest {
    @Test void parsesAndRejectsInvalidOptions() {
        var path = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath();
        var options = StartupOptions.parse("--data-dir=" + path, "--tcp-port=12345", "--no-discovery");
        assertEquals(path.normalize(), options.dataDir());
        assertEquals(12345, options.tcpPort());
        assertFalse(options.discoveryEnabled());
        assertThrows(IllegalArgumentException.class, () -> StartupOptions.parse("--data-dir=relative"));
        assertThrows(IllegalArgumentException.class, () -> StartupOptions.parse("--tcp-port=65536"));
        assertThrows(IllegalArgumentException.class, () -> StartupOptions.parse("--no-discovery", "--no-discovery"));
        assertThrows(IllegalArgumentException.class, () -> StartupOptions.parse("--unknown"));
    }
}
