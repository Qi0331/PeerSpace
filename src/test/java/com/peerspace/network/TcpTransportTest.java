package com.peerspace.network;

import com.peerspace.contract.Contracts.*;
import com.peerspace.contract.ContractRules;
import org.junit.jupiter.api.Test;
import java.net.ServerSocket;
import java.net.Socket;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class TcpTransportTest {
    private static int freePort() throws Exception { try (var socket = new ServerSocket(0)) { return socket.getLocalPort(); } }
    @Test void ordinaryReadTimeoutIsBounded() throws Exception {
        try (ServerSocket listener = new ServerSocket(0)) {
            CountDownLatch release = new CountDownLatch(1);
            try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
                Future<?> server = pool.submit(() -> {
                    try (Socket ignored = listener.accept()) { release.await(20, TimeUnit.SECONDS); }
                    catch (Exception e) { throw new RuntimeException(e); }
                });
                Peer local = new Peer(UUID.randomUUID(), "local", "127.0.0.1", freePort());
                Peer remote = new Peer(UUID.randomUUID(), "remote", "127.0.0.1", listener.getLocalPort());
                try (var transport = new TcpTransport(local.port(), new Router(), () -> local, p -> {})) {
                    assertThrows(java.net.SocketTimeoutException.class, () -> transport.call(remote, Op.HELLO, "{}"));
                } finally { release.countDown(); }
                server.get(5, TimeUnit.SECONDS);
            }
        }
    }
    @Test void independentPeersRouteAndRelease() throws Exception {
        int portA = freePort(), portB = freePort();
        Peer a = new Peer(UUID.randomUUID(), "甲", "127.0.0.1", portA);
        Peer b = new Peer(UUID.randomUUID(), "乙", "127.0.0.1", portB);
        Router ra = new Router(), rb = new Router(); JsonCodec codec = new JsonCodec();
        ra.register(Op.HELLO, (ctx, body) -> new RpcReply(codec.encode(new Hello(a.id(), a.name(), a.port())), new byte[0]));
        rb.register(Op.HELLO, (ctx, body) -> new RpcReply(codec.encode(new Hello(b.id(), b.name(), b.port())), new byte[0]));
        byte[] bytes = "abc".getBytes(StandardCharsets.UTF_8);
        rb.register(Op.GET_BLOCK, (ctx, body) -> new RpcReply(codec.encode(new BlockReply(0, bytes.length, ContractRules.sha256(bytes))), bytes));
        rb.register(Op.GET_MANIFEST, (ctx, body) -> new RpcReply("{\"revision\":\"example\"}", new byte[0]));
        try (var ta = new TcpTransport(portA, ra, () -> a, p -> {}); var tb = new TcpTransport(portB, rb, () -> b, p -> {})) {
            ta.start(); tb.start();
            assertEquals(b.id(), codec.decode(ta.call(b, Op.HELLO, "{}").bodyJson(), Hello.class).id());
            assertEquals(a.id(), codec.decode(tb.call(a, Op.HELLO, "{}").bodyJson(), Hello.class).id());
            assertEquals("{\"revision\":\"example\"}", ta.call(b, Op.GET_MANIFEST, "{}").bodyJson());
            var block = ta.call(b, Op.GET_BLOCK, "{}");
            assertArrayEquals(bytes, block.payload());
            assertEquals(ContractRules.sha256(bytes), codec.decode(block.bodyJson(), BlockReply.class).sha256());
            assertEquals(ErrorCode.NOT_FOUND, assertThrows(RpcFailure.class, () -> ta.call(b, Op.OFFER, "{}")).code());
            try (Socket raw = new Socket("127.0.0.1", portB)) {
                UUID requestId = UUID.randomUUID();
                var envelope = Envelopes.request(requestId, Op.HELLO, a.id(), a.name(), a.port(), "{}");
                envelope.addProperty("payloadLength", 1048577);
                byte[] data = envelope.toString().getBytes(StandardCharsets.UTF_8);
                var output = new DataOutputStream(raw.getOutputStream()); output.writeInt(data.length); output.write(data); output.flush();
                var response = Envelopes.response(Frames.read(raw.getInputStream()), requestId, Op.HELLO);
                assertEquals(ErrorCode.LIMIT_EXCEEDED, response.error());
            }
            try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
                var tasks = java.util.stream.IntStream.range(0, 32).<Callable<Boolean>>mapToObj(i -> () ->
                        codec.decode(ta.call(b, Op.HELLO, "{}").bodyJson(), Hello.class).id().equals(b.id())).toList();
                for (var result : pool.invokeAll(tasks)) assertTrue(result.get());
            }
            try (Socket stalled = new Socket("127.0.0.1", portB)) {
                stalled.getOutputStream().write(new byte[]{0, 0, 0, 100, '{'});
                stalled.getOutputStream().flush();
                tb.close(); tb.close();
                assertThrows(java.io.IOException.class, () -> ta.call(b, Op.HELLO, "{}"));
            }
            ta.close(); ta.close();
        }
        try (var reuseA = new ServerSocket(portA); var reuseB = new ServerSocket(portB)) { assertTrue(reuseA.isBound() && reuseB.isBound()); }
    }
}
