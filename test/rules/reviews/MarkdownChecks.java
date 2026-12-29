package reviews;

import reviews.discussion.Discussion;
import reviews.discussion.Markdown;

final class MarkdownChecks {
    static void run() throws Exception {
        whenRenderingUntrustedMarkdown_keepsFormattingAndDropsActiveContent();
        whenRenderingEmoji_preservesUnknownCodesAndCodeSpans();
        whenPreviewIsCancelled_preservesInterruptStatus();
        whenRenderingFeed_exposesOnlyTrustedActions();
        whenRenderingInline_omitsRedundantDiffLink();
    }

    private static void whenRenderingUntrustedMarkdown_keepsFormattingAndDropsActiveContent() throws Exception {
        // Arrange
        String source = "# Plan\n\n**text** <img src='http://invalid'> <script>alert(1)</script>";

        // Act
        var html = Markdown.markdown(source);

        // Assert
        assert html.contains("<h1>Plan") && html.contains("<strong>text") && !html.contains("<img") && !html.contains("<script") : html;
    }

    private static void whenRenderingEmoji_preservesUnknownCodesAndCodeSpans() throws Exception {
        // Arrange
        String source = ":robot: **:thumbsup:** :unknown: 👩🏽‍💻 `:robot:`";

        // Act
        var emoji = Markdown.markdown(source);

        // Assert
        assert emoji.contains("🤖") && emoji.contains("<strong>👍</strong>") && emoji.contains(":unknown:")
            && emoji.contains("👩🏽‍💻") && emoji.contains("<code>:robot:</code>") : emoji;
    }

    private static void whenPreviewIsCancelled_preservesInterruptStatus() throws Exception {
        try {
            // Arrange
            Thread.currentThread().interrupt();

            // Act
            Checks.rejection(java.util.concurrent.CancellationException.class,
                () -> Markdown.markdown("## Obsolete preview\n\n".repeat(1000)));

            // Assert
            assert Thread.currentThread().isInterrupted();
        } finally {
            Thread.interrupted();
        }
    }

    private static com.google.gson.JsonObject untrustedComment() {
        return com.google.gson.JsonParser.parseString("""
            {"author":{"displayName":"<img src=x>"},"anchor":{"path":"<a href='resolve/1'>"},
             "text":"**hello** [link](reply/7) <a href='resolve/8'>click</a>"}
            """).getAsJsonObject();
    }

    private static void whenRenderingFeed_exposesOnlyTrustedActions() throws Exception {
        // Arrange
        var comment = untrustedComment();
        var message = new Discussion(java.util.List.of(comment)).messages[0];

        // Act
        var feed = Discussion.threadHtml(comment, 0, message, false, false);

        // Assert
        assert feed.contains("<strong>hello") && !feed.contains("<img") && feed.contains("react/0")
            && feed.split("<a ").length == 5 : feed;
    }

    private static void whenRenderingInline_omitsRedundantDiffLink() throws Exception {
        // Arrange
        var comment = untrustedComment();
        var message = new Discussion(java.util.List.of(comment)).messages[0];

        // Act
        var inline = Discussion.threadHtml(comment, 0, message, true, false);

        // Assert
        assert !inline.contains("Show in diff") && inline.contains("File discussion");
    }
}
