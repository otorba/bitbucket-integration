package reviews;

import java.time.LocalDate;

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
        var comment = com.google.gson.JsonParser.parseString("""
            {"author":{"displayName":"<img src=x>"},"anchor":{"path":"<a href='resolve/1'>"},
             "text":"**hello** [link](reply/7) <a href='resolve/8'>click</a>"}
            """).getAsJsonObject();
        var feed = Presentation.discussion(java.util.List.of(comment)).getFirst();
        assert feed.contains("<strong>hello") && !feed.contains("<img") && feed.split("<a ").length == 4 : feed;
        new ServerChecks().run();
    }
}
