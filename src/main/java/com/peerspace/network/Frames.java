package com.peerspace.network;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.peerspace.contract.Contracts;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** Bounded framing primitives; envelope and operation rules must also be checked by callers. */
final class Frames {
    record Frame(JsonObject envelope, byte[] payload) {}

    static Frame read(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(stream);
        int length = in.readInt();
        if (length < 1 || length > Contracts.MAX_JSON_BYTES) throw new IOException("Invalid JSON length");
        byte[] json = new byte[length];
        in.readFully(json);
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(json)).toString();
            JsonObject envelope = JsonCodec.object(text);
            var value = envelope.get("payloadLength");
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                    || !value.toString().matches("0|[1-9][0-9]*")) throw new IOException("Invalid payload length");
            long payloadLength = Long.parseLong(value.toString());
            if (payloadLength > Contracts.BLOCK_BYTES) throw new IOException("Payload too large");
            byte[] payload = new byte[(int) payloadLength];
            in.readFully(payload);
            return new Frame(envelope, payload);
        } catch (JsonParseException | CharacterCodingException | NumberFormatException e) {
            throw new IOException("Invalid frame", e);
        }
    }

    static void write(OutputStream stream, JsonObject envelope, byte[] payload) throws IOException {
        byte[] json = envelope.toString().getBytes(StandardCharsets.UTF_8);
        if (json.length < 1 || json.length > Contracts.MAX_JSON_BYTES || payload.length > Contracts.BLOCK_BYTES)
            throw new IOException("Frame exceeds limits");
        var length = envelope.get("payloadLength");
        if (length == null || !length.isJsonPrimitive() || !length.getAsJsonPrimitive().isNumber()
                || !length.toString().equals(Integer.toString(payload.length)))
            throw new IOException("Payload length mismatch");
        DataOutputStream out = new DataOutputStream(stream);
        out.writeInt(json.length);
        out.write(json);
        out.write(payload);
        out.flush();
    }
    private Frames() {}
}
