package com.peerspace.network;

import com.google.gson.JsonObject;
import com.peerspace.contract.Contracts.*;
import java.io.IOException;
import java.net.*;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** One request per connection; a bounded pool and queue limit occupied sockets. */
final class TcpTransport implements RpcClient, AutoCloseable {
    private final int port;
    private final Router router;
    private final Supplier<Peer> local;
    private final Consumer<Peer> activity;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(8, 8, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), r -> { Thread t = new Thread(r, "peerspace-rpc-worker"); t.setDaemon(true); return t; });
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final Semaphore outgoing = new Semaphore(40);
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile ServerSocket server;
    private Thread acceptor;

    TcpTransport(int port, Router router, Supplier<Peer> local, Consumer<Peer> activity) {
        this.port = port; this.router = router; this.local = local; this.activity = activity;
    }
    synchronized void start() throws IOException {
        if (closed.get() || server != null) throw new IllegalStateException("Transport already started or closed");
        ServerSocket listener = new ServerSocket();
        try { listener.bind(new InetSocketAddress(port)); }
        catch (IOException e) { listener.close(); throw e; }
        server = listener;
        acceptor = new Thread(this::accept, "peerspace-rpc-accept");
        acceptor.setDaemon(true); acceptor.start();
    }
    private void accept() {
        while (!closed.get()) {
            try {
                Socket socket = server.accept();
                if (!track(socket)) { socket.close(); continue; }
                try { workers.execute(() -> serve(socket)); }
                catch (RejectedExecutionException e) { sockets.remove(socket); socket.close(); }
            } catch (IOException e) {
                if (!closed.get()) System.getLogger(getClass().getName()).log(System.Logger.Level.ERROR, "Accept failed", e);
                break;
            }
        }
    }
    private void serve(Socket socket) {
        try (socket) {
            socket.setSoTimeout(15_000);
            Frames.Frame frame;
            try { frame = Frames.read(socket.getInputStream()); }
            catch (Frames.InvalidPayload e) {
                try {
                    UUID id = JsonCodec.uuid(e.envelope.get("requestId").getAsString());
                    Frames.write(socket.getOutputStream(), Envelopes.response(id,
                            e.limit ? ErrorCode.LIMIT_EXCEEDED : ErrorCode.BAD_REQUEST, "Invalid payload", "{}", 0), new byte[0]);
                } catch (RuntimeException invalidId) {
                    System.getLogger(getClass().getName()).log(System.Logger.Level.DEBUG, "Invalid request ID", invalidId);
                }
                return;
            }
            UUID id;
            try { id = JsonCodec.uuid(frame.envelope().get("requestId").getAsString()); }
            catch (RuntimeException e) { return; }
            ErrorCode error = null; String message = ""; String body = "{}"; byte[] payload = new byte[0];
            try {
                Envelopes.Request request;
                try { request = Envelopes.request(frame); }
                catch (IOException e) {
                    JsonObject j = frame.envelope();
                    var v = j.get("v");
                    if (v != null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber() && !v.toString().equals("1"))
                        throw new RpcFailure(ErrorCode.VERSION_MISMATCH, "Protocol version mismatch");
                    throw new RpcFailure(ErrorCode.BAD_REQUEST, "Invalid request envelope");
                }
                Peer remote = new Peer(request.fromId(), request.fromName(), socket.getInetAddress().getHostAddress(), request.replyPort());
                activity.accept(remote);
                RpcReply reply = router.dispatch(request.op(), new RpcContext(id, remote), request.body());
                body = reply.bodyJson(); payload = reply.payload().clone();
                if (payload.length > 0 && request.op() != Op.GET_BLOCK && request.op() != Op.PREVIEW)
                    throw new IOException("Unexpected response payload");
                JsonCodec.object(body);
            } catch (RpcFailure e) { error = e.code(); message = e.getMessage(); }
            catch (IllegalArgumentException e) { error = ErrorCode.BAD_REQUEST; message = "Invalid request"; }
            catch (IOException e) { error = ErrorCode.IO_ERROR; message = "I/O error"; }
            catch (RuntimeException e) {
                error = ErrorCode.INTERNAL_ERROR; message = "Internal error";
                System.getLogger(getClass().getName()).log(System.Logger.Level.ERROR, "RPC handler failed", e);
            }
            if (error != null) { body = "{}"; payload = new byte[0]; }
            Frames.write(socket.getOutputStream(), Envelopes.response(id, error, message == null ? "" : message, body, payload.length), payload);
        } catch (IOException e) {
            if (!closed.get()) System.getLogger(getClass().getName()).log(System.Logger.Level.DEBUG, "RPC connection closed", e);
        } finally { sockets.remove(socket); }
    }
    @Override public RpcReply call(Peer peer, Op op, String bodyJson) throws IOException {
        if (closed.get()) throw new IOException("Network closed");
        if (!outgoing.tryAcquire()) throw new RpcFailure(ErrorCode.BUSY, "Too many outgoing connections");
        try { return callTracked(peer, op, bodyJson); } finally { outgoing.release(); }
    }
    private RpcReply callTracked(Peer peer, Op op, String bodyJson) throws IOException {
        UUID id = UUID.randomUUID(); Peer self = local.get();
        JsonObject request;
        try { request = Envelopes.request(id, op, self.id(), self.name(), self.port(), bodyJson); }
        catch (RuntimeException e) { throw new IOException("Invalid request body", e); }
        try (Socket socket = new Socket()) {
            if (!track(socket)) throw new IOException("Network closed");
            try {
                socket.connect(new InetSocketAddress(peer.host(), peer.port()), 3000);
                socket.setSoTimeout(op == Op.GET_MANIFEST ? 120_000 : 15_000);
                Frames.write(socket.getOutputStream(), request, new byte[0]);
                Frames.Frame frame = Frames.read(socket.getInputStream());
                Envelopes.Response response = Envelopes.response(frame, id, op);
                if (!response.ok()) throw new RpcFailure(response.error(), response.message());
                // HELLO identity is not trusted until its response has been checked by the caller.
                if (op != Op.HELLO) activity.accept(peer);
                return new RpcReply(response.body(), frame.payload());
            } finally { sockets.remove(socket); }
        }
    }
    private synchronized boolean track(Socket socket) {
        if (closed.get()) return false;
        sockets.add(socket);
        return true;
    }
    @Override public void close() {
        synchronized (this) {
            if (!closed.compareAndSet(false, true)) return;
            try { if (server != null) server.close(); } catch (IOException e) { System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Close listener", e); }
            for (Socket socket : sockets) try { socket.close(); } catch (IOException e) { System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Close socket", e); }
        }
        workers.shutdownNow();
        try { if (acceptor != null) acceptor.join(2000); workers.awaitTermination(2, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
