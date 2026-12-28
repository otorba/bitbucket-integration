package reviews;

import com.google.gson.JsonObject;
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor;
import org.intellij.markdown.html.HtmlGenerator;
import org.intellij.markdown.parser.MarkdownParser;
import org.jsoup.Jsoup;
import static org.jsoup.nodes.Entities.escape;
import org.jsoup.safety.Safelist;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.CancellationException;
import static reviews.Pull.*;

final class Presentation {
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
        return Jsoup.clean(html, SAFE);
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

    static String flags(Pull p) {
        var flags = new StringJoiner("   ·   ");
        if (p.filesSinceReview != null) {
            int count = p.filesSinceReview;
            flags.add(count == COUNT_UNAVAILABLE ? "Count unavailable" :
                count == 1 ? "1 file since review" : count + " files since review");
        } else if (p.newCommits) flags.add("Counting files…");
        if (p.pinned) flags.add("Pinned");
        if (p.draft) flags.add("Draft");
        if (p.approved) flags.add("Approved");
        else if (p.reviewed) flags.add("Reviewed");
        else if ("NEEDS_WORK".equals(str(p.mine, "status"))) flags.add("Needs work");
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

    static List<String> discussion(List<JsonObject> threads) {
        var result = new ArrayList<String>(threads.size());
        for (var thread : threads) {
            var html = new StringBuilder();
            appendComment(html, thread);
            result.add(html.toString());
        }
        return result;
    }

    // Only plugin controls create links. Markdown and metadata are untrusted.
    static String threadHtml(JsonObject thread, int index, String message, boolean inline) {
        var html = new StringBuilder();
        String path = location(thread);
        if (!inline && !path.isBlank()) html.append("<p><code>").append(escape(path)).append("</code></p>");
        if (inline && !object(thread, "anchor").has("line")) html.append("<p><b>File discussion</b></p>");
        html.append(message).append("<p><a href='reply/").append(index).append("'>Reply</a>");
        if (!inline && !path.isBlank()) html.append(" &nbsp; <a href='diff/").append(index).append("'>Show in diff</a>");
        if (!settled(thread)) html.append(" &nbsp; <a href='resolve/").append(index).append("'>Resolve</a>");
        else html.append(" &nbsp; Resolved");
        return html.append("</p>").toString();
    }

    private static void appendComment(StringBuilder html, JsonObject comment) {
        html.append("<p><b>").append(escape(str(object(comment, "author"), "displayName"))).append("</b>");
        if ("BLOCKER".equals(str(comment, "severity"))) html.append(" &nbsp; Task");
        html.append("</p>").append(fragment(str(comment, "text")));
        for (var reply : array(comment, "comments")) {
            html.append("<blockquote>");
            appendComment(html, reply.getAsJsonObject());
            html.append("</blockquote>");
        }
    }
}
