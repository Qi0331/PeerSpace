package com.peerspace.network;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class DiscoveryTest {
    private DatagramPacket packet(String text) throws Exception {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        return new DatagramPacket(bytes, bytes.length, InetAddress.getByName("127.0.0.1"), 1234);
    }
    @Test void validatesFixtureAndUsesDatagramAddress() throws Exception {
        var fixture = JsonParser.parseString(Files.readString(Path.of("docs/contract-wire-fixtures.json"))).getAsJsonObject().getAsJsonObject("discovery");
        UUID id = UUID.fromString(fixture.get("id").getAsString());
        var peer = Discovery.parse(packet(fixture.toString()), UUID.randomUUID());
        assertEquals("127.0.0.1", peer.host()); assertEquals(id, peer.id());
        assertNull(Discovery.parse(packet(fixture.toString()), id));
        fixture.addProperty("v", 2);
        assertNull(Discovery.parse(packet(fixture.toString()), UUID.randomUUID()));
        assertNull(Discovery.parse(packet("{\"v\":1,\"v\":1}"), UUID.randomUUID()));
        assertNull(Discovery.parse(packet("x".repeat(2049)), UUID.randomUUID()));
    }
}
