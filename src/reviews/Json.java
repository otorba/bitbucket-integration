package reviews;

import com.google.gson.*;

// Bitbucket omits empty fields. Read absent values as empty.
final class Json {
    static JsonObject object(JsonObject o, String name) {
        return o.get(name) instanceof JsonObject value ? value : new JsonObject();
    }

    static JsonArray array(JsonObject o, String name) {
        return o.get(name) instanceof JsonArray value ? value : new JsonArray();
    }

    static String str(JsonObject o, String name) {
        return o.get(name) instanceof JsonPrimitive value ? value.getAsString() : "";
    }

    static int number(JsonObject o, String name) {
        var value = o.get(name);
        return value == null ? 0 : value.getAsInt();
    }
}
