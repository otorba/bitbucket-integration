package reviews;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor;
import org.intellij.markdown.html.HtmlGenerator;
import org.intellij.markdown.parser.MarkdownParser;
import org.jsoup.Jsoup;
import org.jsoup.nodes.TextNode;
import org.jsoup.safety.Cleaner;
import static org.jsoup.nodes.Entities.escape;
import org.jsoup.safety.Safelist;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.ObjIntConsumer;
import java.util.regex.Pattern;
import static reviews.Pull.*;

final class Presentation {
    // A single line of words cannot introduce Markdown syntax or an HTML element.
    private static final Pattern WORDS = Pattern.compile("\\p{L}[\\p{L}\\p{N} ,!?]*+");
    private static final Pattern EMOJI = Pattern.compile(":([a-z0-9_+-]{1,40}):");
    private static final Safelist SAFE = new Safelist().addTags(
        "p", "h1", "h2", "h3", "h4", "h5", "h6", "pre", "code", "blockquote", "br",
        "em", "strong", "del", "b", "i", "s", "hr", "ul", "ol", "li", "table", "tr", "td", "th", "thead", "tbody");

    static String markdown(String source) {
        return "<html><body>" + fragment(source) + "</body></html>";
    }

    private static String fragment(String source) {
        var flavor = new GFMFlavourDescriptor();
        var tree = new MarkdownParser(flavor, false, () -> {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
        }).buildMarkdownTreeFromString(source);
        var html = new HtmlGenerator(source, tree, flavor, false)
            .generateHtml(new HtmlGenerator.DefaultTagRenderer((node, tag, attributes) -> attributes, false));
        var body = new Cleaner(SAFE).clean(Jsoup.parseBodyFragment(html)).body();
        if (source.indexOf(':') >= 0 && EMOJI.matcher(source).find()) {
            body.forEachNode(node -> {
                if (!(node instanceof TextNode text) || text.getWholeText().indexOf(':') < 0) return;
                for (var parent = text.parent(); parent != null; parent = parent.parent()) {
                    if ("code".equals(parent.normalName()) || "pre".equals(parent.normalName())) return;
                }
                text.text(EMOJI.matcher(text.getWholeText()).replaceAll(m -> EmojiPicker.glyph(m.group(1))));
            });
        }
        return body.html();
    }

    static String shortHash(String hash) { return hash.substring(0, Math.min(8, hash.length())); }

    static String range(String from, String to) { return shortHash(from) + " → " + shortHash(to); }

    static String due(Pull p) {
        if (p.due == null) return "No deadline";
        long days = ChronoUnit.DAYS.between(LocalDate.now(), p.due);
        return days < 0 ? -days + "d overdue" : days == 0 ? "Due today" : days == 1 ? "Tomorrow" : "In " + days + "d";
    }

    static boolean urgent(Pull p) {
        return p.pending() && p.due != null && !p.due.isAfter(LocalDate.now());
    }

    static String openTasks(int count) {
        return count == 0 ? "" : count + (count == 1 ? " open task" : " open tasks");
    }

    static String flags(Pull p) {
        var flags = new StringJoiner("   ·   ");
        if (p.filesSinceReview != null) {
            int count = p.filesSinceReview;
            flags.add(count == COUNT_UNAVAILABLE ? "Count unavailable" :
                count == 1 ? "1 file since review" : count + " files since review");
        } else if (p.newCommits) flags.add("Counting files…");
        if (p.unreadComments) flags.add("New comments");
        if (p.authored) {
            flags.add(p.comments == 1 ? "1 comment" : p.comments + " comments");
            if (p.tasks > 0) flags.add(openTasks(p.tasks));
        }
        if (p.unreadCommits) flags.add("New commits");
        if (p.pinned) flags.add("Pinned");
        if (p.draft) flags.add("Draft");
        if (p.approved) flags.add("Approved");
        else if (p.reviewed) flags.add("Reviewed");
        else if ("NEEDS_WORK".equals(p.status)) flags.add("Needs work");
        if (p.lastCandidate && "Build passed".equals(p.build)) flags.add("Last reviewer");
        if (!p.priority.isBlank()) flags.add(p.priority);
        if (!p.qa.isBlank()) flags.add(p.qa);
        return flags.toString();
    }

    static boolean settled(JsonObject thread) {
        return "true".equals(str(thread, "threadResolved")) || "RESOLVED".equals(str(thread, "state"));
    }

    static String location(JsonObject thread) {
        var anchor = object(thread, "anchor");
        return str(anchor, "path") + (anchor.has("line") ? ":" + str(anchor, "line") : "");
    }

    record Reaction(int index, int root, JsonObject comment, String code, JsonObject group) {
        JsonArray users() { return group.getAsJsonArray("users"); }

        int toggle(Bitbucket client, Pull pull) throws java.io.IOException, InterruptedException {
            int mine = EmojiPicker.myIndex(users(), pull.me);
            client.react(pull, comment, code, mine >= 0);
            return mine;
        }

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
            return users().isEmpty() ? "" : EmojiPicker.glyph(code) + " " + users().size();
        }

        String html() {
            return users().isEmpty() ? "" : "<a href='toggle/" + index + "' id='reaction-" + index + "'>" + label() + "</a>";
        }

        String tooltip(String me) {
            var text = new StringBuilder("<html>");
            boolean mine = false;
            for (var entry : users()) {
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
            return text.append(mine ? "Click to remove your reaction" : "Click to add your reaction").append("</html>").toString();
        }
    }

    static final class Discussion {
        private final List<JsonObject> threads;
        private final Map<String, List<Integer>> byPath = new HashMap<>();
        final String[] messages;
        final List<Reaction> reactions = new ArrayList<>();
        final int closed;

        Discussion(List<JsonObject> threads) {
            this.threads = threads;
            messages = new String[threads.size()];
            int count = 0;
            for (int i = 0; i < threads.size(); i++) {
                var thread = threads.get(i);
                if (settled(thread)) count++;
                if (thread.get("anchor") instanceof JsonObject anchor) {
                    String path = str(anchor, "path");
                    if (!path.isEmpty()) byPath.computeIfAbsent(path, ignored -> new ArrayList<>(1)).add(i);
                }
                var html = new StringBuilder(128);
                appendComment(html, thread, Integer.toString(i), i, reactions);
                messages[i] = html.toString();
            }
            closed = count;
        }

        void forFile(Bitbucket.Change file, boolean resolved, ObjIntConsumer<JsonObject> accept) {
            visit(file.path(), file, resolved, accept);
            if (!file.oldPath().equals(file.path())) visit(file.oldPath(), file, resolved, accept);
        }

        private void visit(String path, Bitbucket.Change file, boolean resolved, ObjIntConsumer<JsonObject> accept) {
            var indices = byPath.get(path);
            if (indices == null) return;
            for (int i : indices) {
                var thread = threads.get(i);
                if (!resolved && settled(thread)) continue;
                var anchor = object(thread, "anchor");
                if (ReviewDiff.matches(file, anchor)) accept.accept(anchor, i);
            }
        }
    }

    // Only plugin controls create links. Markdown and metadata are untrusted.
    static String threadHtml(JsonObject thread, int index, String message, boolean inline, boolean authored) {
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
        EmojiPicker.forEachReaction(comment, (code, group) -> {
            html.append(" &nbsp; ");
            if (EmojiPicker.SHORTCUT.matcher(code).matches()) {
                var reaction = new Reaction(reactions.size(), root, comment, code, group);
                reactions.add(reaction);
                html.append(reaction.html());
            } else html.append(escape(EmojiPicker.glyph(code))).append(' ').append(array(group, "users").size());
        });
        html.append("</p>");
        String text = str(comment, "text");
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
        if (WORDS.matcher(text).matches()) html.append("<p>").append(escape(text)).append("</p>");
        else html.append(fragment(text));
        int index = 0;
        for (var reply : array(comment, "comments")) {
            html.append("<blockquote>");
            appendComment(html, reply.getAsJsonObject(), path + "/" + index++, root, reactions);
            html.append("</blockquote>");
        }
    }
}
