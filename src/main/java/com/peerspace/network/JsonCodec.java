package com.peerspace.network;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.peerspace.contract.Contracts.Codec;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.UUID;

/** Shared wire JSON configuration. Local paths are never a valid wire value. */
final class JsonCodec implements Codec {
    private final Gson gson = new GsonBuilder().serializeNulls()
            .registerTypeHierarchyAdapter(Path.class, (JsonSerializer<Path>) (value, type, context) -> {
                throw new JsonParseException("Local Path cannot be encoded on the wire");
            }).create();

    @Override public String encode(Object value) {
        JsonElement tree = gson.toJsonTree(value);
        if (!tree.isJsonObject()) throw new JsonParseException("JSON body must be an object");
        return gson.toJson(tree);
    }

    @Override public <T> T decode(String json, Class<T> type) {
        return gson.fromJson(object(json), type);
    }

    static JsonObject object(String json) {
        try {
            JsonReader reader = new JsonReader(new StringReader(json));
            reader.setStrictness(Strictness.STRICT);
            JsonElement element = JsonParser.parseReader(reader);
            if (!element.isJsonObject() || reader.peek() != JsonToken.END_DOCUMENT)
                throw new JsonParseException("Expected one JSON object");
            return element.getAsJsonObject();
        } catch (java.io.IOException | IllegalStateException e) {
            throw new JsonParseException("Invalid JSON object", e);
        }
    }

    static UUID uuid(String value) {
        UUID id = UUID.fromString(value);
        if (!id.toString().equals(value)) throw new IllegalArgumentException("Non-canonical UUID");
        return id;
    }
}
