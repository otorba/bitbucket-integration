package reviews.discussion;

import com.google.gson.*;
import java.util.function.BiConsumer;
import static org.jsoup.nodes.Entities.escape;
import static reviews.model.Json.*;
import static reviews.model.Pull.isUser;

// A reaction group on one comment or reply. The index matches its link in the rendered HTML.
public record Reaction(int index, int root, JsonObject comment, String code, JsonObject group) {
    public JsonArray users() { return group.getAsJsonArray("users"); }

    void apply(String me, int mine) {
        // A background tab load can still be weighing the original array for the cache.
        var updated = new JsonArray(users().size() + 1);
        updated.addAll(users());
        if (mine >= 0) updated.remove(mine);
        else {
            var user = new JsonObject();
            user.addProperty("name", me);
            updated.add(user);
        }
        group.add("users", updated);
    }

    String label() {
        return users().isEmpty() ? "" : Emoji.glyph(code) + " " + users().size();
    }

    String html() {
        return users().isEmpty() ? "" : "<a href='toggle/" + index + "' id='reaction-" + index + "'>" + label() + "</a>";
    }

    static void forEach(JsonObject comment, BiConsumer<String, JsonObject> accept) {
        if (!(comment.get("properties") instanceof JsonObject props) ||
            !(props.get("reactions") instanceof JsonArray reactions)) return;
        for (var item : reactions) {
            var reaction = item.getAsJsonObject();
            var users = array(reaction, "users");
            if (!users.isEmpty()) accept.accept(str(object(reaction, "emoticon"), "shortcut"), reaction);
        }
    }

    public static int indexOf(JsonArray users, String me) {
        for (int i = 0; i < users.size(); i++)
            if (isUser(users.get(i).getAsJsonObject(), me)) return i;
        return -1;
    }

    static String tooltip(JsonArray users, String me, String action) {
        var text = new StringBuilder("<html>");
        boolean mine = false;
        for (var entry : users) {
            var user = entry.getAsJsonObject();
            String name = str(user, "displayName");
            if (name.isBlank()) name = str(user, "name");
            if (name.isBlank()) name = str(user, "slug");
            text.append(escape(name));
            if (isUser(user, me)) {
                text.append(" (you)");
                mine = true;
            }
            text.append("<br>");
        }
        if (action == null) action = mine ? "Click to remove your reaction" : "Click to add your reaction";
        return text.append(action).append("</html>").toString();
    }
}
