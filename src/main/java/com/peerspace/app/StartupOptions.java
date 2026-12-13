package com.peerspace.app;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import static com.peerspace.contract.Contracts.TCP_PORT;

/** Parses the documented options without starting the application or touching user data. */
public record StartupOptions(Path dataDir, int tcpPort, boolean discoveryEnabled) {
    public static StartupOptions parse(String... args) {
        Path directory = Path.of(System.getProperty("user.home"), ".peerspace").toAbsolutePath().normalize();
        int port = TCP_PORT;
        boolean discovery = true;
        Set<String> seen = new HashSet<>();
        for (String arg : args) {
            String key = arg.contains("=") ? arg.substring(0, arg.indexOf('=')) : arg;
            if (!seen.add(key)) throw new IllegalArgumentException("Duplicate option: " + key);
            switch (key) {
                case "--data-dir" -> {
                    if (!arg.startsWith("--data-dir=") || arg.length() == key.length() + 1)
                        throw new IllegalArgumentException("Expected --data-dir=absolute-path");
                    directory = Path.of(arg.substring(key.length() + 1));
                    if (!directory.isAbsolute()) throw new IllegalArgumentException("Data directory must be absolute");
                    directory = directory.normalize();
                }
                case "--tcp-port" -> {
                    if (!arg.startsWith("--tcp-port=")) throw new IllegalArgumentException("Expected --tcp-port=port");
                    try { port = Integer.parseInt(arg.substring(key.length() + 1)); }
                    catch (NumberFormatException e) { throw new IllegalArgumentException("Invalid TCP port", e); }
                    if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid TCP port");
                }
                case "--no-discovery" -> {
                    if (!arg.equals(key)) throw new IllegalArgumentException("Unexpected option value");
                    discovery = false;
                }
                default -> throw new IllegalArgumentException("Unknown option: " + key);
            }
        }
        return new StartupOptions(directory, port, discovery);
    }
}
