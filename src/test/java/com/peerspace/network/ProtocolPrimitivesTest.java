package com.peerspace.network;

import com.google.gson.JsonParser;
import com.peerspace.contract.Contracts.*;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ProtocolPrimitivesTest {
    @Test void fixtureAndFragmentedReads() throws Exception {
        var fixture = JsonParser.parseString(Files.readString(Path.of("docs/contract-wire-fixtures.json"))).getAsJsonObject();
        var hello = fixture.getAsJsonObject("hello");
        byte[] encoded = HexFormat.of().parseHex(hello.get("compactRequestFrameHex").getAsString());
        var fragmented = new FilterInputStream(new ByteArrayInputStream(encoded)) {
            @Override public int read(byte[] b, int off, int len) throws IOException { return super.read(b, off, Math.min(1, len)); }
        };
        var frame = Frames.read(fragmented);
        assertEquals(hello.getAsJsonObject("request"), frame.envelope());
        var out = new ByteArrayOutputStream();
        Frames.write(out, frame.envelope(), frame.payload());
        assertArrayEquals(encoded, out.toByteArray());
    }

    @Test void limitsAndTruncation() throws Exception {
        for (int length : new int[]{-1, 0, 8 * 1024 * 1024 + 1}) {
            var bytes = new ByteArrayOutputStream();
            new DataOutputStream(bytes).writeInt(length);
            assertThrows(IOException.class, () -> Frames.read(new ByteArrayInputStream(bytes.toByteArray())));
        }
        assertThrows(IOException.class, () -> Frames.read(new ByteArrayInputStream(new byte[]{0,0,0,4,123})));
        byte[] json = "{\"payloadLength\":1048577}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes); out.writeInt(json.length); out.write(json);
        assertThrows(IOException.class, () -> Frames.read(new ByteArrayInputStream(bytes.toByteArray())));
    }

    @Test void codecRequiresObjectsAndRejectsPaths() {
        var codec = new JsonCodec();
        assertEquals("{}", codec.encode(new Empty()));
        assertThrows(RuntimeException.class, () -> codec.decode("[]", Empty.class));
        assertThrows(RuntimeException.class, () -> codec.decode("{} trailing", Empty.class));
        assertThrows(RuntimeException.class, () -> codec.decode("{\"x\":1,\"x\":2}", Empty.class));
        assertThrows(RuntimeException.class, () -> codec.decode("{\"x\":{\"y\":1,\"y\":2}}", Empty.class));
        assertThrows(RuntimeException.class, () -> codec.encode(new Settings("x", Path.of("secret"), 2, false)));
        assertThrows(IllegalArgumentException.class, () -> JsonCodec.uuid("1-1-1-1-1"));
    }

    @Test void duplicateRegistrationAndUnregisteredSources() throws Exception {
        var registry = new SourceRegistryImpl();
        var peer = new Peer(UUID.randomUUID(), "peer", "127.0.0.1", 1);
        var ref = new SourceRef(SourceKind.OFFER, UUID.randomUUID(), "token");
        assertTrue(registry.resolve(peer, ref).isEmpty());
        registry.register(SourceKind.OFFER, (p, r) -> Optional.empty());
        assertThrows(IllegalStateException.class, () -> registry.register(SourceKind.OFFER, (p, r) -> Optional.empty()));
        var router = new Router();
        router.register(Op.HELLO, (context, body) -> new RpcReply("{}", new byte[0]));
        assertThrows(IllegalStateException.class, () -> router.register(Op.HELLO, (context, body) -> null));
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(RpcFailure.class,
                () -> router.dispatch(Op.GET_BLOCK, new RpcContext(UUID.randomUUID(), peer), "{}")).code());
    }

    @Test void validatesFixtureEnvelopesAndMatchingRequestId() throws Exception {
        var fixture = JsonParser.parseString(Files.readString(Path.of("docs/contract-wire-fixtures.json"))).getAsJsonObject();
        var hello = fixture.getAsJsonObject("hello");
        var request = Envelopes.request(new Frames.Frame(hello.getAsJsonObject("request"), new byte[0]));
        assertEquals(Op.HELLO, request.op());
        var response = new Frames.Frame(hello.getAsJsonObject("response"), new byte[0]);
        assertTrue(Envelopes.response(response, request.id(), request.op()).ok());
        assertThrows(IOException.class, () -> Envelopes.response(response, UUID.randomUUID(), Op.HELLO));
        assertThrows(IOException.class, () -> Envelopes.response(new Frames.Frame(response.envelope(), new byte[]{1}), request.id(), Op.HELLO));
        var invalidOp = hello.getAsJsonObject("request").deepCopy();
        invalidOp.addProperty("op", "NEW_OPERATION");
        assertThrows(IOException.class, () -> Envelopes.request(new Frames.Frame(invalidOp, new byte[0])));
        var invalidBody = hello.getAsJsonObject("request").deepCopy();
        invalidBody.addProperty("body", "{}");
        assertThrows(IOException.class, () -> Envelopes.request(new Frames.Frame(invalidBody, new byte[0])));
    }
}
