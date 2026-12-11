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
    private final StateStore store;
    private final ApprovalService approval;
    private final Codec codec;
    private final RpcClient rpc;
    private final ScheduledExecutorService timer;
    private final long approvalTimeoutMillis;
    private final Gson json = new GsonBuilder().serializeNulls().create();
    private final Map<UUID, Record> records = new HashMap<>();
    private final Map<UUID, ScheduledFuture<?>> expirations = new HashMap<>();
    private final Map<UUID, RuntimeException> decisionFailures = new HashMap<>();
    private final Map<UUID, Boolean> failedDecisions = new HashMap<>();
    private int pending;

    TextService(StateStore store, ApprovalService approval, Codec codec, RpcClient rpc, ScheduledExecutorService timer) {
        this(store, approval, codec, rpc, timer, TimeUnit.SECONDS.toMillis(60));
    }
    TextService(StateStore store, ApprovalService approval, Codec codec, RpcClient rpc, ScheduledExecutorService timer, long approvalTimeoutMillis) {
        this.store = store; this.approval = approval; this.codec = codec; this.rpc = rpc; this.timer = timer;
        if (approvalTimeoutMillis < 1) throw new IllegalArgumentException("Invalid approval timeout");
        this.approvalTimeoutMillis = approvalTimeoutMillis;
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
            if (decisionFailures.containsKey(id)) {
                finish(id, failedDecisions.getOrDefault(id, false));
                if (decisionFailures.containsKey(id)) throw new RpcFailure(ErrorCode.IO_ERROR, "Text decision persistence failed");
                previous = load(id);
            }
            if (previous.direction() != Direction.RECEIVE || !previous.peerId().equals(context.remote().id()) || !previous.text().equals(text))
                throw new RpcFailure(ErrorCode.CONFLICT, "Text ID already used");
            if (!previous.state().equals("PENDING")) safeHistory(previous);
            return decision(previous.state());
        }
        if (pending >= 128) throw new RpcFailure(ErrorCode.BUSY, "Too many pending approvals");
        Record record = new Record(id, context.remote().id(), context.remote().name(), text, Direction.RECEIVE, "PENDING", System.currentTimeMillis());
        store.put("net.text", id.toString(), json.toJson(record)); records.put(id, record); pending++;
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
        return decision(load(id).state());
    }
    synchronized RpcReply status(RpcContext context, String body) throws IOException {
        UUID id;
        try {
            JsonObject j = JsonCodec.object(body);
            if (!j.keySet().equals(Set.of("id")) || !j.get("id").isJsonPrimitive() || !j.get("id").getAsJsonPrimitive().isString()) throw new IllegalArgumentException();
            id = JsonCodec.uuid(j.get("id").getAsString());
        } catch (RuntimeException e) { throw new RpcFailure(ErrorCode.BAD_REQUEST, "Invalid text status"); }
        Record record = load(id);
        if (decisionFailures.containsKey(id)) {
            finish(id, failedDecisions.getOrDefault(id, false));
            if (decisionFailures.containsKey(id)) throw new RpcFailure(ErrorCode.IO_ERROR, "Text decision persistence failed");
            record = load(id);
        }
        if (record == null || record.direction() != Direction.RECEIVE || !record.peerId().equals(context.remote().id()))
            throw new RpcFailure(ErrorCode.NOT_FOUND, "Text request not found");
        if (!record.state().equals("PENDING")) safeHistory(record);
        return decision(record.state());
    }
    private synchronized void finish(UUID id, boolean accepted) {
        Record old = records.get(id);
        if (old == null || !old.state().equals("PENDING")) return;
        Record next = new Record(old.id(), old.peerId(), old.peerName(), old.text(), old.direction(), accepted ? "ACCEPTED" : "REJECTED", old.time());
        try {
            store.put("net.text", id.toString(), json.toJson(next)); records.remove(id); pending--;
            ScheduledFuture<?> expiration = expirations.remove(id);
            if (expiration != null) expiration.cancel(false);
            decisionFailures.remove(id);
            safeHistory(next);
        } catch (RuntimeException e) {
            decisionFailures.put(id, e);
            failedDecisions.put(id, accepted);
            ScheduledFuture<?> expiration = expirations.remove(id);
            if (expiration != null) expiration.cancel(false);
            System.getLogger(getClass().getName()).log(System.Logger.Level.ERROR, "Cannot persist text decision", e);
        }
    }
    boolean send(Peer target, String text, Callable<Peer> verify) throws Exception {
        Objects.requireNonNull(target); Objects.requireNonNull(target.id()); Objects.requireNonNull(target.name()); validateText(text);
        UUID id = UUID.randomUUID();
        Record record = new Record(id, target.id(), target.name(), text, Direction.SEND, "PENDING", System.currentTimeMillis());
        synchronized (this) { store.put("net.text", id.toString(), json.toJson(record)); records.put(id, record); }
        String state = "FAILED";
        // The deadline includes HELLO verification and reserves one ordinary 15-second read timeout.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        try {
            Peer confirmed = verify.call();
            boolean offered = false; IOException last = null;
            long pollDeadline = deadline - TimeUnit.SECONDS.toNanos(15);
            while (System.nanoTime() < pollDeadline) {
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
                Thread.sleep(1000);
            }
            if (last != null) throw last;
            state = "REJECTED"; return false;
        } finally {
            Record terminal = new Record(id, target.id(), target.name(), text, Direction.SEND, state, record.time());
            synchronized (this) { store.put("net.text", id.toString(), json.toJson(terminal)); records.remove(id); history(terminal); }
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
