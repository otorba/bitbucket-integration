package reviews;

final class MarkdownChecks {
    static void run() throws Exception {
        formattedText();
        cancelPreview();
        trustedLinksOnly();
    }

    private static void formattedText() throws Exception {
        var html = Presentation.markdown("# Plan\n\n**text** <img src='http://invalid'> <script>alert(1)</script>");
        var emoji = Presentation.markdown(":robot: **:thumbsup:** :unknown: 👩🏽‍💻 `:robot:`");
        assert emoji.contains("🤖") && emoji.contains("<strong>👍</strong>") && emoji.contains(":unknown:")
            && emoji.contains("👩🏽‍💻") && emoji.contains("<code>:robot:</code>") : emoji;
        assert html.contains("<h1>Plan") && html.contains("<strong>text") && !html.contains("<img") && !html.contains("<script") : html;
    }

    private static void cancelPreview() throws Exception {
        Thread.currentThread().interrupt();
        try {
            Presentation.markdown("## Obsolete preview\n\n".repeat(1000));
            throw new AssertionError("Cancelled preview parsed the entire document");
        } catch (java.util.concurrent.CancellationException expected) {
            assert Thread.currentThread().isInterrupted();
        } finally {
            Thread.interrupted();
        }
    }

    private static void trustedLinksOnly() throws Exception {
        var comment = com.google.gson.JsonParser.parseString("""
            {"author":{"displayName":"<img src=x>"},"anchor":{"path":"<a href='resolve/1'>"},
             "text":"**hello** [link](reply/7) <a href='resolve/8'>click</a>"}
            """).getAsJsonObject();
        var message = new Presentation.Discussion(java.util.List.of(comment)).messages[0];
        var feed = Presentation.threadHtml(comment, 0, message, false, false);
        assert feed.contains("<strong>hello") && !feed.contains("<img") && feed.contains("react/0")
            && feed.split("<a ").length == 5 : feed;
        var inline = Presentation.threadHtml(comment, 0, message, true, false);
        assert !inline.contains("Show in diff") && inline.contains("File discussion");
    }
}
