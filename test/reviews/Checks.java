package reviews;

import java.time.LocalDate;
import com.intellij.diff.util.Side;
import java.util.ArrayList;
import java.util.function.BiConsumer;
import java.util.concurrent.*;

public class Checks {
    private static void activityTimer() {
        boolean[] ready = {true}, visible = {true}, alerts = {false};
        int[] checks = {0}, full = {0};
        var timer = new ActivityTimer(() -> ready[0], () -> visible[0], () -> alerts[0], () -> full[0]++, () -> checks[0]++);
        var tick = timer.getActionListeners()[0];
        assert timer.getDelay() == 30_000 : "Visible queue waits " + timer.getDelay() / 1000 + " seconds";
        tick.actionPerformed(null);
        assert checks[0] == 1 && full[0] == 0;
        ready[0] = false;
        tick.actionPerformed(null);
        assert checks[0] == 1 : "Overlapping check";
        ready[0] = true;
        visible[0] = false;
        tick.actionPerformed(null);
        assert checks[0] == 1 : "Polled hidden window with alerts disabled";
        alerts[0] = true;
        for (int i = 0; i < 5; i++) tick.actionPerformed(null);
        assert checks[0] == 2 : "Hidden alert frequency";
        visible[0] = true;
        for (int i = 0; i < 12; i++) tick.actionPerformed(null);
        assert full[0] == 1 && checks[0] == 13 : "Expected a full refresh at ten minutes";
        timer.failed();
        tick.actionPerformed(null);
        assert checks[0] == 13 : "No backoff after an error";
        tick.actionPerformed(null);
        assert checks[0] == 14;
        timer.failed();
        for (int i = 0; i < 3; i++) tick.actionPerformed(null);
        assert checks[0] == 14;
        tick.actionPerformed(null);
        assert checks[0] == 15;
        timer.succeeded(false);
        tick.actionPerformed(null);
        assert checks[0] == 16 : "Successful check did not restore normal timing";
    }

    private static void retention() throws Exception {
        var cache = new ReadCache<String, String>(2, 6, (key, value) -> value.length());
        cache.get("a", () -> "aaa");
        cache.get("b", () -> "bb");
        assert cache.peek("a").equals("aaa");
        cache.get("c", () -> "c");
        assert cache.peek("b") == null && cache.peek("a") != null : "Entry cap ignored recent use";
        cache.get("d", () -> "dddddd");
        assert cache.peek("a") == null && cache.peek("c") == null : "Weight limit exceeded";
        assert cache.get("huge", () -> "toolarge").equals("toolarge");
        assert cache.peek("huge") == null && cache.peek("d") != null;
        cache.limits(2, 0);
        assert cache.peek("d") == null;
        cache.limits(2, 6);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var late = pool.submit(() -> cache.get("a", () -> {
                started.countDown();
                release.await(5, TimeUnit.SECONDS);
                return "old";
            }));
            assert started.await(5, TimeUnit.SECONDS);
            cache.clear();
            cache.get("a", () -> "new");
            release.countDown();
            assert late.get().equals("old") && cache.peek("a").equals("new") : "Invalidated load replaced a new value";
            cache.replace("a", late.get(), "late");
            assert cache.peek("a").equals("new") : "Late tab replaced newer contents";
            cache.replace("a", cache.peek("a"), "toolarge");
            assert cache.peek("a") == null : "Tab data exceeded the payload budget";
        }
    }

    private static void reviewIcon() throws Exception {
        var xml = javax.xml.parsers.DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder();
        try (var descriptor = ReviewsWindow.class.getResourceAsStream("/META-INF/plugin.xml")) {
            var window = xml.parse(descriptor).getElementsByTagName("toolWindow").item(0);
            var icon = window.getAttributes().getNamedItem("icon").getNodeValue();
            assert icon.endsWith(".svg") : "Expected a distinct review icon, got " + icon;
            assert ReviewsWindow.class.getResource(icon.replace(".svg", "_dark.svg")) != null : "Missing dark icon";
            com.intellij.openapi.util.IconLoader.activate();
            var normal = com.intellij.openapi.util.IconLoader.getIcon(icon, ReviewsWindow.class);
            // Rider recolors the light SVG when the tool window gains focus.
            var focused = com.intellij.ui.icons.StrokeKt.toStrokeIcon(normal, java.awt.Color.WHITE);
            var image = new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            var graphics = image.createGraphics();
            focused.paintIcon(null, graphics, 0, 0);
            graphics.dispose();
            assert image.getRGB(8, 1) == java.awt.Color.WHITE.getRGB()
                : "Focused review icon stroke is " + Integer.toHexString(image.getRGB(8, 1));
        }
    }

    private static void authorBadge() {
        var original = com.intellij.openapi.util.IconLoader.getIcon("/icons/bitbucketReviews.svg", ReviewsWindow.class);
        var icons = new ArrayList<javax.swing.Icon>();
        var lifetime = com.intellij.openapi.util.Disposer.newDisposable();
        var type = com.intellij.openapi.wm.ToolWindow.class;
        var window = (com.intellij.openapi.wm.ToolWindow) java.lang.reflect.Proxy.newProxyInstance(
            type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> switch (method.getName()) {
                case "getIcon" -> original;
                case "setIcon" -> { icons.add((javax.swing.Icon)args[0]); yield null; }
                case "getDisposable" -> lifetime;
                default -> throw new AssertionError(method.getName());
            });
        var badge = new AuthorBadge();
        badge.attach(window);
        var one = new Pull(com.google.gson.JsonParser.parseString(ServerChecks.MINE).getAsJsonObject(), "alice");
        var two = new Pull(com.google.gson.JsonParser.parseString(ServerChecks.MINE.replace("42,", "43,")).getAsJsonObject(), "alice");
        var rows = java.util.Map.of(one.key, one, two.key, two);
        var quiet = new Bitbucket.AuthorCheck("alice", 1, rows, java.util.Map.of());
        badge.apply(quiet);
        assert icons.isEmpty();
        badge.apply(new Bitbucket.AuthorCheck("alice", 2, rows, java.util.Map.of(one.key, "First", two.key, "Second")));
        assert icons.size() == 1 && icons.getFirst() instanceof com.intellij.ui.BadgeIcon
            : "No badge before opening the tool window";
        var button = new javax.swing.JButton();
        badge.bind(window, button, key -> {}, () -> {});
        assert badge.current("", "alice").rows() == rows && badge.current("", "bob") == null;
        assert badge.current("other", "alice") == null && one.unreadComments && two.unreadComments;
        assert button.isVisible() && button.getText().contains("2");
        badge.dismiss(one.key);
        badge.apply(quiet);
        assert icons.size() == 1 && button.getText().contains("1") : "Lost the second unread PR";
        badge.apply(new Bitbucket.AuthorCheck("alice", 3, java.util.Map.of(one.key, one), java.util.Map.of()));
        assert icons.size() == 2 && icons.getLast() == original && !button.isVisible();
        com.intellij.openapi.util.Disposer.dispose(lifetime);
        badge.apply(new Bitbucket.AuthorCheck("alice", 4, rows, java.util.Map.of(one.key, "First")));
        assert icons.size() == 2 : "Updated a closed window";
    }

    public static void main(String[] args) throws Exception {
        reviewIcon();
        javax.swing.SwingUtilities.invokeAndWait(Checks::authorBadge);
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
        var emoji = Presentation.markdown(":robot: **:thumbsup:** :unknown: 👩🏽‍💻 `:robot:`");
        assert emoji.contains("🤖") && emoji.contains("<strong>👍</strong>") && emoji.contains(":unknown:")
            && emoji.contains("👩🏽‍💻") && emoji.contains("<code>:robot:</code>") : emoji;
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
        var message = new Presentation.Discussion(java.util.List.of(comment)).messages[0];
        var feed = Presentation.threadHtml(comment, 0, message, false, false);
        assert feed.contains("<strong>hello") && !feed.contains("<img") && feed.contains("react/0")
            && feed.split("<a ").length == 5 : feed;
        var inline = Presentation.threadHtml(comment, 0, message, true, false);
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
        assert !Presentation.threadHtml(comment, 0, message, false, true).contains("Show in diff");
        anchor.remove("orphaned");
        assert Presentation.threadHtml(comment, 0, message, false, true).contains("Show in diff");
        anchor.addProperty("diffType", "RANGE");
        assert !Presentation.threadHtml(comment, 0, message, false, true).contains("Show in diff");
        comment.remove("anchor");
        assert !Presentation.threadHtml(comment, 0, message, false, true).contains("Show in diff");
        class Threads extends ArrayList<com.google.gson.JsonObject> {
            int reads;
            @Override public com.google.gson.JsonObject get(int i) { reads++; return super.get(i); }
        }
        var threads = new Threads();
        for (int i = 0; i < 500; i++) {
            var thread = new com.google.gson.JsonObject();
            thread.addProperty("text", "Please check this change");
            var at = new com.google.gson.JsonObject();
            at.addProperty("path", switch (i) {
                case 0, 1 -> "new.txt";
                case 2, 3 -> "old.txt";
                default -> "file" + i;
            });
            if (i == 1) thread.addProperty("threadResolved", true);
            if (i == 2) at.addProperty("fileType", "FROM");
            thread.add("anchor", at);
            threads.add(thread);
        }
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long bytes = bean.getCurrentThreadAllocatedBytes();
        var discussion = new Presentation.Discussion(threads);
        threads.reads = 0;
        var found = new ArrayList<Integer>();
        discussion.forFile(rename, false, (at, index) -> found.add(index));
        assert found.equals(java.util.List.of(0, 2)) : found;
        System.out.printf(java.util.Locale.ROOT, "500 plain comments: %.2f MiB allocated, %d threads read for one diff%n",
            (bean.getCurrentThreadAllocatedBytes() - bytes) / 1048576.0, threads.reads);
        assert threads.reads <= 4 : "Diff scanned " + threads.reads + " threads for four candidate anchors";
        found.clear();
        discussion.forFile(rename, true, (at, index) -> found.add(index));
        assert found.equals(java.util.List.of(0, 1, 2)) && discussion.closed == 1;
        System.out.println("Source lines, renamed paths and inline links passed");
        activityTimer();
        retention();
        new ServerChecks().run();
    }
}
