package reviews.drafts;

import com.google.gson.*;
import com.intellij.ide.util.PropertiesComponent;
import java.io.IOException;
import java.util.*;
import reviews.bitbucket.Bitbucket;
import reviews.discussion.Discussion;
import reviews.model.Pull;
import static reviews.model.Json.*;
import static reviews.model.Pull.*;

public final class Drafts {
    public record Entry(String head, String base, JsonObject body) {
        public String text() { return str(body, "text"); }
        public boolean task() { return "BLOCKER".equals(str(body, "severity")); }

        public String target() {
            if (body.has("parent")) return "Reply to #" + str(object(body, "parent"), "id");
            if (!body.has("anchor")) return "General comment";
            var anchor = object(body, "anchor");
            String location = (Discussion.location(body) + "  " + str(anchor, "lineType")).strip();
            if (!"RANGE".equals(str(anchor, "diffType"))) return location;
            return location + "  ·  " + range(str(anchor, "fromHash"), str(anchor, "toHash"));
        }
    }

    private static final Gson JSON = new Gson();
    private static final Set<String> SENDING = new HashSet<>();
    private final PropertiesComponent prefs;
    private final String key, deliveryKey;
    private final Pull pull;
    private final List<Entry> items = new ArrayList<>();
    private String saved;
    private int delivery;

    public Drafts(PropertiesComponent prefs, String scope, Pull pull) {
        this.pull = pull;
        this.prefs = prefs;
        key = scope + "drafts." + pull.key;
        deliveryKey = key + ".delivery";
        synchronized (Drafts.class) {
            saved = prefs.getValue(key);
            if (saved != null) Collections.addAll(items, JSON.fromJson(saved, Entry[].class));
            delivery = prefs.getInt(deliveryKey, 0);
            skipDelivered();
        }
    }

    // Positive values count confirmed posts. A negative value marks an in-flight one-based index.
    private void skipDelivered() {
        items.subList(0, delivery < 0 ? -delivery - 1 : delivery).clear();
    }

    private void checkCurrent() {
        if (SENDING.contains(key) || !Objects.equals(saved, prefs.getValue(key)) || delivery != prefs.getInt(deliveryKey, 0))
            throw new IllegalStateException("Drafts changed in another window. Refresh and try again.");
    }

    private void update(Runnable change) {
        synchronized (Drafts.class) {
            checkCurrent();
            change.run();
            save();
        }
    }

    private void save() {
        saved = items.isEmpty() ? null : JSON.toJson(items);
        prefs.setValue(key, saved);
        checkpoint(delivery < 0 ? -1 : 0);
    }

    private void checkpoint(int value) {
        delivery = value;
        prefs.setValue(deliveryKey, value, 0);
    }

    public int size() {
        synchronized (Drafts.class) { return items.size(); }
    }

    public List<Entry> entries() {
        synchronized (Drafts.class) { return List.copyOf(items); }
    }

    public String warning(Entry entry) {
        if (delivery < 0 && items.getFirst() == entry)
            return "Check delivery in Bitbucket. Edit and save only if it was not posted.";
        if (!entry.head.equals(pull.head) || !entry.base.equals(pull.base))
            return "Older revision. Copy the text and recreate this draft on the current diff.";
        return "";
    }

    public String preview() {
        var result = new StringJoiner("");
        for (var entry : entries()) {
            if (result.length() > 0) result.add("\n\n");
            if (entry.task()) result.add("Blocking task  ·  ");
            result.add(entry.target()).add("\n").add(entry.text());
        }
        return result.toString();
    }

    public void submit(Bitbucket api) throws IOException, InterruptedException {
        synchronized (Drafts.class) {
            checkCurrent();
            for (var entry : items) {
                String problem = warning(entry);
                if (!problem.isEmpty()) throw new IllegalStateException(problem);
            }
            SENDING.add(key);
        }
        int start = delivery, confirmed = 0;
        try {
            for (var entry : items) {
                int next = start + confirmed + 1;
                api.comment(pull, entry.body, () -> checkpoint(-next));
                confirmed++;
                checkpoint(next);
            }
        } finally {
            synchronized (Drafts.class) {
                SENDING.remove(key);
                // Compact once even for long reviews. Keep the uncertain item at the front.
                items.subList(0, confirmed).clear();
                save();
            }
        }
    }

    public void add(JsonObject body) {
        update(() -> items.add(new Entry(pull.head, pull.base, body)));
    }

    public void edit(int index, String text, boolean task) {
        update(() -> {
            var old = items.get(index);
            var body = old.body.deepCopy();
            Bitbucket.message(body, text, task);
            items.set(index, new Entry(old.head, old.base, body));
            if (index == 0) delivery = 0;
        });
    }

    public void remove(int index) {
        update(() -> {
            items.remove(index);
            if (index == 0) delivery = 0;
        });
    }
}
