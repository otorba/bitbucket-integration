package reviews;

import com.google.gson.JsonObject;
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor;
import org.intellij.markdown.html.HtmlGenerator;
import org.intellij.markdown.parser.MarkdownParser;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static reviews.Pull.*;

final class Presentation {
    private static final Safelist SAFE = new Safelist().addTags(
        "p", "h1", "h2", "h3", "h4", "h5", "h6", "pre", "code", "blockquote", "br",
        "em", "strong", "del", "b", "i", "s", "hr", "ul", "ol", "li", "table", "tr", "td", "th", "thead", "tbody");

    static String markdown(String source) {
        var flavor = new GFMFlavourDescriptor();
        var tree = new MarkdownParser(flavor, false, () -> {}).buildMarkdownTreeFromString(source);
        var html = new HtmlGenerator(source, tree, flavor, false)
            .generateHtml(new HtmlGenerator.DefaultTagRenderer((node, tag, attributes) -> attributes, false));
        return "<html><body>" + Jsoup.clean(html, SAFE) + "</body></html>";
    }

    static String due(Pull p) {
        if (p.due == null) return "No deadline";
        long days = ChronoUnit.DAYS.between(LocalDate.now(), p.due);
        return (days < 0 ? -days + "d overdue" : days == 0 ? "Due today" : days == 1 ? "Tomorrow" : "In " + days + "d")
            + " · " + p.due;
    }

    static boolean urgent(Pull p) {
        return !p.reviewed && !p.draft && !p.approved && p.due != null && !p.due.isAfter(LocalDate.now());
    }

    static String flags(Pull p) {
        var flags = new StringJoiner("   ·   ");
        if (p.pinned) flags.add("Pinned");
        if (p.draft) flags.add("Draft");
        if (p.approved) flags.add("Approved");
        else if (p.reviewed) flags.add("Reviewed");
        else if ("NEEDS_WORK".equals(str(p.mine, "status"))) flags.add("Needs work");
        if (p.newCommits) flags.add("New commits");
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

    static String discussion(JsonObject thread) {
        var text = new StringBuilder(location(thread)).append("\n\n");
        appendComment(text, thread);
        return text.toString();
    }

    private static void appendComment(StringBuilder text, JsonObject comment) {
        text.append(str(object(comment, "author"), "displayName"));
        if ("BLOCKER".equals(str(comment, "severity"))) text.append("   •   Task");
        text.append("\n").append(str(comment, "text")).append("\n\n");
        for (var reply : array(comment, "comments")) appendComment(text, reply.getAsJsonObject());
    }
}
