package com.peerspace.network;

import com.google.gson.*;
import com.peerspace.contract.Contracts.*;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import static com.peerspace.contract.Contracts.PROTOCOL_VERSION;

/** Validates wire envelopes before a handler sees them. */
final class Envelopes {
    record Request(UUID id, Op op, UUID fromId, String fromName, int replyPort, String body) {}
    record Response(UUID id, boolean ok, ErrorCode error, String message, String body) {}

    static JsonObject request(UUID id, Op op, UUID fromId, String name, int port, String body) {
        JsonObject j = new JsonObject();
        j.addProperty("v", PROTOCOL_VERSION); j.addProperty("requestId", id.toString());
        j.addProperty("op", op.name()); j.addProperty("fromId", fromId.toString());
        j.addProperty("fromName", name); j.addProperty("replyPort", port);
        j.addProperty("payloadLength", 0); j.add("body", JsonCodec.object(body));
        return j;
    }

    static JsonObject response(UUID id, ErrorCode error, String message, String body, int length) {
        JsonObject j = new JsonObject();
        j.addProperty("v", PROTOCOL_VERSION); j.addProperty("requestId", id.toString());
        j.addProperty("ok", error == null);
        if (error == null) j.add("error", JsonNull.INSTANCE); else j.addProperty("error", error.name());
        j.addProperty("message", message); j.addProperty("payloadLength", length);
        j.add("body", JsonCodec.object(body));
        return j;
    }

    static Request request(Frames.Frame frame) throws IOException {
        try {
            JsonObject j = frame.envelope();
            fields(j, Set.of("v", "requestId", "op", "fromId", "fromName", "replyPort", "payloadLength", "body"));
            version(j);
            UUID id = JsonCodec.uuid(string(j, "requestId"));
            Op op = Op.valueOf(string(j, "op"));
            UUID fromId = JsonCodec.uuid(string(j, "fromId"));
            String name = string(j, "fromName");
            int port = integer(j, "replyPort");
            if (name.isBlank() || name.chars().anyMatch(Character::isISOControl) || port < 1 || port > 65535 || frame.payload().length != 0)
                throw new IllegalArgumentException("Invalid sender or payload");
            return new Request(id, op, fromId, name, port, body(j));
        } catch (RuntimeException e) { throw new IOException("Invalid request envelope", e); }
    }

    static Response response(Frames.Frame frame, UUID expectedId, Op op) throws IOException {
        try {
            JsonObject j = frame.envelope();
            fields(j, Set.of("v", "requestId", "ok", "error", "message", "payloadLength", "body"));
            version(j);
            UUID id = JsonCodec.uuid(string(j, "requestId"));
            if (!id.equals(expectedId)) throw new IllegalArgumentException("Request ID mismatch");
            JsonElement okValue = j.get("ok");
            if (!okValue.isJsonPrimitive() || !okValue.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException("Invalid ok");
            boolean ok = okValue.getAsBoolean();
            JsonElement errorValue = j.get("error");
            ErrorCode error = errorValue.isJsonNull() ? null : ErrorCode.valueOf(string(j, "error"));
            if (ok != (error == null) || (!ok && frame.payload().length != 0)
                    || (frame.payload().length != 0 && op != Op.GET_BLOCK && op != Op.PREVIEW))
                throw new IllegalArgumentException("Invalid response status or payload");
            return new Response(id, ok, error, string(j, "message"), body(j));
        } catch (RuntimeException e) { throw new IOException("Invalid response envelope", e); }
    }

    private static void fields(JsonObject object, Set<String> expected) {
        if (!object.keySet().equals(expected)) throw new IllegalArgumentException("Unexpected or missing fields");
    }
    private static void version(JsonObject object) {
        if (integer(object, "v") != PROTOCOL_VERSION) throw new IllegalArgumentException("Protocol version mismatch");
    }
    private static int integer(JsonObject object, String key) {
        JsonElement e = object.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()
                || !e.toString().matches("0|[1-9][0-9]*")) throw new IllegalArgumentException("Invalid integer");
        return Integer.parseInt(e.toString());
    }
    private static String string(JsonObject object, String key) {
        JsonElement e = object.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Invalid string");
        return e.getAsString();
    }
    private static String body(JsonObject object) {
        JsonElement e = object.get("body");
        if (e == null || !e.isJsonObject()) throw new IllegalArgumentException("Invalid body");
        return e.toString();
    }
    private Envelopes() {}
}
