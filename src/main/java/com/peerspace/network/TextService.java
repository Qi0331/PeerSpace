package com.peerspace.network;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.peerspace.contract.Contracts.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import static com.peerspace.contract.Contracts.MAX_TEXT_BYTES;

/** Persists decisions before reporting them; approval never blocks a socket worker. */
final class TextService {
    private record Record(UUID id, UUID peerId, String peerName, String text, Direction direction, String state, long time) {}
    private record FailedDecision(boolean accepted, RuntimeException error) {}
    /** One ordinary RPC read timeout plus a small margin; the sender must outlive the receiver's expiry. */
    private static final long RPC_GRACE_MILLIS = TimeUnit.SECONDS.toMillis(20);
    private static final long POLL_MILLIS = TimeUnit.SECONDS.toMillis(1);
    private static final int MAX_PENDING = 128;
    private static final int MAX_FAILED = 256;
    private final StateStore store;
    private final ApprovalService approval;
    private final Codec codec;
    private final RpcClient rpc;
    private final ScheduledExecutorService timer;
    private final long approvalTimeoutMillis;
    private final long rpcGraceMillis;
    private final Gson json = new GsonBuilder().serializeNulls().create();
    private final Map<UUID, Record> records = new HashMap<>();
    private final Map<UUID, ScheduledFuture<?>> expirations = new HashMap<>();
    /** Persistence failures stay retryable, but are bounded so they cannot grow without limit. */
    private final Map<UUID, FailedDecision> failed = new LinkedHashMap<>(16, 0.75f, false) {
        @Override protected boolean removeEldestEntry(Map.Entry<UUID, FailedDecision> eldest) {
            return size() > MAX_FAILED;
        }
    };
    private int pending;

    TextService(StateStore store, ApprovalService approval, Codec codec, RpcClient rpc, ScheduledExecutorService timer) {
        this(store, approval, codec, rpc, timer, TimeUnit.SECONDS.toMillis(60), RPC_GRACE_MILLIS);
    }
    TextService(StateStore store, ApprovalService approval, Codec codec, RpcClient rpc, ScheduledExecutorService timer, long approvalTimeoutMillis) {
        this(store, approval, codec, rpc, timer, approvalTimeoutMillis, RPC_GRACE_MILLIS);
    }
    TextService(StateStore store, ApprovalService approval, Codec codec, RpcClient rpc, ScheduledExecutorService timer,
            long approvalTimeoutMillis, long rpcGraceMillis) {
        this.store = store; this.approval = approval; this.codec = codec; this.rpc = rpc; this.timer = timer;
        if (approvalTimeoutMillis < 1 || rpcGraceMillis < 0) throw new IllegalArgumentException("Invalid approval timeout");
        this.approvalTimeoutMillis = approvalTimeoutMillis;
        this.rpcGraceMillis = rpcGraceMillis;
        for (StoredEntry entry : store.list("net.text")) {
            Record record = json.fromJson(entry.json(), Record.class);
            if (record == null || record.id() == null || !entry.key().equals(record.id().toString())) throw new IllegalStateException("Invalid stored text record");
            if (record.state().equals("PENDING")) {
                record = new Record(record.id(), record.peerId(), record.peerName(), record.text(), record.direction(),
                        record.direction() == Direction.RECEIVE ? "REJECTED" : "FAILED", record.time());
                store.put("net.text", record.id().toString(), json.toJson(record));
            }
            safeHistory(record);
        }
    }
    synchronized RpcReply offer(RpcContext context, String body) throws IOException {
        JsonObject object;
        UUID id; String text;
        try {
            object = JsonCodec.object(body);
            if (!object.keySet().equals(Set.of("id", "text")) || !object.get("id").isJsonPrimitive()
                    || !object.get("id").getAsJsonPrimitive().isString() || !object.get("text").isJsonPrimitive()
                    || !object.get("text").getAsJsonPrimitive().isString()) throw new IllegalArgumentException();
            id = JsonCodec.uuid(object.get("id").getAsString()); text = object.get("text").getAsString(); validateText(text);
        } catch (RuntimeException e) { throw new RpcFailure(ErrorCode.BAD_REQUEST, "Invalid text offer"); }
        Record previous = load(id);
        if (previous != null) {
            // Authenticate the retry before touching persisted state. An invalid sender must not
            // trigger a decision write just by guessing a business UUID (A-04).
            if (previous.direction() != Direction.RECEIVE || !previous.peerId().equals(context.remote().id())
                    || !previous.text().equals(text))
                throw new RpcFailure(ErrorCode.CONFLICT, "Text ID already used");
            if (previous.state().equals("PENDING") && failed.containsKey(id)) {
                finish(id, failed.get(id).accepted());
                if (failed.containsKey(id)) throw new RpcFailure(ErrorCode.IO_ERROR, "Text decision persistence failed");
                previous = load(id);
            }
            if (previous == null) throw new RpcFailure(ErrorCode.INTERNAL_ERROR, "Text record disappeared");
            if (!previous.state().equals("PENDING")) safeHistory(previous);
            return decision(previous.state());
        }
        if (pending >= MAX_PENDING) throw new RpcFailure(ErrorCode.BUSY, "Too many pending approvals");
        Record record = new Record(id, context.remote().id(), context.remote().name(), text, Direction.RECEIVE, "PENDING", System.currentTimeMillis());
        try { store.put("net.text", id.toString(), json.toJson(record)); }
        catch (RuntimeException e) { throw new RpcFailure(ErrorCode.IO_ERROR, "Cannot persist text request"); }
        records.put(id, record); pending++;
        expirations.put(id, timer.schedule(() -> finish(id, false), approvalTimeoutMillis, TimeUnit.MILLISECONDS));
        try {
            approval.confirm(new Approval(record.peerId(), record.peerName(), "接收文本", text)).whenComplete((allowed, failure) -> {
                try { timer.execute(() -> finish(id, failure == null && Boolean.TRUE.equals(allowed))); }
                catch (RejectedExecutionException e) { System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Approval completion deferred to timeout", e); }
            });
        } catch (RuntimeException e) {
            System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Approval failed", e);
            finish(id, false);
        }
        Record current = load(id);
        if (current == null) throw new RpcFailure(ErrorCode.INTERNAL_ERROR, "Text request disappeared");
        return decision(current.state());
    }
    synchronized RpcReply status(RpcContext context, String body) throws IOException {
        UUID id;
        try {
            JsonObject j = JsonCodec.object(body);
            if (!j.keySet().equals(Set.of("id")) || !j.get("id").isJsonPrimitive() || !j.get("id").getAsJsonPrimitive().isString()) throw new IllegalArgumentException();
            id = JsonCodec.uuid(j.get("id").getAsString());
        } catch (RuntimeException e) { throw new RpcFailure(ErrorCode.BAD_REQUEST, "Invalid text status"); }
        Record record = load(id);
        if (record == null || record.direction() != Direction.RECEIVE || !record.peerId().equals(context.remote().id()))
            throw new RpcFailure(ErrorCode.NOT_FOUND, "Text request not found");
        if (record.state().equals("PENDING") && failed.containsKey(id)) {
            finish(id, failed.get(id).accepted());
            if (failed.containsKey(id)) throw new RpcFailure(ErrorCode.IO_ERROR, "Text decision persistence failed");
            record = load(id);
        }
        if (record == null) throw new RpcFailure(ErrorCode.INTERNAL_ERROR, "Text record disappeared");
        if (!record.state().equals("PENDING")) safeHistory(record);
        return decision(record.state());
    }
    private synchronized void finish(UUID id, boolean accepted) {
        Record old = load(id);
        if (old == null || !old.state().equals("PENDING")) { failed.remove(id); return; }
        Record next = new Record(old.id(), old.peerId(), old.peerName(), old.text(), old.direction(), accepted ? "ACCEPTED" : "REJECTED", old.time());
        try {
            // History first: an accepted text must never be reported without a persisted record (A-02).
            history(next);
            store.put("net.text", id.toString(), json.toJson(next));
            if (records.remove(id) != null) pending--;
            ScheduledFuture<?> expiration = expirations.remove(id);
            if (expiration != null) expiration.cancel(false);
            failed.remove(id);
        } catch (RuntimeException e) {
            failed.put(id, new FailedDecision(accepted, e));
            ScheduledFuture<?> expiration = expirations.remove(id);
            if (expiration != null) expiration.cancel(false);
            // Release the pending quota later even if the peer never retries, while keeping the
            // decision retryable for a bounded period (A-03).
            try { timer.schedule(() -> discard(id), approvalTimeoutMillis + rpcGraceMillis, TimeUnit.MILLISECONDS); }
            catch (RejectedExecutionException ignored) { /* shutting down */ }
            System.getLogger(getClass().getName()).log(System.Logger.Level.ERROR, "Cannot persist text decision", e);
        }
    }
    /** Drops an undecided in-memory record after repeated persistence failure; the store copy stays PENDING. */
    private synchronized void discard(UUID id) {
        if (records.remove(id) != null) pending--;
        expirations.remove(id);
    }
    boolean send(Peer target, String text, Callable<Peer> verify) throws Exception {
        Objects.requireNonNull(target); Objects.requireNonNull(target.id()); Objects.requireNonNull(target.name()); validateText(text);
        UUID id = UUID.randomUUID();
        Record record = new Record(id, target.id(), target.name(), text, Direction.SEND, "PENDING", System.currentTimeMillis());
        synchronized (this) {
            try { store.put("net.text", id.toString(), json.toJson(record)); }
            catch (RuntimeException e) { throw new IOException("Cannot persist outgoing text", e); }
            records.put(id, record);
        }
        String state = "FAILED";
        // The receiver expires the approval after approvalTimeoutMillis. The sender must keep
        // polling past that point, plus one ordinary read timeout, or it could report failure
        // while the receiver is still allowed to accept (A-01).
        long totalNanos = TimeUnit.MILLISECONDS.toNanos(approvalTimeoutMillis + rpcGraceMillis);
        long deadline = System.nanoTime() + totalNanos;
        try {
            Peer confirmed = verify.call();
            boolean offered = false; IOException last = null;
            while (System.nanoTime() < deadline) {
                try {
                    RpcReply reply = rpc.call(confirmed, offered ? Op.TEXT_STATUS : Op.TEXT_OFFER,
                            offered ? codec.encode(new IdRequest(id)) : codec.encode(new TextOffer(id, text)));
                    DecisionReply answer;
                    try {
                        JsonObject result = JsonCodec.object(reply.bodyJson());
                        if (!result.keySet().equals(Set.of("decision")) || !result.get("decision").isJsonPrimitive()
                                || !result.get("decision").getAsJsonPrimitive().isString()) throw new IllegalArgumentException();
                        answer = new DecisionReply(Decision.valueOf(result.get("decision").getAsString()));
                    } catch (RuntimeException e) { throw new IOException("Invalid text decision", e); }
                    offered = true; last = null;
                    if (answer.decision() != Decision.PENDING) { state = answer.decision().name(); return answer.decision() == Decision.ACCEPTED; }
                } catch (RpcFailure e) { throw e; }
                catch (IOException e) { last = e; }
                if (System.nanoTime() >= deadline) break;
                try { Thread.sleep(POLL_MILLIS); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Text send interrupted", e);
                }
            }
            if (last != null) throw last;
            state = "REJECTED"; return false;
        } finally {
            Record terminal = new Record(id, target.id(), target.name(), text, Direction.SEND, state, record.time());
            try {
                synchronized (this) { store.put("net.text", id.toString(), json.toJson(terminal)); records.remove(id); }
                history(terminal);
            } catch (RuntimeException e) {
                System.getLogger(getClass().getName()).log(System.Logger.Level.ERROR, "Cannot persist outgoing text result", e);
                throw new IOException("Cannot persist outgoing text result", e);
            }
        }
    }
    private Record load(UUID id) {
        Record pendingRecord = records.get(id);
        return pendingRecord != null ? pendingRecord : store.get("net.text", id.toString()).map(value -> json.fromJson(value, Record.class)).orElse(null);
    }
    private RpcReply decision(String state) { return new RpcReply(codec.encode(new DecisionReply(Decision.valueOf(state))), new byte[0]); }
    private void history(Record r) {
        store.upsertHistory(new HistoryItem(r.id(), HistoryKind.TEXT, r.direction(), r.peerId(), r.peerName(), "文本", r.state(), r.time(),
                r.text().getBytes(StandardCharsets.UTF_8).length, 0, r.text(), null));
    }
    private void safeHistory(Record record) {
        try { history(record); }
        catch (RuntimeException e) { System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Cannot persist text history", e); }
    }
    static void validateText(String text) {
        if (text == null || text.isEmpty() || !StandardCharsets.UTF_8.newEncoder().canEncode(text)
                || text.getBytes(StandardCharsets.UTF_8).length > MAX_TEXT_BYTES) throw new IllegalArgumentException("Invalid text encoding or length");
    }
}
