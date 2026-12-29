package reviews.discussion;

import com.google.gson.JsonObject;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.ObjIntConsumer;
import java.util.regex.Pattern;
import static org.jsoup.nodes.Entities.escape;
import reviews.model.Change;
import static reviews.model.Json.*;

// One rendered model per review. The tab and the diff's inline threads share its HTML.
public final class Discussion {
    // A single line of words cannot introduce Markdown syntax or an HTML element.
    private static final Pattern WORDS = Pattern.compile("\\p{L}[\\p{L}\\p{N} ,!?]*+");

    private final List<JsonObject> threads;
    private final Map<String, List<Integer>> byPath = new HashMap<>();
    public final String[] messages;
    public final List<Reaction> reactions = new ArrayList<>();
    public final int closed;

    public Discussion(List<JsonObject> threads) {
        this.threads = threads;
        messages = new String[threads.size()];
        int count = 0;
        var html = new StringBuilder(128);
        for (int i = 0; i < threads.size(); i++) {
            var thread = threads.get(i);
            if (settled(thread)) count++;
            if (thread.get("anchor") instanceof JsonObject anchor) {
                String path = str(anchor, "path");
                if (!path.isEmpty()) byPath.computeIfAbsent(path, ignored -> new ArrayList<>(1)).add(i);
            }
            html.setLength(0);
            appendComment(html, thread, Integer.toString(i), i, reactions);
            messages[i] = html.toString();
        }
        closed = count;
    }

    public void forFile(Change file, boolean resolved, ObjIntConsumer<JsonObject> accept) {
        visit(file.path(), file, resolved, accept);
        if (!file.oldPath().equals(file.path())) visit(file.oldPath(), file, resolved, accept);
    }

    private void visit(String path, Change file, boolean resolved, ObjIntConsumer<JsonObject> accept) {
        var indices = byPath.get(path);
        if (indices == null) return;
        for (int i : indices) {
            var thread = threads.get(i);
            if (!resolved && settled(thread)) continue;
            var anchor = object(thread, "anchor");
            if (file.matches(anchor)) accept.accept(anchor, i);
        }
    }

    public static boolean settled(JsonObject thread) {
        return "true".equals(str(thread, "threadResolved")) || "RESOLVED".equals(str(thread, "state"));
    }

    public static String location(JsonObject thread) {
        var anchor = object(thread, "anchor");
        return str(anchor, "path") + (anchor.has("line") ? ":" + str(anchor, "line") : "");
    }

    // Only plugin controls create links. Markdown and metadata are untrusted.
    public static String threadHtml(JsonObject thread, int index, String message, boolean inline, boolean authored) {
        var html = new StringBuilder();
        var anchor = thread.get("anchor") instanceof JsonObject a ? a : null;
        boolean located = !inline && anchor != null && !str(anchor, "path").isBlank();
        if (located) html.append("<p><code>").append(escape(location(thread))).append("</code></p>");
        if (inline && !anchor.has("line")) html.append("<p><b>File discussion</b></p>");
        html.append(message).append("<p><a href='reply/").append(index).append("'>Reply</a>");
        if (located && !"true".equals(str(anchor, "orphaned"))
            && !(authored && "RANGE".equals(str(anchor, "diffType"))))
            html.append(" &nbsp; <a href='diff/").append(index).append("'>Show in diff</a>");
        if (settled(thread)) html.append(" &nbsp; Resolved");
        else if (!authored) html.append(" &nbsp; <a href='resolve/").append(index).append("'>Resolve</a>");
        return html.append("</p>").toString();
    }

    private static void appendComment(StringBuilder html, JsonObject comment, String path, int root, List<Reaction> reactions) {
        html.append("<p><b>").append(escape(str(object(comment, "author"), "displayName"))).append("</b>");
        if ("BLOCKER".equals(str(comment, "severity"))) html.append(" &nbsp; Task");
        html.append(" &nbsp; <a href='react/").append(path).append("'>React</a>");
        Reaction.forEach(comment, (code, group) -> {
            html.append(" &nbsp; ");
            if (Emoji.validShortcut(code)) {
                var reaction = new Reaction(reactions.size(), root, comment, code, group);
                reactions.add(reaction);
                html.append(reaction.html());
            } else html.append(escape(Emoji.glyph(code))).append(' ').append(array(group, "users").size());
        });
        html.append("</p>");
        String text = str(comment, "text");
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
        if (WORDS.matcher(text).matches()) html.append("<p>").append(escape(text)).append("</p>");
        else html.append(Markdown.fragment(text));
        int index = 0;
        for (var reply : array(comment, "comments")) {
            html.append("<blockquote>");
            appendComment(html, reply.getAsJsonObject(), path + "/" + index++, root, reactions);
            html.append("</blockquote>");
        }
    }
}
