package reviews;

import java.time.LocalDate;
import com.intellij.diff.util.Side;
import java.util.ArrayList;
import java.util.function.BiConsumer;

public class Checks {
    public static void main(String[] args) throws Exception {
        LocalDate day = LocalDate.of(2026, 12, 28);
        for (String text : new String[]{"**Deadline**\n28.12.26", "2026-12-28", "срок 28 декабря 2026",
                "Due: December 28, 2026", "```2020-01-01``` 28/12/2026", "01.01.2020\nDeadline: 28-12-26"}) {
            assert day.equals(Deadline.parse(text)) : text;
        }
        for (String text : new String[]{"31.02.2026", "v0.12.23", "02.03.2026 and 03.04.2026"}) {
            assert Deadline.parse(text) == null : text;
        }
        System.out.println("Deadline checks passed");
        var html = Presentation.markdown("# Plan\n\n**text** <img src='http://invalid'> <script>alert(1)</script>");
        assert html.contains("<h1>Plan") && html.contains("<strong>text") && !html.contains("<img") && !html.contains("<script") : html;
        Thread.currentThread().interrupt();
        try {
            Presentation.markdown("## Obsolete preview\n\n".repeat(1000));
            throw new AssertionError("Cancelled preview parsed the entire document");
        } catch (java.util.concurrent.CancellationException expected) {
            assert Thread.currentThread().isInterrupted();
        } finally {
            Thread.interrupted();
        }
        var comment = com.google.gson.JsonParser.parseString("""
            {"author":{"displayName":"<img src=x>"},"anchor":{"path":"<a href='resolve/1'>"},
             "text":"**hello** [link](reply/7) <a href='resolve/8'>click</a>"}
            """).getAsJsonObject();
        var message = Presentation.discussion(java.util.List.of(comment)).getFirst();
        var feed = Presentation.threadHtml(comment, 0, message, false);
        assert feed.contains("<strong>hello") && !feed.contains("<img") && feed.split("<a ").length == 4 : feed;
        var inline = Presentation.threadHtml(comment, 0, message, true);
        assert !inline.contains("Show in diff") && inline.contains("File discussion");
        var anchors = new ArrayList<String>();
        BiConsumer<Integer, String> compose = (line, kind) -> anchors.add(kind + ":" + line);
        assert ReviewDiff.sourceLine(2, 8, compose);
        assert ReviewDiff.sourceLine(-1, 0, compose);
        assert ReviewDiff.sourceLine(9, -1, compose);
        assert !ReviewDiff.sourceLine(-1, -1, compose);
        assert anchors.equals(java.util.List.of("CONTEXT:9", "ADDED:1", "REMOVED:10"));
        var rename = new Bitbucket.Change("MOVE", "new.txt", "old.txt", "", "head", "", false);
        var anchor = Pull.object(comment, "anchor");
        anchor.addProperty("path", "old.txt");
        assert !ReviewDiff.matches(rename, anchor);
        anchor.addProperty("fileType", "FROM");
        assert ReviewDiff.matches(rename, anchor) && ReviewDiff.side(rename, anchor) == Side.LEFT;
        anchor.addProperty("orphaned", true);
        assert !ReviewDiff.matches(rename, anchor);
        System.out.println("Source lines, renamed paths and inline links passed");
        new ServerChecks().run();
    }
}
