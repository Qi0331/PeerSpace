package com.peerspace.network;

import com.google.gson.JsonObject;
import com.peerspace.contract.Contracts.Peer;
import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;
import static com.peerspace.contract.Contracts.DISCOVERY_PORT;

/** IPv4 discovery only; observed datagram source supplies the endpoint address. */
final class Discovery implements AutoCloseable {
    private final Supplier<Peer> local;
    private final Consumer<Peer> found;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ScheduledExecutorService broadcaster = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "peerspace-discovery-send"); t.setDaemon(true); return t;
    });
    private DatagramSocket socket;
    private Thread listener;
    Discovery(Supplier<Peer> local, Consumer<Peer> found) { this.local = local; this.found = found; }

    synchronized void start() throws IOException {
        if (closed.get() || socket != null) throw new IllegalStateException("Discovery already started or closed");
        DatagramSocket s = new DatagramSocket(null);
        try { s.setReuseAddress(true); s.setBroadcast(true); s.bind(new InetSocketAddress(DISCOVERY_PORT)); }
        catch (IOException e) { s.close(); throw e; }
        socket = s;
        listener = new Thread(this::listen, "peerspace-discovery-receive"); listener.setDaemon(true); listener.start();
        broadcaster.scheduleAtFixedRate(this::broadcast, 0, 2, TimeUnit.SECONDS);
    }
    private void listen() {
        byte[] buffer = new byte[2049];
        while (!closed.get()) {
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                socket.receive(packet);
                Peer peer = parse(packet, local.get().id());
                if (peer != null) found.accept(peer);
            } catch (SocketException e) {
                if (!closed.get()) System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Discovery socket failed", e);
                break;
            } catch (IOException e) { System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Discovery receive failed", e); }
        }
    }
    static Peer parse(DatagramPacket packet, UUID self) {
        if (packet.getLength() > 2048 || !(packet.getAddress() instanceof Inet4Address)) return null;
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(packet.getData(), packet.getOffset(), packet.getLength())).toString();
            JsonObject j = JsonCodec.object(text);
            if (!j.keySet().equals(Set.of("v", "type", "id", "name", "port")) || !j.get("v").toString().equals("1")
                    || !j.get("type").isJsonPrimitive() || !j.get("type").getAsJsonPrimitive().isString()
                    || !j.get("type").getAsString().equals("DISCOVERY")
                    || !j.get("id").isJsonPrimitive() || !j.get("id").getAsJsonPrimitive().isString()
                    || !j.get("name").isJsonPrimitive() || !j.get("name").getAsJsonPrimitive().isString()
                    || !j.get("port").isJsonPrimitive() || !j.get("port").getAsJsonPrimitive().isNumber()
                    || !j.get("port").toString().matches("[1-9][0-9]*")) return null;
            UUID id = JsonCodec.uuid(j.get("id").getAsString());
            String name = j.get("name").getAsString(); int port = Integer.parseInt(j.get("port").toString());
            if (id.equals(self) || name.isBlank() || name.chars().anyMatch(Character::isISOControl) || port > 65535) return null;
            return new Peer(id, name, packet.getAddress().getHostAddress(), port);
        } catch (RuntimeException | IOException e) { return null; }
    }
    private void broadcast() {
        try {
            Peer me = local.get(); JsonObject j = new JsonObject();
            j.addProperty("v", 1); j.addProperty("type", "DISCOVERY"); j.addProperty("id", me.id().toString());
            j.addProperty("name", me.name()); j.addProperty("port", me.port());
            byte[] bytes = j.toString().getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 2048) { System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Discovery message exceeds limit"); return; }
            var interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces == null) return;
            for (NetworkInterface net : Collections.list(interfaces)) {
                if (!net.isUp() || net.isLoopback()) continue;
                for (InterfaceAddress address : net.getInterfaceAddresses()) {
                    InetAddress broadcast = address.getBroadcast();
                    if (broadcast instanceof Inet4Address) {
                        try { socket.send(new DatagramPacket(bytes, bytes.length, broadcast, DISCOVERY_PORT)); }
                        catch (IOException e) { System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Broadcast failed for " + net.getName(), e); }
                    }
                }
            }
        } catch (SocketException e) {
            if (!closed.get()) System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Network interfaces unavailable", e);
        } catch (RuntimeException e) { System.getLogger(getClass().getName()).log(System.Logger.Level.ERROR, "Discovery failed", e); }
    }
    @Override public void close() {
        Thread thread;
        synchronized (this) {
            if (!closed.compareAndSet(false, true)) return;
            if (socket != null) socket.close();
            broadcaster.shutdownNow(); thread = listener;
        }
        try { if (thread != null) thread.join(2000); broadcaster.awaitTermination(2, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
