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
            JsonElement element = readValue(reader, 0);
            if (!element.isJsonObject() || reader.peek() != JsonToken.END_DOCUMENT)
                throw new JsonParseException("Expected one JSON object");
            return element.getAsJsonObject();
        } catch (java.io.IOException | IllegalStateException e) {
            throw new JsonParseException("Invalid JSON object", e);
        }
    }

    // Reject duplicate names: silently accepting the last value makes envelope validation ambiguous.
    private static JsonElement readValue(JsonReader reader, int depth) throws java.io.IOException {
        if (depth > 128) throw new JsonParseException("JSON nesting limit exceeded");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                JsonObject object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (object.has(name)) throw new JsonParseException("Duplicate JSON member: " + name);
                    object.add(name, readValue(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case BEGIN_ARRAY -> {
                JsonArray array = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) array.add(readValue(reader, depth + 1));
                reader.endArray();
                yield array;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> JsonParser.parseString(reader.nextString());
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NULL -> { reader.nextNull(); yield JsonNull.INSTANCE; }
            default -> throw new JsonParseException("Invalid JSON value");
        };
    }

    static UUID uuid(String value) {
        UUID id = UUID.fromString(value);
        if (!id.toString().equals(value)) throw new IllegalArgumentException("Non-canonical UUID");
        return id;
    }
}
