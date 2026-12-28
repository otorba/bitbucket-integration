package reviews;

import com.google.gson.*;
import com.intellij.ide.util.PropertiesComponent;
import java.util.*;
import static reviews.Pull.*;

final class Drafts {
    record Entry(String head, String base, JsonObject body) {
        String text() { return str(body, "text"); }
        boolean task() { return "BLOCKER".equals(str(body, "severity")); }

        String target() {
            if (body.has("parent")) return "Reply to #" + str(object(body, "parent"), "id");
            if (!body.has("anchor")) return "General comment";
            var anchor = object(body, "anchor");
            return Presentation.location(body) + "  " + str(anchor, "lineType");
        }
    }

    private static final Gson JSON = new Gson();
    private final PropertiesComponent prefs;
    private final String key;
    private String saved;
    private final Pull pull;
    private final List<Entry> items = new ArrayList<>();

    Drafts(PropertiesComponent prefs, String scope, Pull pull) {
        this.pull = pull;
        this.prefs = prefs;
        key = scope + "drafts." + pull.key;
        saved = prefs.getValue(key);
        if (saved != null) Collections.addAll(items, JSON.fromJson(saved, Entry[].class));
    }

    private void update(Runnable change) {
        synchronized (Drafts.class) {
            if (!Objects.equals(saved, prefs.getValue(key)))
                throw new IllegalStateException("Drafts changed in another window. Refresh and try again.");
            change.run();
            saved = items.isEmpty() ? null : JSON.toJson(items);
            prefs.setValue(key, saved);
        }
    }

    List<Entry> entries() { return List.copyOf(items); }

    void add(JsonObject body) {
        update(() -> items.add(new Entry(pull.head, pull.base, body)));
    }

    void edit(int index, String text, boolean task) {
        var old = items.get(index);
        var body = old.body.deepCopy();
        Bitbucket.message(body, text, task);
        update(() -> items.set(index, new Entry(old.head, old.base, body)));
    }

    void remove(int index) { update(() -> items.remove(index)); }
}
