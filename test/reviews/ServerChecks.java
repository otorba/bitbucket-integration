package reviews;

import com.google.gson.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLDocument;
import static java.nio.charset.StandardCharsets.UTF_8;

final class ServerChecks {
    private static final String REQUEST = """
        {"id":42,"state":"OPEN","title":"Review plan","description":"Deadline: 12.02.2027","createdDate":1000,
         "fromRef":{"displayId":"topic/DEMO-123-plan","latestCommit":"head","repository":{"slug":"fork","project":{"key":"DEV"}}},
         "toRef":{"displayId":"train/blue","latestCommit":"target","repository":{"slug":"repo","project":{"key":"DEMO"}}},
         "author":{"user":{"displayName":"Alex"}},
         "reviewers":[{"user":{"name":"alice","slug":"alice-slug","displayName":"Alice"},"status":"UNAPPROVED","lastReviewedCommit":"old"},
                      {"user":{"name":"bob","slug":"bob"},"status":"APPROVED"}],
         "properties":{"commentCount":2,"openTaskCount":1}}
        """;
    private static final String CHANGE = """
        {"fromHash":"mergebase","toHash":"head","isLastPage":true,"values":[
         {"type":"MOVE","path":{"toString":"doc/new #1.md"},"srcPath":{"toString":"old.md"}},
         {"type":"ADD","path":{"toString":"plan.md"}},{"type":"DELETE","path":{"toString":"old.md"}}]}
        """;
    private static final String THREAD = """
        {"isLastPage":true,"values":[{"action":"COMMENTED","commentAction":"ADDED",
          "commentAnchor":{"path":"plan.md","line":2},"comment":{"id":17,"version":3,"text":"Question\\n\\n*[:sparkles: Generated note]*","author":{"displayName":"Bob"},
          "comments":[{"id":18,"text":"Yes :robot:","author":{"displayName":"Alice"},
            "properties":{"reactions":[
              {"emoticon":{"shortcut":"thumbsup","url":"https://invalid.example/icon"},"users":[{"name":"bob","displayName":"Bob <img src=x>"},{"slug":"ALICE"}]},
              {"emoticon":{"shortcut":"heart"},"users":[{"name":"bob"}]},
              {"emoticon":{"shortcut":"<img src=x>"},"users":[{"name":"bob"}]},
              {"emoticon":{"shortcut":"rocket"},"users":[{"name":"alice"}]}]}}]}}]}
        """;
    private volatile byte[] raw;
    private volatile int failAt;
    private volatile int rangeSize;
    private volatile String fullPage = CHANGE;
    private volatile String reviewedPage, nextReviewedPage;
    private volatile String rangeBase = "old";
    private volatile String dashboard = REQUEST;
    private volatile String authored = "", activities = THREAD;
    private volatile String current = REQUEST, who = "alice", jira = """
        [{"key":"DEMO-123","fields":{"issuetype":{"name":"Story"},"priority":{"name":"Critical"},"status":{"name":"In progress"}}}]
        """;
    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    private final List<JsonObject> writes = Collections.synchronizedList(new ArrayList<>());

    private void serve(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().toASCIIString();
        String method = exchange.getRequestMethod();
        calls.add(method + " " + path);
        String response;
        int status = 200;
        if (!"Bearer example".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            status = 401;
            response = "";
        } else if (!method.equals("GET")) {
            byte[] body = exchange.getRequestBody().readAllBytes();
            if (path.contains("/reactions/")) {
                if (body.length != 0) status = 400;
                writes.add(new JsonObject());
            } else writes.add(JsonParser.parseString(new String(body, UTF_8)).getAsJsonObject());
            if (writes.size() == failAt) status = 503;
            response = "{}";
        } else if (path.endsWith("/whoami")) response = "<html>Sign in</html>";
        else if (path.equals("/rest/api/1.0/projects?limit=1")) {
            if (who != null) exchange.getResponseHeaders().set("X-AUSERNAME", who);
            response = "{\"values\":[]}";
        }
        else if (path.contains("role=AUTHOR") && path.endsWith("start=0"))
            response = "{\"values\":[" + REQUEST + "],\"isLastPage\":false,\"nextPageStart\":73}";
        else if (path.contains("role=AUTHOR") && path.endsWith("start=73"))
            response = "{\"values\":[" + authored + "],\"isLastPage\":true}";
        else if (path.contains("/dashboard/") && path.endsWith("start=0"))
            response = "{\"values\":[" + dashboard + "],\"isLastPage\":false,\"nextPageStart\":73}";
        else if (path.contains("/dashboard/") && path.endsWith("start=73"))
            response = "{\"values\":[" + REQUEST.replace("\"alice\"", "\"other\"") + "],\"isLastPage\":true}";
        else if (path.contains("jira-integration")) response = jira;
        else if (path.contains("/stats/")) response = "{\"successful\":1,\"failed\":0,\"inProgress\":0}";
        else if (path.endsWith("/pull-requests/42")) response = current;
        else if (path.endsWith("/pull-requests/43")) response = REQUEST.replace("42,", "43,");
        else if (path.contains("/activities?")) response = activities;
        else if (path.contains("/commits?")) response = reviewedPage == null ? """
            {"values":[{"id":"head","displayId":"abc123","message":"Update plan","parents":[{"id":"old"}]}],"isLastPage":true}
            """ : """
            {"values":[{"id":"head","parents":[{"id":"feature"},{"id":"mergebase"}]},
              {"id":"feature","parents":[{"id":"old"}]},{"id":"old","parents":[{"id":"prior-base"}]}],"isLastPage":true}
            """;
        else if (path.contains("/DEV/repos/fork/compare/changes?from=old&to=mergebase&"))
            response = path.endsWith("&start=73") ? nextReviewedPage : reviewedPage;
        else if (path.contains("/changes?") && path.contains("changeScope=RANGE") &&
                 path.contains("sinceId=old") && path.contains("untilId=head")) response = rangePage(path);
        else if (path.contains("/changes?")) response = fullPage;
        else if (path.endsWith("/DEV/repos/fork/raw/old.md?at=old"))
            response = reviewedPage == null ? "last reviewed" : "after";
        else if (path.endsWith("/DEMO/repos/repo/raw/old.md?at=mergebase")) response = "before";
        else if (path.endsWith("/DEV/repos/fork/raw/doc/new%20%231.md?at=head")) response = "after";
        else if (path.endsWith("/DEV/repos/fork/raw/plan.md?at=head")) response = "# Plan";
        else { status = 404; response = ""; }
        byte[] bytes = raw != null && path.contains("/raw/") ? raw : response.getBytes(UTF_8);
        exchange.sendResponseHeaders(status, bytes == raw && bytes.length > (4 << 20) ? 0 : bytes.length);
        try (var out = exchange.getResponseBody()) { out.write(bytes); }
    }

    private String rangePage(String path) throws IOException {
        if (reviewedPage != null) return """
            {"fromHash":"old","toHash":"head","isLastPage":true,"values":[
                {"type":"MODIFY","path":{"toString":"popup.cs"}},
                {"type":"MODIFY","path":{"toString":"unrelated.wwu"}}]}
            """;
        if (rangeSize == 0) return """
                {"fromHash":"%s","toHash":"head","isLastPage":true,"values":[
                {"type":"MOVE","path":{"toString":"doc/new #1.md"},"srcPath":{"toString":"old.md"}}]}
                """.formatted(rangeBase);
        var query = java.util.regex.Pattern.compile("limit=(\\d+)&start=(\\d+)").matcher(path);
        if (!query.find()) throw new IOException("Missing pagination");
        int start = Integer.parseInt(query.group(2));
        int end = Math.min(rangeSize, start + Math.min(450, Integer.parseInt(query.group(1))));
        var values = new JsonArray();
        for (int i = start; i < end; i++) {
            var item = new JsonObject();
            item.addProperty("type", "ADD");
            var file = new JsonObject();
            file.addProperty("toString", "file-" + i);
            item.add("path", file);
            values.add(item);
        }
        return """
            {"fromHash":"old","toHash":"head","isLastPage":%s,"nextPageStart":%d,"values":%s}
            """.formatted(end == rangeSize, end, values);
    }

    static final String MINE = REQUEST.replace("\"displayName\":\"Alex\"", "\"slug\":\"ALICE\"")
        .replace("\"name\":\"alice\",\"slug\":\"alice-slug\"", "\"name\":\"casey\",\"slug\":\"casey\"");

    private void authorTabs(Bitbucket client, Pull p, List<Integer> order) throws Exception {
        int start = calls.size();
        var review = client.overview(p, 2);
        assert review.discussion().messages[0].contains("Question") && review.discussion().messages[0].contains("Yes");
        assert client.overview(p, 2) == review && calls.size() == start + 2 && calls.getLast().contains("/activities?")
            : "Author discussion requested unrelated data " + calls.subList(start, calls.size());

        var owner = new ReviewPanel[1];
        var requests = new ArrayList<Integer>();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var panel = owner[0] = new ReviewPanel(selected -> {}, (action, thread) -> {}, () -> {});
            panel.authored(Map.of(p.key, p), false);
            panel.openAuthor(p.key);
            panel.details(review.data(), review.data(), review.html(), review.discussion(), null);
            assert panel.tabs.getSelectedIndex() == 2 && panel.conversation.getText().contains("Question");
            panel.addPropertyChangeListener("loadTab", e -> requests.add((Integer) e.getNewValue()));
        });

        var panel = owner[0];
        var data = review.data();
        for (int tab : order) {
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                assert panel.tabs.isEnabledAt(tab) : panel.tabs.getTitleAt(tab) + " disabled on My PRs";
                panel.tabs.setSelectedIndex(tab);
                assert requests.size() == 1 && requests.getFirst() == tab : "Unexpected tab requests " + requests;
                if (tab == 1) assert panel.files.getRowCount() == 0;
                else assert panel.commits.getText().isEmpty();
            });
            // Follow the panel's request off the Swing thread, then deliver the real loopback result.
            int before = calls.size();
            var loaded = client.authorTab(data, requests.removeFirst());
            assert calls.size() == before + 2 && calls.getLast().contains(tab == 1 ? "/changes?" : "/commits?")
                : calls.subList(before, calls.size());
            if (tab == 1) assert loaded.commits() == data.commits();
            else assert loaded.files() == data.files();
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                panel.authorTab(loaded);
                assert panel.tabs.getSelectedIndex() == tab;
                if (tab == 3) {
                    assert panel.tabs.indexOfTab("Commits (1)") == 3 && panel.commits.getText().contains("Update plan");
                    return;
                }
                assert loaded.files().size() == 3 && loaded.from().equals("mergebase");
                assert panel.tabs.indexOfTab("Changes (3)") == 1 && panel.files.selectedFile() == loaded.files().getFirst();
                assert panel.diff.isEnabled() && panel.preview.isEnabled() && !panel.inline.isVisible() && !panel.since.isVisible();
                var inline = (javax.swing.JScrollPane) panel.inlineThread(loaded, 0);
                var body = ((javax.swing.JEditorPane) inline.getViewport().getView()).getText();
                assert body.contains("Reply") && !body.contains("Resolve");
            });
            data = loaded;
        }
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            panel.tabs.setSelectedIndex(1);
            assert panel.files.selectedFile() != null;
            panel.tabs.setSelectedIndex(3);
            assert panel.commits.getText().contains("Update plan");
            assert requests.isEmpty() : "Revisiting loaded tabs requested " + requests;
        });
        var warm = client.overview(p, 1);
        assert warm.data() == data && warm.discussion() == review.discussion() && warm.bytes() > review.bytes();
        assert calls.size() == start + 6 : "Reopening an authored PR reloaded its tabs";
    }

    private static HyperlinkEvent link(javax.swing.JEditorPane pane, String href) {
        var doc = (HTMLDocument) pane.getDocument();
        for (var link = doc.getIterator(HTML.Tag.A); link.isValid(); link.next()) {
            if (href.equals(link.getAttributes().getAttribute(HTML.Attribute.HREF)))
                return new HyperlinkEvent(pane, HyperlinkEvent.EventType.ACTIVATED, null, href,
                    doc.getCharacterElement(link.getStartOffset()));
        }
        throw new AssertionError("Missing discussion link " + href);
    }

    private static String hover(javax.swing.JEditorPane pane, String href) {
        pane.setSize(520, 800);
        var element = link(pane, href).getSourceElement();
        try {
            var box = pane.modelToView2D(element.getStartOffset());
            var move = new java.awt.event.MouseEvent(pane, java.awt.event.MouseEvent.MOUSE_MOVED,
                System.currentTimeMillis(), 0, (int) box.getX() + 2, (int) box.getCenterY(), 0, false);
            pane.dispatchEvent(move);
            return pane.getToolTipText(move);
        } catch (javax.swing.text.BadLocationException e) { throw new AssertionError(e); }
    }

    private void authorJump(Bitbucket client, Pull p) throws Exception {
        var review = client.overview(p, 2);
        var parent = review.data().threads().getFirst();
        var child = parent.getAsJsonArray("comments").get(0).getAsJsonObject();
        String message = review.discussion().messages[0];
        assert message.contains("👍 2") && message.contains("❤️ 1") && message.contains("🤖")
            && !message.contains("<img") && !message.contains("invalid.example") : message;
        var requests = new ArrayList<Integer>();
        var actions = new ArrayList<String>();
        var owner = new ReviewPanel[1];
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var panel = owner[0] = new ReviewPanel(selected -> {}, (action, thread) -> {
                assert thread == (action.equals("react") ? child : parent);
                actions.add(action);
            }, () -> {});
            panel.authored(Map.of(p.key, p), false);
            panel.openAuthor(p.key);
            panel.addPropertyChangeListener("loadTab", e -> requests.add((Integer) e.getNewValue()));
            panel.details(review.data(), review.data(), review.html(), review.discussion(), null);
            assert requests.isEmpty() && panel.full.files() == null;
            int before = calls.size();
            var tip = hover(panel.conversation, "toggle/0");
            assert tip != null && tip.contains("Bob &lt;img src=x&gt;") && tip.contains("ALICE (you)")
                && tip.contains("Click to remove") : tip;
            assert hover(panel.conversation, "react/0/0") == null;
            assert !message.contains("toggle/3") && !message.contains("ALICE");
            assert calls.size() == before && actions.isEmpty() && requests.isEmpty();
            panel.conversation.fireHyperlinkUpdate(link(panel.conversation, "react/0/0"));
            assert actions.equals(List.of("react")) && requests.isEmpty();
            actions.clear();
            var jump = link(panel.conversation, "diff/0");
            panel.conversation.fireHyperlinkUpdate(jump);
            panel.conversation.fireHyperlinkUpdate(jump);
            assert requests.equals(List.of(1)) && actions.isEmpty() : "Repeated click restarted the load";
        });
        int start = calls.size();
        var changes = client.authorTab(review.data(), requests.removeFirst());
        assert calls.size() == start + 2 && calls.getLast().contains("/changes?") && changes.commits() == null;
        var panel = owner[0];
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            panel.authorTab(changes);
            assert actions.equals(List.of("diff")) && panel.tabs.getSelectedIndex() == 2;
            var anchor = Pull.object(parent, "anchor");
            var target = panel.fileForAnchor(anchor);
            assert target == changes.files().get(1) && Pull.number(anchor, "line") == 2;
            assert ReviewDiff.side(target, anchor) == com.intellij.diff.util.Side.RIGHT;
            var old = JsonParser.parseString("""
                {"path":"old.md","fileType":"FROM","line":1}
                """).getAsJsonObject();
            assert panel.fileForAnchor(old) == changes.files().getFirst();
            old.addProperty("orphaned", true);
            assert panel.fileForAnchor(old) == null;
            assert panel.tabs.indexOfTab("Changes (3)") == 1;
            panel.conversation.fireHyperlinkUpdate(link(panel.conversation, "diff/0"));
            assert actions.equals(List.of("diff", "diff")) && requests.isEmpty();
            var inline = (javax.swing.JScrollPane) panel.inlineThread(changes, 0);
            var reader = (javax.swing.JEditorPane) inline.getViewport().getView();
            var tip = hover(reader, "toggle/1");
            assert tip != null && tip.contains("bob") && tip.contains("Click to add") : tip;
            var toggles = new ArrayList<Object>();
            panel.addPropertyChangeListener("toggleReaction", e -> toggles.add(e.getNewValue()));
            reader.fireHyperlinkUpdate(link(reader, "toggle/1"));
            assert toggles.size() == 1 && actions.size() == 2 : "One click should toggle without a picker";
            assert !reader.getText().contains("Show in diff") && !reader.getText().contains("Resolve");
            assert !reader.getText().contains(":sparkles:") && review.discussion().messages[0].contains("✨")
                : "Inline comment displayed literal :sparkles: instead of ✨";
            reader.fireHyperlinkUpdate(link(reader, "react/0/0"));
            assert actions.removeLast().equals("react");
            reader.fireHyperlinkUpdate(link(reader, "reply/0"));
            assert actions.equals(List.of("diff", "diff", "reply"));
            panel.queue.clearSelection();
            panel.openAuthor(p.key);
            panel.details(review.data(), review.data(), review.html(), review.discussion(), null);
            reader.fireHyperlinkUpdate(link(reader, "reply/0"));
            reader.fireHyperlinkUpdate(link(reader, "react/0/0"));
            reader.fireHyperlinkUpdate(link(reader, "toggle/0"));
            assert toggles.size() == 1 : "Stale diff toggled a reaction";
            var jump = link(panel.conversation, "diff/0");
            panel.conversation.fireHyperlinkUpdate(jump);
            panel.showError(new IOException("Temporary failure"));
            panel.conversation.fireHyperlinkUpdate(jump);
            assert requests.equals(List.of(1, 1)) : "Failed jump blocked retry";
            panel.tabs.setSelectedIndex(0);
            panel.authorTab(changes);
            assert actions.size() == 3 : "Stale reply or abandoned jump reached another view";
        });
    }

    private void toggleReactions(Bitbucket client, Pull p) throws Exception {
        var review = client.overview(p, 2);
        var owner = new ReviewPanel[1];
        var readers = new ArrayList<javax.swing.JEditorPane>();
        var toggles = new ArrayList<Presentation.Reaction>();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var panel = owner[0] = new ReviewPanel(selected -> {}, (action, thread) -> {
                throw new AssertionError("Unexpected " + action);
            }, () -> {});
            panel.authored(Map.of(p.key, p), false);
            panel.openAuthor(p.key);
            panel.details(review.data(), review.data(), review.html(), review.discussion(), null);
            panel.addPropertyChangeListener("toggleReaction", e -> toggles.add((Presentation.Reaction) e.getNewValue()));
            readers.add(panel.conversation);
            var inline = (javax.swing.JScrollPane) panel.inlineThread(review.data(), 0);
            readers.add((javax.swing.JEditorPane) inline.getViewport().getView());
        });
        int before = calls.size();
        for (int step = 0; step < 3; step++) {
            var source = readers.get(step % 2);
            String href = step == 2 ? "toggle/2" : "toggle/0";
            javax.swing.SwingUtilities.invokeAndWait(() -> source.fireHyperlinkUpdate(link(source, href)));
            assert toggles.size() == 1;
            var reaction = toggles.removeFirst();
            int mine = reaction.toggle(client, p);
            assert calls.size() == before + 3 && writes.size() == step + 1;
            before = calls.size();
            assert calls.getLast().startsWith(step == 1 ? "PUT " : "DELETE ") && calls.getLast().endsWith(
                "/comments/18/reactions/" + (step == 2 ? "rocket" : "thumbsup")) : calls.getLast();
            String label = step == 0 ? "👍 1" : "👍 2";
            boolean last = step == 2;
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                owner[0].reacted(reaction, mine);
                var message = review.discussion().messages[0];
                assert message.contains(label) && message.contains("toggle/2") != last : message;
                for (var reader : readers) {
                    var doc = reader.getDocument();
                    try {
                        String text = doc.getText(0, doc.getLength());
                        assert text.contains(label) && text.contains("🚀") != last : text;
                    } catch (javax.swing.text.BadLocationException e) { throw new AssertionError(e); }
                    hover(reader, "react/0/0");
                    var tip = hover(reader, "toggle/0");
                    assert tip != null && tip.contains("(you)") == label.endsWith("2") : tip;
                }
            });
        }
        assert client.cached(p) == null && calls.size() == before;
        writes.clear();
    }

    private void authorDiscussion(String host) throws Exception {
        current = MINE;
        try (var client = new Bitbucket(host, "example")) {
            authored = MINE;
            var mine = client.authored(null);
            var p = mine.rows().get("DEMO/repo#42");
            assert p.due == null && p.issue.isEmpty() : "Author polling parsed unused review metadata";
            authorJump(client, p);
            toggleReactions(client, p);
            client.clearCaches();
            authorTabs(client, p, List.of(3, 1));
            client.clearCaches();
            authorTabs(client, p, List.of(1, 3));
            var review = client.cached(p);
            assert client.file(review.data(), review.data().files().getFirst()).equals(new Bitbucket.FilePair("before", "after"));
            var parent = review.data().threads().getFirst();
            var assigned = new Pull(JsonParser.parseString(REQUEST.replace("42,", "73,")).getAsJsonObject(), "alice");
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var loads = new ArrayList<Pull>();
                var replies = new ArrayList<JsonObject>();
                var panel = new ReviewPanel(loads::add, (action, thread) -> {
                    assert action.equals("reply");
                    replies.add(thread);
                }, () -> {});
                panel.display(List.of(assigned));
                panel.authored(mine.rows(), false);
                assert panel.queue.getModel().getElementAt(0) == assigned;
                panel.filter.setSelectedItem("All assigned");
                panel.search.setText("73");
                panel.versions.setSelectedIndex(1);
                panel.openAuthor(p.key);
                var queues = (javax.swing.JTabbedPane) javax.swing.SwingUtilities.getAncestorOfClass(
                    javax.swing.JTabbedPane.class, panel.queue);
                assert queues != null && queues.indexOfTab("Assigned") == 0 && queues.indexOfTab("My PRs") == 1
                    : "My PRs is missing from the queue tabs";
                assert queues.getSelectedIndex() == 1 && !panel.filter.isVisible() && !panel.order.isVisible();
                for (int i = 0; i < panel.filter.getItemCount(); i++)
                    assert !"My PRs".equals(panel.filter.getItemAt(i));
                assert panel.search.getText().isEmpty() && panel.versions.getSelectedIndex() == 0;
                assert panel.queue.getSelectedValue() == p && panel.count.getText().equals("1 of 1 authored");
                assert panel.tabs.getSelectedIndex() == 2 && panel.pulls().equals(List.of(assigned));
                panel.details(review.data(), review.data(), review.html(), review.discussion(), null);
                assert !panel.approve.isEnabled() && !panel.needs.isEnabled() && !panel.mark.isEnabled();
                assert !panel.review.isVisible() && !panel.drafts.add.isVisible() && !panel.comment.isEnabled();
                assert panel.conversation.getText().contains("plan.md:2") && panel.conversation.getText().contains("Yes");
                var reply = link(panel.conversation, "reply/0");
                panel.conversation.fireHyperlinkUpdate(reply);
                assert !panel.conversation.getText().contains("resolve/") && replies.equals(List.of(parent));
                loads.clear();
                panel.display(List.of(assigned));
                panel.authored(mine.rows(), false);
                assert loads.isEmpty() && panel.full == review.data();
                panel.search.setText("42");
                queues.setSelectedIndex(0);
                assert panel.filter.isVisible() && panel.order.isVisible() && "All assigned".equals(panel.filter.getSelectedItem());
                assert panel.search.getText().equals("73") && panel.versions.getSelectedIndex() == 1;
                assert panel.queue.getModel().getElementAt(0) == assigned && panel.full == null;
                panel.conversation.fireHyperlinkUpdate(reply);
                assert replies.size() == 1;
                panel.queue.setSelectedIndex(0);
                assert panel.review.isVisible() && panel.tabs.isEnabledAt(1) && panel.drafts.add.isVisible();
                assert panel.inline.isVisible() && panel.since.isVisible();
                panel.filter.setSelectedItem("Awaiting me");
                queues.setSelectedIndex(1);
                assert panel.search.getText().equals("42") && panel.queue.getModel().getElementAt(0) == p;
            });
            try { client.vote(p, "APPROVED"); throw new AssertionError("Self vote"); }
            catch (IOException expected) {}
            try { client.resolve(p, parent); throw new AssertionError("Author resolved a thread"); }
            catch (IOException expected) {}
            try { client.comment(p, "general", false, null, null, 0, ""); throw new AssertionError("Non-reply"); }
            catch (IOException expected) {}
            var reply = parent.getAsJsonArray("comments").get(0).getAsJsonObject();
            client.react(p, reply, "thumbsup", false);
            String reaction = "/rest/comment-likes/latest/projects/DEMO/repos/repo/pull-requests/42/comments/18/reactions/thumbsup";
            assert calls.getLast().equals("PUT " + reaction) : "Missing reaction on reply: " + calls.getLast();
            assert client.cached(p) == null;
            client.react(p, reply, "thumbsup", true);
            assert calls.getLast().equals("DELETE " + reaction) && writes.size() == 2;
            writes.clear();
            for (var stale : List.of(REQUEST, MINE.replace("head", "new"), MINE.replace("target", "new"),
                    MINE.replace("OPEN", "MERGED"), MINE.replace("ALICE", "other"))) {
                current = stale;
                try { client.authorTab(review.data(), 3); throw new AssertionError("Loaded stale commits"); }
                catch (Bitbucket.ReviewChanged expected) {}
                try { client.comment(p, "reply", false, parent, null, 0, ""); throw new AssertionError("Stale reply"); }
                catch (Bitbucket.ReviewChanged expected) {}
                try { client.react(p, reply, "thumbsup", true); throw new AssertionError("Stale reaction"); }
                catch (Bitbucket.ReviewChanged expected) {}
            }
            current = MINE;
            who = "bob";
            try { client.react(p, parent, "heart", false); throw new AssertionError("Wrong account reaction"); }
            catch (IOException expected) { assert expected.getMessage().contains("Account changed"); }
            try { client.comment(p, "reply", false, parent, null, 0, ""); throw new AssertionError("Wrong account"); }
            catch (IOException expected) { assert expected.getMessage().contains("Account changed"); }
            who = "alice";
            assert writes.isEmpty();
            client.comment(p, "reply", false, parent, null, 0, "");
            assert calls.getLast().endsWith("/pull-requests/42/comments") && writes.size() == 1;
            assert writes.getFirst().getAsJsonObject("parent").get("id").getAsInt() == 17;
            assert client.cached(p) == null;
        } finally {
            current = REQUEST;
            authored = "";
            who = "alice";
            writes.clear();
        }
    }

    private void authorChecks(String host) throws Exception {
        var mine = MINE.replace("42,", "44,");
        String path = "/projects/DEMO/repos/repo/pull-requests/44";
        authored = mine + "," + mine.replace("\"repo\"", "\"second\"");
        try (var client = new Bitbucket(host, "example")) {
            var first = client.authored(null);
            assert first.incoming().isEmpty() : "Historical comments triggered a badge";
            assert first.rows().size() == 2 && first.rows().containsKey("DEMO/repo#44")
                : "Expected both authored PRs and no reviewer assignments: " + first.rows();
            // Warm record equality and HTTP handling before measuring recurring allocations.
            assert client.authored(first).rows() == first.rows();
            int start = calls.size();
            var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
            long allocated = bean.getCurrentThreadAllocatedBytes();
            var quiet = first;
            for (int i = 0; i < 10; i++) quiet = client.authored(quiet);
            long bytes = bean.getCurrentThreadAllocatedBytes() - allocated;
            System.out.printf(Locale.ROOT, "Quiet author check: %d reads, %.1f KiB allocated on client thread per check%n",
                (calls.size() - start) / 10, bytes / 10240.0);
            assert quiet.rows() == first.rows() && quiet.incoming().isEmpty() && calls.size() == start + 20;
            assert calls.subList(start, calls.size()).stream().allMatch(c -> c.startsWith("GET ") && c.contains("role=AUTHOR"));
            authored = authored.replace("head", "new-tip");
            var pushed = client.authored(quiet);
            assert pushed.incoming().isEmpty() && pushed.rows().get("DEMO/repo#44").head.equals("new-tip");
            authored = mine.replace("commentCount\":2", "commentCount\":3");
            String reply = """
                {"isLastPage":true,"values":[{"action":"COMMENTED","commentAction":"ADDED",
                "comment":{"createdDate":1000,"author":{"name":"bob"},"comments":[
                {"createdDate":%d,"author":{"name":"Alice"}}]}}]}
                """;
            activities = reply.formatted(quiet.started() + 1);
            var own = client.authored(quiet);
            assert own.incoming().isEmpty() && own.rows().size() == 1 : "Own reply or closed PR triggered badge";
            authored = authored.replace("commentCount\":3", "commentCount\":4");
            activities = reply.formatted(own.started() + 1).replace("Alice", "bob");
            start = calls.size();
            var changed = client.authored(own);
            assert changed.incoming().equals(Map.of("DEMO/repo#44", "DEMO/repo#44  Review plan")) : "Missed a reply on my PR";
            assert calls.size() == start + 3 && calls.getLast().contains(path + "/activities?");
            var repeat = client.authored(changed);
            assert repeat.incoming().isEmpty() : "Repeated the same comment";
            assert repeat.rows() == changed.rows() : "Quiet poll replaced the dashboard";
            var row = repeat.rows().get("DEMO/repo#44");
            assert row.authored && row.description.isEmpty() && row.participants.isEmpty() && !row.pending();
            authored = mine.replace("commentCount\":2", "commentCount\":0").replace("openTaskCount\":1", "openTaskCount\":2");
            var tasks = client.authored(repeat).rows().get(row.key);
            assert Presentation.flags(tasks).equals("0 comments   ·   2 open tasks") : Presentation.flags(tasks);
            assert Presentation.flags(row).contains("4 comments   ·   1 open task") : Presentation.flags(row);
            authored = mine.replace("OPEN", "MERGED");
            assert client.authored(changed).rows().isEmpty();
        } finally {
            activities = THREAD;
            authored = "";
        }
    }

    private void activityChecks(String host) throws Exception {
        String second = REQUEST.replace("42,", "43,");
        dashboard = REQUEST + "," + second;
        try (var client = new Bitbucket(host, "example")) {
            var queue = client.inbox().pulls();
            var first = queue.getFirst();
            var other = queue.getLast();
            var cached = client.overview(first, 1);
            var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
            long allocated = bean.getCurrentThreadAllocatedBytes();
            int start = calls.size();
            var update = client.inbox(queue);
            System.out.printf(Locale.ROOT, "Quiet two-page check: %d reads, %.1f KiB allocated on client thread%n",
                calls.size() - start, (bean.getCurrentThreadAllocatedBytes() - allocated) / 1024.0);
            assert calls.size() == start + 2 : "Quiet check fetched extra data: " + calls.subList(start, calls.size());
            assert update == null && client.fresh(cached, first) : "Quiet check reset the review";
            dashboard = second + "," + REQUEST;
            assert client.inbox(queue) == null : "Row ordering is not new activity";
            current = REQUEST.replace("commentCount\":2", "commentCount\":3");
            dashboard = current + "," + second;
            start = calls.size();
            var changed = client.inbox(queue).pulls();
            assert changed.getLast() == other : "Replaced an unrelated review";
            assert changed.getFirst().priority.equals(first.priority) && changed.getFirst().build.equals(first.build);
            assert calls.size() - start <= 3 : "Comment check reloaded builds or Jira";
            start = calls.size();
            var updated = client.overview(changed.getFirst(), 2);
            assert updated != cached && updated.data().files() == cached.data().files();
            assert calls.size() - start == 3 : "New comments must bypass the TTL and reuse commits and files";
            assert client.inbox(changed) == null;
            dashboard = current.replace("head", "new-tip") + "," + second;
            var pushed = client.inbox(changed).pulls();
            assert pushed.getFirst().head.equals("new-tip") && client.cached(pushed.getFirst()) == null;
            assert pushed.getLast() == other;
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var loads = new ArrayList<Pull>();
                var panel = new ReviewPanel(loads::add, (action, thread) -> {}, () -> {});
                panel.display(queue);
                panel.queue.setSelectedValue(other, false);
                loads.clear();
                panel.display(changed);
                assert loads.isEmpty() : "New comment on another PR restarted the selected review";
                assert Presentation.flags(changed.getFirst()).contains("New comments") : "No new comment indicator";
                panel.display(pushed);
                var flags = Presentation.flags(pushed.getFirst());
                assert flags.contains("New comments") && flags.contains("New commits") : flags;
                panel.queue.setSelectedValue(changed.getLast(), false);
                panel.display(changed);
                panel.queue.setSelectedValue(changed.getFirst(), false);
                panel.details(updated.data(), updated.data(), updated.html(), updated.discussion(), null);
                panel.tabs.setSelectedIndex(2);
                assert !Presentation.flags(changed.getFirst()).contains("New comments");
            });
            dashboard = second;
            assert client.inbox(pushed).pulls().equals(List.of(other));
        } finally {
            current = dashboard = REQUEST;
        }
    }

    private void changedDuringSelection(String host) throws Exception {
        try (var client = new Bitbucket(host, "example")) {
            var queue = client.inbox().pulls();
            var loads = new ArrayList<Pull>();
            var refreshes = new java.util.concurrent.atomic.AtomicInteger();
            var owner = new ReviewPanel[1];
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = owner[0] = new ReviewPanel(loads::add, (action, thread) -> {}, () -> {});
                panel.display(queue);
                panel.queue.setSelectedIndex(0);
            });
            var panel = owner[0];
            var old = loads.getLast();
            current = REQUEST.replace("target", "updated-target");
            int start = calls.size();
            try { client.overview(old, 1); throw new AssertionError("Displayed the obsolete target"); }
            catch (IOException mismatch) {
                javax.swing.SwingUtilities.invokeAndWait(() -> panel.loadFailed(mismatch, refreshes::incrementAndGet));
            }
            assert refreshes.get() == 1 : "Target moved but the queue requested " + refreshes + " refreshes";
            assert calls.size() == start + 1 && client.cached(old) == null;
            dashboard = current;
            var latest = client.inbox().pulls();
            javax.swing.SwingUtilities.invokeAndWait(() -> panel.display(latest, true));
            var selected = loads.getLast();
            assert old.key.equals(selected.key) && selected.base.equals("updated-target");
            var result = client.overview(selected, 1);
            assert result.data().pull().sameComparison(selected) && client.cached(selected) == result;
            // The server can advance again while the refreshed row is opening.
            var rows = client.inbox().pulls();
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                panel.display(rows);
                panel.details(result.data(), result.data(), result.html(), result.discussion(), null);
            });
            current = REQUEST.replace("target", "second-update");
            for (int attempt = 0; attempt < 2; attempt++) {
                try { client.overview(loads.getLast(), 1); throw new AssertionError("Used stale details"); }
                catch (IOException mismatch) {
                    javax.swing.SwingUtilities.invokeAndWait(() -> panel.loadFailed(mismatch, refreshes::incrementAndGet));
                }
                assert refreshes.get() == 2 : "Repeated mismatch started a refresh loop";
                assert panel.full == null && !panel.approve.isEnabled();
                if (attempt == 0) {
                    var stale = client.inbox().pulls();
                    javax.swing.SwingUtilities.invokeAndWait(() -> panel.display(stale, true));
                }
            }
            assert panel.status.getText().contains("changed");
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                panel.display(rows);
                panel.loadFailed(new IOException("Connection lost"), refreshes::incrementAndGet);
                assert panel.status.getText().equals("Connection lost") && refreshes.get() == 2;
            });
            current = dashboard = REQUEST.replace("OPEN", "MERGED");
            try { client.overview(loads.getLast(), 1); throw new AssertionError("Opened a merged PR"); }
            catch (IOException mismatch) {
                javax.swing.SwingUtilities.invokeAndWait(() -> panel.loadFailed(mismatch, refreshes::incrementAndGet));
            }
            assert refreshes.get() == 3;
            var remaining = client.inbox().pulls();
            javax.swing.SwingUtilities.invokeAndWait(() -> panel.display(remaining, true));
            assert loads.getLast() == null && panel.pulls().isEmpty();
            assert calls.subList(start, calls.size()).stream().allMatch(call -> call.startsWith("GET "));
            System.out.println("Automatic queue refresh, one retry, stale controls and removed PR checks passed");
        } finally {
            current = dashboard = REQUEST;
        }
    }

    private void revisit(String host) throws Exception {
        dashboard = REQUEST + "," + REQUEST.replace("42,", "43,");
        try (var client = new Bitbucket(host, "example")) {
            var pulls = client.inbox().pulls();
            int start = calls.size();
            Bitbucket.Overview first;
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var other = pool.submit(() -> client.overview(pulls.getFirst(), 2));
                first = client.overview(pulls.getFirst(), 0);
                assert first == other.get() : "Concurrent opens loaded separate reviews";
            }
            client.overview(pulls.getLast(), 1);
            var again = client.overview(pulls.getFirst(), 2);
            int reads = calls.size() - start;
            System.out.println("A → B → A detail requests: " + reads);
            assert reads == 10 : "Returning to the first review made " + (reads - 10) + " extra requests";
            javax.swing.SwingUtilities.invokeAndWait(() -> switchReviews(client, pulls));
            assert calls.size() - start == reads;
            assert again == first : "Repeated Markdown and discussion preparation";
            assert client.cached(pulls.getFirst()) == first && client.fresh(first, pulls.getFirst());
            for (var edit : List.of(REQUEST.replace("head", "new"), REQUEST.replace("target", "other"),
                    REQUEST.replace("old", "newReview"), REQUEST.replace("UNAPPROVED", "APPROVED"),
                    REQUEST.replace("fork", "otherFork"))) {
                assert client.cached(new Pull(JsonParser.parseString(edit).getAsJsonObject(), "alice")) == null;
            }
            assert client.cached(new Pull(JsonParser.parseString(REQUEST).getAsJsonObject(), "bob")) == null;
            var refreshed = client.inbox().pulls().getFirst();
            assert client.cached(refreshed) == first && !client.fresh(first, refreshed);
            start = calls.size();
            var update = client.overview(refreshed, 0);
            assert calls.size() - start == 3 : "Refresh should only check the PR, discussion and build";
            assert first.data().files() == update.data().files() && first.data().commits() == update.data().commits();
            failAt = 1;
            try { client.comment(refreshed, "loopback", false, null, null, 0, ""); throw new AssertionError(); }
            catch (IOException expected) { assert expected.getMessage().contains("503"); }
            assert client.cached(refreshed) == null : "Uncertain post left stale discussion";
            assert client.cached(pulls.getLast()) != null : "A write evicted an unrelated PR";
            client.overview(refreshed, 0);
            client.comment(refreshed, "loopback", false, null, null, 0, "");
            assert client.cached(refreshed) == null : "Posted comment left stale discussion";
        } finally {
            dashboard = REQUEST;
            failAt = 0;
            writes.clear();
        }
    }

    private static void switchReviews(Bitbucket client, List<Pull> pulls) {
        var owner = new ReviewPanel[1];
        var panel = owner[0] = new ReviewPanel(p -> {
            if (p == null) return;
            var review = client.cached(p);
            owner[0].details(review.data(), owner[0].initial(client, review.data()), review.html(), review.discussion(), null);
        }, (action, thread) -> {}, () -> {});
        panel.display(pulls);
        panel.queue.setSelectedIndex(0);
        panel.tabs.setSelectedIndex(1);
        var file = panel.full.files().get(1);
        panel.files.select(file);
        panel.files.collapseRow(0);
        panel.resolved.setSelected(true);
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long bytes = bean.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        for (int i = 0; i < 10; i++) {
            panel.queue.setSelectedIndex(1);
            panel.tabs.setSelectedIndex(3);
            panel.resolved.setSelected(false);
            panel.queue.setSelectedIndex(0);
            if (i == 0) System.out.printf(Locale.ROOT, "First warm pair %.1f ms%n", (System.nanoTime() - start) / 1e6);
            assert panel.tabs.getSelectedIndex() == 1 : "Returning to Changes opened tab " + panel.tabs.getSelectedIndex();
            assert file.equals(panel.files.selectedFile()) && panel.files.isCollapsed(0) : "Lost file selection or expansion";
            assert panel.resolved.isSelected();
        }
        System.out.printf(Locale.ROOT, "20 warm switches averaged %.2f ms and %.3f MiB allocated per switch on EDT%n",
            (System.nanoTime() - start) / 20e6, (bean.getCurrentThreadAllocatedBytes() - bytes) / 20.0 / 1048576);
        panel.display(pulls);
        assert file.equals(panel.files.selectedFile()) && panel.files.isCollapsed(0);
        var model = panel.files.getModel();
        var current = panel.full;
        var updated = new Bitbucket.Details(current.pull(), current.from(), current.to(), current.files(),
            current.threads(), current.commits(), "Build failed", current.linearSinceReview());
        panel.details(updated, updated, "", panel.discussion, null);
        assert panel.files.getModel() == model : "Revalidation rebuilt an unchanged file tree";
        assert panel.selected.build().equals("Build failed");
    }

    private void reuseFiles(String host, Bitbucket.Details d) throws Exception {
        try (var client = new Bitbucket(host, "example")) {
            var move = d.files().getFirst();
            int start = calls.size();
            assert client.preview(d, move).equals("after");
            assert client.file(d, move).equals(new Bitbucket.FilePair("before", "after"));
            assert client.file(d, move).equals(new Bitbucket.FilePair("before", "after"));
            assert calls.size() - start == 2 : "Preview and two diffs downloaded " + (calls.size() - start) + " file bodies";
            start = calls.size();
            assert client.countSinceReview(d.pull()) == 1;
            var range = client.sinceReview(d, ignored -> {});
            assert client.sinceReview(d, ignored -> {}).files().equals(range.files());
            assert calls.size() - start == 2 : "Queue count and two comparisons took " + (calls.size() - start) + " reads";
            start = calls.size();
            assert client.file(range, range.files().getFirst()).equals(new Bitbucket.FilePair("last reviewed", "after"));
            assert calls.size() == start + 1 : "Expected only the other base";
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
                panel.display(List.of(d.pull()));
                panel.queue.setSelectedIndex(0);
                panel.tabs.setSelectedIndex(1);
                var discussion = new Presentation.Discussion(d.threads());
                panel.details(d, d, "", discussion, null);
                panel.files.select(d.files().getLast());
                panel.since.doClick(0);
                panel.comparison(range, null);
                panel.queue.clearSelection();
                panel.queue.setSelectedIndex(0);
                panel.details(d, panel.initial(client, d), "", discussion, null);
                assert panel.since.isSelected() && panel.selected.files() == range.files();
                panel.since.doClick(0);
                panel.comparison(d, null);
                assert panel.files.selectedFile() == d.files().getLast();
            });
            client.clearCaches();
            rangeSize = 2500;
            assert client.countSinceReview(d.pull()) == rangeSize && client.cachedRange(d) == null;
            var large = client.sinceReview(d, ignored -> {});
            assert large.files().size() == rangeSize && client.cachedRange(d).files() == large.files();
            rangeSize = 0;
        }
    }

    private void responseSizes(Bitbucket api, Bitbucket.Details d) throws Exception {
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        var added = d.files().get(1);
        raw = "a".repeat(4 << 20).getBytes(UTF_8);
        long bytes = bean.getCurrentThreadAllocatedBytes();
        assert api.file(d, added).after().length() == raw.length;
        long fileBytes = bean.getCurrentThreadAllocatedBytes() - bytes;
        // This fixture deliberately changes bytes at the same immutable URL.
        api.clearCaches();
        raw = Arrays.copyOf(raw, raw.length + 1);
        try { api.file(d, added); throw new AssertionError("Oversized file accepted"); }
        catch (IOException expected) { assert expected.getMessage().contains("4 MiB") : expected; }
        raw = new byte[]{65, 0, 66};
        try { api.file(d, added); throw new AssertionError("Binary accepted"); }
        catch (IOException expected) { assert expected.getMessage().contains("Binary"); }
        raw = new byte[]{(byte) 0xc3};
        try { api.file(d, added); throw new AssertionError("Truncated UTF-8 accepted"); }
        catch (java.nio.charset.CharacterCodingException expected) { }
        raw = "€ and 𐐷".getBytes(UTF_8);
        assert api.file(d, added).after().equals("€ and 𐐷");
        raw = null;
        api.clearCaches();
        fullPage = CHANGE + " ".repeat(1 << 20);
        bytes = bean.getCurrentThreadAllocatedBytes();
        assert api.details(d.pull()).files().equals(d.files());
        System.out.printf(Locale.ROOT, "Client thread allocated %.1f MiB for 4 MiB text, %.1f MiB for details with 1 MiB padding%n",
            fileBytes / 1048576.0, (bean.getCurrentThreadAllocatedBytes() - bytes) / 1048576.0);
        fullPage = CHANGE + " ".repeat(16 << 20);
        try { api.details(d.pull()); throw new AssertionError("Oversized page accepted"); }
        catch (IOException expected) { assert expected.getMessage().contains("16 MiB") : expected; }
        fullPage = CHANGE;
        int start = calls.size();
        assert api.preview(d, d.files().getFirst()).equals("after");
        assert api.preview(d, added).equals("# Plan");
        assert api.preview(d, d.files().getLast()).equals("before");
        // An unrelated build request from the rejected oversized page can still reach the server.
        long downloads = calls.subList(start, calls.size()).stream().filter(c -> c.contains("/raw/")).count();
        assert downloads == 3 : "Three previews requested " + downloads + " file bodies";
    }

    private void checkCount(Bitbucket api, Pull p, int expected, int requests) throws Exception {
        int start = calls.size();
        int count = api.countSinceReview(p);
        var reads = calls.subList(start, calls.size());
        assert count == expected : "Expected " + expected + " files in queue, got " + count;
        assert reads.size() == requests && reads.stream().allMatch(call -> call.startsWith("GET ") &&
            (call.contains("/commits?") || call.contains("/changes?"))) : "Queue count loaded extra data: " + reads;
    }

    private void mergedTarget(Bitbucket api, Pull p) throws Exception {
        String unchanged = """
            {"type":"MODIFY","path":{"toString":"logic.cs"},"contentId":"logic"},
            {"type":"MODIFY","path":{"toString":"feature.cs"},"contentId":"feature"},
            {"type":"ADD","path":{"toString":"test.cs"},"contentId":"tests"},
            {"type":"DELETE","path":{"toString":"obsolete.cs"}}
            """;
        reviewedPage = """
            {"isLastPage":true,"values":[%s]}
            """.formatted(unchanged);
        fullPage = """
            {"fromHash":"mergebase","toHash":"head","isLastPage":true,"values":[%s,
                {"type":"MODIFY","path":{"toString":"popup.cs"},"contentId":"popup"}]}
            """.formatted(unchanged);
        checkCount(api, p, 1, 3);
        var full = api.details(p);
        assert full.files().size() == 5;
        int before = calls.size();
        var result = api.sinceReview(full, ignored -> {});
        assert result.files().size() == 1 && result.files().getFirst().path().equals("popup.cs")
            : "Included target branch files: " + result.files();
        assert result.from().equals("old") && result.to().equals("head");
        assert calls.size() == before + 2 && calls.getLast().contains("/DEV/repos/fork/compare/changes?from=old&to=mergebase&")
            : "Expected a PR check and a reviewed file list, got " + calls.subList(before, calls.size());
        fullPage = """
            {"fromHash":"mergebase","toHash":"head","isLastPage":true,"values":[%s]}
            """.formatted(unchanged);
        nextReviewedPage = reviewedPage;
        reviewedPage = """
            {"isLastPage":false,"nextPageStart":73,"values":[
                {"type":"MODIFY","path":{"toString":"reverted.cs"},"contentId":"first"}]}
            """;
        var pages = new ArrayList<Integer>();
        checkCount(api, p, 1, 4);
        var reverted = api.sinceReview(api.details(p), pages::add);
        assert pages.equals(List.of(1, 5)) && reverted.files().size() == 1
            && reverted.files().getFirst().path().equals("reverted.cs") : "Incomplete review comparison";
        reviewedPage = "{\"isLastPage\":true,\"values\":null}";
        try {
            int incorrect = api.countSinceReview(p);
            throw new AssertionError("Invalid reviewed file list produced a count of " + incorrect);
        } catch (IOException expected) { assert expected.getMessage().contains("page"); }
        reviewedPage = nextReviewedPage;
        nextReviewedPage = null;
        checkCount(api, p, 0, 3);
        assert api.sinceReview(api.details(p), ignored -> {}).files().isEmpty() : "Target-only merge";
        current = REQUEST.replace("\"lastReviewedCommit\":\"old\"", "\"lastReviewedCommit\":\"newer\"");
        try { api.sinceReview(full, ignored -> {}); throw new AssertionError("Used an obsolete review"); }
        catch (IllegalStateException expected) { assert expected.getMessage().contains("last review changed"); }
        current = REQUEST;

        reviewedPage = """
            {"isLastPage":true,"values":[
                {"type":"ADD","path":{"toString":"temp"},"contentId":"temp"},
                {"type":"DELETE","path":{"toString":"restore"}},
                {"type":"MODIFY","path":{"toString":"undo"},"contentId":"edit"},
                {"type":"MOVE","srcPath":{"toString":"start"},"path":{"toString":"middle"},"contentId":"same"},
                {"type":"MODIFY","path":{"toString":"conflict"},"contentId":"before"}]}
            """;
        fullPage = """
            {"fromHash":"mergebase","toHash":"head","isLastPage":true,"values":[
                {"type":"MOVE","srcPath":{"toString":"start"},"path":{"toString":"end"},"contentId":"same"},
                {"type":"MODIFY","path":{"toString":"conflict"},"contentId":"resolution"}]}
            """;
        checkCount(api, p, 5, 3);
        var revised = api.sinceReview(api.details(p), ignored -> {});
        assert revised.files().stream().map(f -> f.type() + " " + f.oldPath() + " " + f.path()).toList()
            .equals(List.of("MOVE middle end", "MODIFY conflict conflict", "DELETE temp temp",
                "ADD restore restore", "MODIFY undo undo")) : revised.files();
        reviewedPage = """
            {"isLastPage":true,"values":[
                {"type":"ADD","path":{"toString":"old.md"},"contentId":"renamed"},
                {"type":"MOVE","srcPath":{"toString":"a"},"path":{"toString":"b"},"contentId":"b"},
                {"type":"MODIFY","path":{"toString":"script"},"contentId":"script","executable":false}]}
            """;
        fullPage = """
            {"fromHash":"mergebase","toHash":"head","isLastPage":true,"values":[
                {"type":"ADD","path":{"toString":"doc/new #1.md"},"contentId":"renamed"},
                {"type":"MODIFY","path":{"toString":"b"},"contentId":"b"},
                {"type":"MODIFY","path":{"toString":"script"},"contentId":"script","executable":true}]}
            """;
        checkCount(api, p, 2, 3);
        var renamed = api.sinceReview(api.details(p), ignored -> {});
        assert renamed.files().size() == 2 && renamed.files().getFirst().type().equals("MOVE")
            && renamed.files().getLast().path().equals("script") : "Incorrect rename or mode change: " + renamed.files();
        var moved = renamed.files().getFirst();
        assert moved.oldPath().equals("old.md") && moved.path().equals("doc/new #1.md");
        assert api.file(renamed, moved).equals(new Bitbucket.FilePair("after", "after"));
        var anchor = Pull.object(Bitbucket.commentBody("range", false, null, moved, 1, "REMOVED"), "anchor");
        assert Pull.str(anchor, "srcPath").equals("old.md") && Pull.str(anchor, "path").equals(moved.path());
        assert Pull.str(anchor, "fromHash").equals("old") && Pull.str(anchor, "toHash").equals("head");
        reviewedPage = null;
        fullPage = CHANGE;
    }

    private static void queueCounts(ReviewPanel panel, Pull cached, Pull first, Pull caughtUp, Pull pinned, Pull draft) {
        var requests = new ArrayList<Pull>();
        var callbacks = new ArrayList<java.util.function.IntConsumer>();
        var tasks = new ArrayList<java.util.concurrent.FutureTask<Void>>();
        var loader = new QueueCounts(panel.queue, (pull, done) -> {
            requests.add(pull);
            callbacks.add(done);
            var task = new java.util.concurrent.FutureTask<Void>(() -> null);
            tasks.add(task);
            return task;
        });
        panel.queue.setListData(new Pull[]{first, caughtUp, cached, pinned, draft});
        loader.visibleRows(0, 3);
        loader.visibleRows(2, 3);
        assert requests.equals(List.of(pinned)) : "Expected a single visible, uncached PR, got " + requests.size();
        callbacks.getFirst().accept(0);
        assert Presentation.flags(pinned).startsWith("0 files since review");
        assert requests.size() == 1 : "Fetched an offscreen PR";
        loader.visibleRows(3, 4);
        assert requests.equals(List.of(pinned, draft));
        loader.visibleRows(-1, -1);
        assert tasks.getLast().isCancelled() : "Hidden queue kept the count request running";
        loader.visibleRows(3, 4);
        callbacks.get(1).accept(9);
        assert draft.filesSinceReview == null : "Late result replaced a new count";
        callbacks.getLast().accept(Pull.COUNT_UNAVAILABLE);
        assert Presentation.flags(draft).startsWith("Count unavailable");
        loader.visibleRows(0, 4);
        assert requests.size() == 3 : "Continuously retried failed counts";
        var next = new Pull(JsonParser.parseString(REQUEST.replace("head", "new")).getAsJsonObject(), "alice");
        panel.display(List.of(next));
        loader.visibleRows(0, 0);
        assert requests.getLast() == next : "Reused a stale count for a new revision";
        callbacks.getLast().accept(7);
        assert Presentation.flags(next).startsWith("7 files since review");
        var revised = new Pull(JsonParser.parseString(REQUEST.replace("head", "new").replace("old", "newer")).getAsJsonObject(), "alice");
        panel.display(List.of(revised));
        loader.visibleRows(0, 0);
        assert requests.getLast() == revised : "Reused the count after the user reviewed again";
        loader.dispose();
        assert tasks.getLast().isCancelled();
        callbacks.getLast().accept(4);
        assert revised.filesSinceReview == null;
    }

    private void visibleCount(Bitbucket api) throws Exception {
        var changed = new Pull(JsonParser.parseString(REQUEST.replace("UNAPPROVED", "APPROVED")).getAsJsonObject(), "alice");
        var done = new java.util.concurrent.CountDownLatch(1);
        var cleanup = new java.util.concurrent.atomic.AtomicReference<Runnable>();
        int start = calls.size();
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                javax.swing.SwingUtilities.invokeAndWait(() -> {
                    var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
                    var loader = new QueueCounts(panel.queue, (pull, callback) -> pool.submit(() -> {
                        int count = api.countSinceReview(pull);
                        javax.swing.SwingUtilities.invokeLater(() -> {
                            callback.accept(count);
                            done.countDown();
                        });
                        return null;
                    }));
                    // Mount the production queue alone. Rider's diff tree needs a running IDE application.
                    var list = new javax.swing.JPanel(new java.awt.BorderLayout());
                    list.add(javax.swing.SwingUtilities.getAncestorOfClass(javax.swing.JScrollPane.class, panel.queue));
                    list.setSize(440, 265);
                    list.addNotify();
                    cleanup.set(() -> { loader.dispose(); list.removeNotify(); });
                    panel.display(List.of(changed));
                    panel.filter.setSelectedItem("New commits");
                    layout(list);
                    assert panel.queue.isShowing() && panel.queue.getFirstVisibleIndex() == 0;
                    assert panel.queue.getSelectedIndex() == -1;
                });
                assert done.await(5, java.util.concurrent.TimeUnit.SECONDS) : "Visible queue never loaded a count";
                assert Presentation.flags(changed).startsWith("1 file since review");
                assert calls.size() - start == 2 : "Expected just commit and range metadata";
            } finally {
                if (cleanup.get() != null) javax.swing.SwingUtilities.invokeAndWait(cleanup.get());
            }
        }
    }

    private static void layout(java.awt.Container view) {
        view.doLayout();
        for (var c : view.getComponents()) if (c instanceof java.awt.Container child) layout(child);
    }

    private static void queueLayout(Pull p) {
        var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
        var queue = panel.queue;
        queue.setSize(420, 270);
        var renderer = queue.getCellRenderer();
        int[] measured = {0};
        queue.setCellRenderer((list, value, index, selected, focused) -> {
            measured[0]++;
            return renderer.getListCellRendererComponent(list, value, index, selected, focused);
        });
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long bytes = bean.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        panel.display(Collections.nCopies(500, p));
        var last = queue.getCellBounds(499, 499);
        System.out.printf(Locale.ROOT, "Queue of 500, layout renderer calls: %d, %.1f ms, %.3f MiB allocated on EDT%n",
            measured[0], (System.nanoTime() - start) / 1e6, (bean.getCurrentThreadAllocatedBytes() - bytes) / 1048576.0);
        assert last.height > 0 && last.width == queue.getWidth() && last.y == 499 * last.height : last;
        assert measured[0] <= 2 : "Measured " + measured[0] + " cards for a fixed-height queue";
        panel.display(List.of());
        assert queue.getPrototypeCellValue() == null : "Disconnected queue retained a PR";
    }

    private static final class DiffBody extends javax.swing.JPanel {
        void checkRiderShortcuts() {
            // Rider can intercept a key before Swing sees it, even if its keymap XML omits it.
            try {
                var xml = javax.xml.parsers.DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder();
                for (var module : List.of("RiderNuGet", "RiderUnitTesting")) {
                    try (var source = ReviewsWindow.class.getResourceAsStream("/META-INF/" + module + ".xml")) {
                        var shortcuts = xml.parse(source).getElementsByTagName("keyboard-shortcut");
                        assert shortcuts.getLength() > 0 : module;
                        for (int i = 0; i < shortcuts.getLength(); i++) {
                            var shortcut = (org.w3c.dom.Element) shortcuts.item(i);
                            var key = javax.swing.KeyStroke.getKeyStroke(shortcut.getAttribute("first-keystroke"));
                            assert key == null || getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(key) == null
                                : module + " intercepts " + key;
                        }
                    }
                }
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }

        boolean press(String shortcut) {
            var key = javax.swing.KeyStroke.getKeyStroke(shortcut);
            var event = new java.awt.event.KeyEvent(this, java.awt.event.KeyEvent.KEY_PRESSED, 0,
                key.getModifiers(), key.getKeyCode(), java.awt.event.KeyEvent.CHAR_UNDEFINED);
            return processKeyBinding(key, event, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, true);
        }
    }

    private static void commentNavigation(ChangedFiles tree, Bitbucket.Details d, List<String> clicks) {
        var moved = d.files().getFirst();
        var added = d.files().get(1);
        var threads = new ArrayList<JsonObject>();
        for (int i = 0; i < 10; i++) {
            var file = switch (i) {
                case 0, 3, 5, 6, 7, 8 -> added;
                default -> moved;
            };
            int line = switch (i) { case 3 -> 0; case 5, 8 -> 2; default -> 10; };
            var thread = Bitbucket.commentBody("Comment", false, null, file, line, file == added ? "ADDED" : "REMOVED");
            thread.addProperty("id", i);
            threads.add(thread);
        }
        threads.get(0).addProperty("threadResolved", true);
        threads.get(1).addProperty("state", "RESOLVED");
        threads.get(2).remove("anchor");
        Pull.object(threads.get(4), "anchor").addProperty("orphaned", true);
        Pull.object(threads.get(6), "anchor").addProperty("path", "elsewhere.md");
        Pull.object(threads.get(9), "anchor").addProperty("path", moved.oldPath());
        var stale = threads.get(3).deepCopy();
        stale.addProperty("id", 10);
        Pull.object(stale, "anchor").addProperty("diffType", "RANGE");
        Pull.object(stale, "anchor").addProperty("fromHash", "previous");
        Pull.object(stale, "anchor").addProperty("toHash", "other");
        threads.add(stale);
        var jumps = new ArrayList<Integer>();
        var nav = new CommentNavigation(tree, threads, (file, thread) -> {
            assert file == tree.fileForAnchor(Pull.object(thread, "anchor"));
            jumps.add(Pull.number(thread, "id"));
        });
        nav.opened(added, null);
        nav.next.doClick(0);
        assert jumps.equals(List.of(3)) : "Next should open the file comment first, got " + jumps;
        nav.next.doClick(0);
        assert jumps.size() == 1 : "Repeated click restarted the pending file request";
        nav.cancelled();
        nav.next.doClick(0);
        assert jumps.equals(List.of(3, 3)) : "A failed load should retry the same thread";
        for (int id : new int[]{5, 8, 7, 9, 3}) {
            var current = threads.get(jumps.getLast());
            nav.opened(tree.fileForAnchor(Pull.object(current, "anchor")), current);
            nav.next.doClick(0);
            assert jumps.getLast() == id : jumps;
        }
        for (int id : new int[]{9, 7, 8, 5, 3}) {
            var current = threads.get(jumps.getLast());
            nav.opened(tree.fileForAnchor(Pull.object(current, "anchor")), current);
            nav.previous.doClick(0);
            assert jumps.getLast() == id : jumps;
        }
        nav.opened(added, threads.get(0));
        nav.previous.doClick(0);
        assert jumps.getLast() == 8 : jumps;
        var empty = new CommentNavigation(tree, threads.subList(0, 3), (file, thread) -> { throw new AssertionError(); });
        empty.opened(added, null);
        assert !empty.next.isEnabled() && !empty.previous.isEnabled();
        var single = new CommentNavigation(tree, List.of(threads.get(9)), (file, thread) -> {
            assert file == moved && thread == threads.get(9);
            jumps.add(9);
        });
        single.opened(added, null);
        single.previous.doClick(0);
        assert jumps.getLast() == 9;

        var body = new DiffBody();
        nav.bindShortcuts(body, tree.next);
        body.checkRiderShortcuts();
        boolean mac = com.intellij.openapi.util.SystemInfo.isMac;
        String next = mac ? "ctrl alt meta DOWN" : "ctrl alt shift 4";
        String previous = mac ? "ctrl alt meta UP" : "ctrl alt shift 3";
        String nextFile = mac ? "ctrl alt meta RIGHT" : "ctrl alt shift 5";
        assert nav.next.getToolTipText().contains(mac ? "↓" : "4");
        assert nav.previous.getToolTipText().contains(mac ? "↑" : "3");
        assert tree.next.getToolTipText().contains(mac ? "→" : "5");
        nav.opened(moved, threads.get(9));
        jumps.clear();
        body.press(next);
        assert jumps.equals(List.of(3)) : "Next shortcut failed to cross files: " + jumps;
        body.press(next);
        assert jumps.size() == 1 : "Shortcut restarted a pending load";
        nav.opened(added, threads.get(3));
        body.press(previous);
        assert jumps.equals(List.of(3, 9)) : "Previous shortcut failed to wrap: " + jumps;
        tree.setReviewed(added, true);
        body.press(nextFile);
        assert clicks.equals(List.of(d.files().getLast().path())) : "File shortcut failed to skip reviewed files: " + clicks;
        clicks.clear();
        assert !tree.reviewed(moved) && !tree.reviewed(tree.selectedFile());
        tree.setReviewed(moved, true);
        body.press(nextFile);
        assert clicks.isEmpty() : "Disabled file button still fired";
        var noThreads = new DiffBody();
        empty.bindShortcuts(noThreads, tree.next);
        noThreads.press(next);
        noThreads.press(previous);
        assert !body.press("N") && !body.press("shift F7") && !new DiffBody().press(next);
    }

    private static void largeComparison(ChangedFiles tree, Bitbucket.Details d) {
        var files = new ArrayList<Bitbucket.Change>();
        for (int i = 0; i < 9000; i++) {
            String path = "folder-" + (i % 300) + "/file-" + i + ".java";
            files.add(new Bitbucket.Change("MODIFY", path, path, d.from(), d.to(), "", false));
        }
        var range = new Bitbucket.Details(d.pull(), d.from(), d.to(), files, d.threads(), d.commits(), d.build(), d.linearSinceReview());
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long bytes = bean.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        tree.display(range, null);
        long shown = System.nanoTime();
        long allocated = bean.getCurrentThreadAllocatedBytes() - bytes;
        var current = tree.selectedFile();
        assert current == files.getFirst();
        for (int folder = 0; folder < 300; folder++) {
            for (int i = folder; i < files.size(); i += 300) {
                assert current == files.get(i) : "Lost tree order at " + i;
                current = tree.nextAfter(current);
            }
        }
        long end = System.nanoTime();
        System.out.printf(Locale.ROOT, "9,000 files, %d rows, display %.1f ms, %.1f MiB allocated, navigation %.1f ms%n",
            tree.getRowCount(), (shown - start) / 1e6, allocated / 1048576.0, (end - shown) / 1e6);
        assert current == files.getFirst();
        assert tree.getRowCount() <= 330 : "Expanded the entire comparison: " + tree.getRowCount() + " rows";
        tree.select(files.getLast());
        assert tree.getMinSelectionRow() >= 0 && tree.selectedFile() == files.getLast();
        tree.setReviewed(files.getFirst(), true);
        assert tree.nextAfter(files.getLast()) == files.get(300);

        var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
        panel.display(List.of(d.pull()));
        panel.queue.setSelectedIndex(0);
        var threads = Collections.nCopies(80, d.threads().getFirst());
        class CountedFiles extends AbstractList<Bitbucket.Change> {
            int reads;
            public int size() { return files.size(); }
            public Bitbucket.Change get(int i) { reads++; return files.get(i); }
        }
        var counted = new CountedFiles();
        var large = new Bitbucket.Details(d.pull(), d.from(), d.to(), counted, threads,
            Collections.nCopies(1000, "abcd   Author\nMessage"), d.build(), d.linearSinceReview());
        var messages = new Presentation.Discussion(threads);
        bytes = bean.getCurrentThreadAllocatedBytes();
        start = System.nanoTime();
        panel.details(large, large, "<html><body>Overview</body></html>", messages,
            List.of(d.from() + ".." + d.to(), files.getFirst().path()));
        System.out.printf(Locale.ROOT, "Overview with 9,000 files, 80 threads, 1,000 commits: %.1f ms, %.3f MiB allocated on EDT%n",
            (System.nanoTime() - start) / 1e6, (bean.getCurrentThreadAllocatedBytes() - bytes) / 1048576.0);
        assert panel.description.getText().contains("Overview");
        assert panel.tabs.indexOfTab("Changes (9000)") == 1 && panel.tabs.indexOfTab("Discussion (80)") == 2;
        assert panel.tabs.indexOfTab("Commits (1000)") == 3;
        assert panel.files.getRowCount() == 0 : "Overview created " + panel.files.getRowCount() + " hidden file rows";
        assert panel.commits.getDocument().getLength() == 0 && !panel.conversation.getText().contains("Yes");
        panel.tabs.setSelectedIndex(3);
        assert panel.commits.getText().contains("Message");
        panel.ensureFiles(); // Open a diff from outside the Changes tab.
        var anchor = Pull.object(Bitbucket.commentBody("Check", false, null, files.getLast(), 1, "ADDED"), "anchor");
        assert panel.fileForAnchor(anchor) == files.getLast();
        counted.reads = 0;
        bytes = bean.getCurrentThreadAllocatedBytes();
        start = System.nanoTime();
        for (int i = 0; i < 100; i++) assert panel.fileForAnchor(anchor) == files.getLast();
        System.out.printf(Locale.ROOT, "100 jumps to the last of 9,000 files: %.3f ms, %,d bytes allocated on EDT%n",
            (System.nanoTime() - start) / 1e6, bean.getCurrentThreadAllocatedBytes() - bytes);
        assert counted.reads == 0 : "Repeated jumps scanned " + counted.reads + " file entries";
        class Anchors extends AbstractList<JsonObject> {
            int reads;
            public int size() { return 500; }
            public JsonObject get(int i) {
                reads++;
                var thread = Bitbucket.commentBody("Check", false, null, files.get(i), 1, "ADDED");
                thread.addProperty("id", i);
                return thread;
            }
        }
        var anchors = new Anchors();
        var target = new JsonObject[1];
        var nav = new CommentNavigation(panel.files, anchors, (file, thread) -> target[0] = thread);
        nav.opened(files.getFirst(), null);
        bytes = bean.getCurrentThreadAllocatedBytes();
        start = System.nanoTime();
        for (int i = 0; i < 100; i++) {
            nav.next.doClick(0);
            int id = Pull.number(target[0], "id");
            assert id == i / 2 + (i % 2) * 300 : "Lost tree order at " + i;
            nav.opened(files.get(id), target[0]);
        }
        System.out.printf(Locale.ROOT, "100 unresolved jumps across 9,000 files and 500 threads: %.2f ms, %,d bytes allocated on EDT%n",
            (System.nanoTime() - start) / 1e6, bean.getCurrentThreadAllocatedBytes() - bytes);
        assert counted.reads == 0 && anchors.reads == anchors.size() : "Rescanned files or threads";
        assert panel.files.reviewed(files.getFirst());
        panel.setSize(1386, 340);
        panel.tabs.setSelectedIndex(2);
        layout(panel);
        anchor.addProperty("path", files.get(5000).path());
        panel.status.setText("");
        panel.files.select(panel.fileForAnchor(anchor));
        layout(panel);
        panel.status.setText("Refreshing…");
        panel.tabs.setSelectedIndex(1);
        layout(panel);
        assert panel.files.selectedFile() == files.get(5000);
        var viewport = (javax.swing.JViewport) panel.files.getParent();
        var bounds = panel.files.getPathBounds(panel.files.getSelectionPath());
        assert viewport.getViewRect().height > 0;
        var visible = viewport.getViewRect();
        assert visible.y <= bounds.y && visible.getMaxY() >= bounds.getMaxY() : "Jump target " + bounds + " clipped by " + visible;
        panel.queue.clearSelection();
        assert panel.files.getRowCount() == 0 && panel.commits.getDocument().getLength() == 0;
        panel.queue.setSelectedIndex(0);
        panel.details(d, d, "<html><body>Next</body></html>", new Presentation.Discussion(d.threads()), null);
        assert !panel.description.getText().contains("Next") && panel.files.selectedFile() == d.files().getFirst();
        panel.tabs.setSelectedIndex(0);
        assert panel.description.getText().contains("Next");
    }

    void run() throws Exception {
        assert Bitbucket.server("https://example.org/stash/").equals("https://example.org/stash");
        for (String invalid : List.of("http://example.org", "https://a@example.org", "https://example.org/?token")) {
            try { Bitbucket.server(invalid); throw new AssertionError(invalid); }
            catch (IllegalArgumentException expected) { }
        }
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::serve);
        server.start();
        String host = "http://127.0.0.1:" + server.getAddress().getPort();
        Path home = Files.createTempDirectory("reviews-test");
        String originalHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        try (var api = new Bitbucket(host, "example")) {
            var defaults = api.inbox().pulls().getFirst();
            assert defaults.qa.isEmpty() && defaults.priority.isEmpty() : "Fresh installs should not use Jira";
            assert defaults.version().equals("train/blue");
            Path config = Files.createDirectories(home.resolve(".config/bitbucket-reviews")).resolve("servers.json");
            String profile = """
                {"%s":{"versionPrefix":"train/","comparisonCacheMiB":0,"jira":true,"priorities":["Urgent","Critical|High"],
                    "qaTypes":["Story"],"testedStatuses":["Accepted","7"],
                    "testRequiredField":"customfield_12","validationField":"customfield_34","validationOption":"8"}}
                """;
            Files.writeString(config, profile.formatted(host + "/other"));
            assert api.inbox().pulls().getFirst().qa.isEmpty();
            assert calls.stream().noneMatch(c -> c.contains("jira-integration"));
            Files.writeString(config, profile.formatted(host).replace("customfield_12", "field&issueKey=EXTRA-1"));
            try { api.inbox(); throw new AssertionError("Invalid Jira field"); }
            catch (IOException expected) { assert expected.getMessage().contains("server profile"); }
            calls.clear();
            Files.writeString(config, profile.formatted(host));
            var settings = ServerSettings.load(host);
            assert settings.comparisonCacheBytes == 0 && settings.cachedReviews == 10;
            assert settings.reviewCacheBytes == 16L << 20 && settings.fileCacheBytes == 32L << 20;
            var inbox = api.inbox();
            assert calls.stream().anyMatch(c -> c.contains("customfield_12") && c.contains("customfield_34") && c.contains("issueKey=DEMO-123"));
            assert inbox.user().equals("alice") && inbox.pulls().size() == 1;
            var p = inbox.pulls().getFirst();
            assert p.newCommits && p.lastCandidate && p.build.equals("Build passed") && p.version().equals("blue");
            assert p.qa.equals("Test required") && p.priorityRank() == 1 && p.tasks == 1;
            assert calls.get(2).contains("role=REVIEWER") && calls.get(2).endsWith("start=73");
            dashboard = REQUEST + "," + REQUEST.replace("42,", "43,").replace("train/blue", "train/green")
                + "," + REQUEST.replace("42,", "44,").replace("head", "different");
            for (int refresh = 0; refresh < 2; refresh++) {
                int start = calls.size();
                var shared = api.inbox();
                var reads = calls.subList(start, calls.size());
                assert shared.pulls().size() == 3 && shared.pulls().stream().allMatch(row -> row.build.equals("Build passed"));
                assert reads.stream().filter(call -> call.contains("jira-integration")).count() == 1;
                long builds = reads.stream().filter(call -> call.contains("/stats/")).count();
                assert builds == 2 : "Two distinct heads made " + builds + " build requests during refresh " + refresh;
            }
            dashboard = REQUEST;
            for (String invalid : new String[]{null, "anonymous"}) {
                who = invalid;
                try { api.inbox(); throw new AssertionError("Missing authenticated identity"); }
                catch (IOException expected) { assert expected.getMessage().contains("sign-in required"); }
            }
            who = "alice";
            String initial = jira;
            jira = initial.replace("Story", "Bug");
            assert api.inbox().pulls().getFirst().qa.isEmpty();
            jira = jira.replace("\"fields\":{", "\"fields\":{\"customfield_12\":[{}],");
            assert api.inbox().pulls().getFirst().qa.equals("Test required");
            jira = jira.replace("\"fields\":{", "\"fields\":{\"customfield_34\":{\"id\":\"8\"},");
            assert api.inbox().pulls().getFirst().qa.equals("Tested");
            jira = initial.replace("\"name\":\"In progress\"", "\"id\":\"7\"");
            assert api.inbox().pulls().getFirst().qa.equals("Tested");
            jira = initial.replace("In progress", "Accepted");
            assert api.inbox().pulls().getFirst().qa.equals("Tested");
            jira = "{\"errors\":[{}]}";
            var fallback = api.inbox();
            assert fallback.jiraFailed() && fallback.pulls().getFirst().qa.equals("QA unknown");
            checkCount(api, p, 1, 2);
            mergedTarget(api, p);
            var d = api.details(p);
            assert d.files().size() == 3 && d.threads().size() == 1;
            authorChecks(host);
            authorDiscussion(host);
            activityChecks(host);
            changedDuringSelection(host);
            revisit(host);
            reuseFiles(host, d);
            responseSizes(api, d);
            var counts = new ArrayList<Integer>();
            var since = api.sinceReview(d, counts::add);
            assert counts.equals(List.of(1)) : "No file counts while loading the range: " + counts;
            assert since.from().equals("old") && since.files().size() == 1
                : "Expected a range from old with one file, got " + since.from() + " with " + since.files().size();
            var incremental = since.files().getFirst();
            assert api.file(since, incremental).equals(new Bitbucket.FilePair("last reviewed", "after"));
            var rangeBody = Bitbucket.commentBody("range", false, null, incremental, 2, "REMOVED");
            var rangeAnchor = Pull.object(rangeBody, "anchor");
            assert Pull.str(rangeAnchor, "diffType").equals("RANGE");
            assert Pull.str(rangeAnchor, "fromHash").equals("old") && Pull.str(rangeAnchor, "toHash").equals("head");
            assert ReviewDiff.matches(incremental, rangeAnchor) && !ReviewDiff.matches(d.files().getFirst(), rangeAnchor);
            assert !ReviewDiff.matches(incremental, Pull.object(Bitbucket.commentBody("previous", false, null,
                d.files().getFirst(), 2, "REMOVED"), "anchor"));
            rangeSize = 1201;
            checkCount(api, p, rangeSize, 4);
            counts.clear();
            var largeRange = api.sinceReview(d, counts::add);
            assert counts.equals(List.of(450, 900, 1201)) : "Excess range requests for 1201 files: " + counts;
            assert largeRange.files().size() == rangeSize;
            for (int i = 0; i < rangeSize; i++) assert largeRange.files().get(i).path().equals("file-" + i);
            rangeSize = 0;
            rangeBase = "wrong";
            try { api.countSinceReview(p); throw new AssertionError("Counted a mismatched range"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("revision"); }
            try { api.sinceReview(d, counts::add); throw new AssertionError("Server ignored range base"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("revision"); }
            rangeBase = "old";
            current = REQUEST.replace("\"lastReviewedCommit\":\"old\"", "\"lastReviewedCommit\":\"head\"");
            var caughtUp = api.details(p);
            assert api.sinceReview(caughtUp, counts::add).files().isEmpty();
            current = REQUEST.replace(",\"lastReviewedCommit\":\"old\"", "");
            var firstReview = api.details(p);
            try { api.sinceReview(firstReview, counts::add); throw new AssertionError("Invented previous review"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("previous"); }
            current = REQUEST;
            var storage = new com.intellij.ide.util.AppPropertyService();
            var drafts = new Drafts(storage, "server/alice/", p);
            int beforeDraft = calls.size();
            var batch = new Drafts(storage, "batch/", p);
            for (int i = 0; i < 100; i++)
                batch.add(Bitbucket.commentBody("Draft " + i + " " + "x".repeat(500), false, null, null, 0, ""));
            var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
            long startBytes = bean.getCurrentThreadAllocatedBytes();
            int total = 0;
            for (int i = 0; i < 1000; i++) total += batch.size();
            assert total == 100000;
            long countBytes = bean.getCurrentThreadAllocatedBytes() - startBytes;
            String bulkPreview = batch.preview();
            System.out.printf(Locale.ROOT, "100 drafts: %,d bytes for 1,000 counts, %,d bytes for batch preview%n",
                countBytes, bean.getCurrentThreadAllocatedBytes() - startBytes - countBytes);
            assert bulkPreview.startsWith("General comment\nDraft 0 ") && bulkPreview.contains("\n\nGeneral comment\nDraft 99 ");
            drafts.add(Bitbucket.commentBody("Draft one", true, null, d.files().getFirst(), 7, "REMOVED"));
            drafts.add(Bitbucket.commentBody("Reply 👍🏽 🚀", false, d.threads().getFirst(), null, 0, ""));
            var reopened = new Drafts(storage, "server/alice/", p);
            assert reopened.entries().size() == 2 : "Expected two drafts after reopening, got " + reopened.entries().size();
            assert new Drafts(storage, "server/bob/", p).entries().isEmpty();
            var other = new Pull(JsonParser.parseString(REQUEST.replace("42,", "75,")).getAsJsonObject(), "alice");
            assert new Drafts(storage, "server/alice/", other).entries().isEmpty();
            var firstDraft = reopened.entries().getFirst();
            assert firstDraft.target().contains("doc/new #1.md:7") && firstDraft.task();
            assert reopened.entries().getLast().target().contains("#17");
            assert reopened.entries().getLast().text().equals("Reply 👍🏽 🚀") && reopened.preview().contains("👍🏽 🚀");
            reopened.edit(0, "Updated", false);
            var edited = reopened.entries().getFirst();
            assert edited.text().equals("Updated") && !edited.task() && edited.target().equals(firstDraft.target());
            reopened.remove(1);
            assert new Drafts(storage, "server/alice/", p).entries().equals(List.of(edited));
            try { drafts.remove(0); throw new AssertionError("Overwrote newer drafts"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("changed"); }
            assert calls.size() == beforeDraft : "Draft operations contacted Bitbucket";
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var clicks = new ArrayList<String>();
                var editor = new javax.swing.JTextArea("Looks good here!");
                editor.select(11, 15);
                var picker = new EmojiPicker();
                picker.insertInto(editor);
                assert editor.getText().equals("Looks good here!") : "Cancel changed the text";
                for (var item : picker.grid.getComponents()) {
                    if (item instanceof javax.swing.AbstractButton b && b.getText().equals("👍")) b.doClick(0);
                }
                picker.insertInto(editor);
                assert editor.getText().equals("Looks good 👍!") : "Emoji insertion failed: " + editor.getText();
                assert editor.getCaretPosition() == 13;
                var child = d.threads().getFirst().getAsJsonArray("comments").get(0).getAsJsonObject();
                for (String code : List.of("thumbsup", "heart")) {
                    var reactions = new EmojiPicker(child, p.me);
                    assert reactions.code == null;
                    for (var item : reactions.grid.getComponents()) {
                        if (item instanceof javax.swing.AbstractButton b && code.equals(b.getAccessibleContext().getAccessibleName())) {
                            assert b.isSelected() == code.equals("thumbsup") : "Own reaction not highlighted";
                            String tip = b.getToolTipText(null);
                            assert b.isSelected() ? tip.contains("ALICE (you)") && tip.contains("Remove :thumbsup:")
                                : tip.contains("bob") && tip.contains("Add :heart:") : tip;
                            b.doClick(0);
                        }
                    }
                    assert code.equals(reactions.code) && reactions.remove == code.equals("thumbsup");
                }
                var loads = new ArrayList<Pull>();
                var comparisons = new java.util.concurrent.atomic.AtomicInteger();
                var panel = new ReviewPanel(loads::add, (action, thread) -> clicks.add(action + thread.get("id")),
                    comparisons::incrementAndGet);
                panel.status.setText("");
                assert !panel.status.isVisible();
                var pinned = new Pull(JsonParser.parseString(REQUEST.replace("42,", "75,")).getAsJsonObject(), "alice");
                pinned.pinned = true;
                var draft = new Pull(JsonParser.parseString(REQUEST.replace("42,", "64,\"draft\":true,")).getAsJsonObject(), "alice");
                panel.display(List.of(p, draft, pinned));
                assert panel.queue.getModel().getSize() == 2 && panel.queue.getModel().getElementAt(0) == pinned;
                panel.search.setText("repo#42");
                assert panel.queue.getModel().getSize() == 1;
                panel.queue.setSelectedIndex(0);
                assert !panel.approve.isEnabled();
                panel.details(d, d, Presentation.markdown(d.pull().description), new Presentation.Discussion(d.threads()), null);
                assert panel.tabs.indexOfTab("My drafts (0)") >= 0
                    : "No local draft queue on a loaded review, tabs: " + panel.tabs.getTabCount();
                int[] inserts = {0};
                panel.drafts.preview.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                    public void insertUpdate(javax.swing.event.DocumentEvent e) { inserts[0]++; }
                    public void removeUpdate(javax.swing.event.DocumentEvent e) {}
                    public void changedUpdate(javax.swing.event.DocumentEvent e) {}
                });
                panel.showDrafts(reopened);
                assert inserts[0] == 1 : "Rendered a single draft " + inserts[0] + " times";
                panel.showDrafts(reopened);
                assert inserts[0] == 2 && panel.drafts.list.getSelectedIndex() == 0;
                assert panel.tabs.indexOfTab("My drafts (1)") >= 0;
                assert panel.drafts.preview.getText().contains("Updated") && panel.drafts.edit.isEnabled();
                assert panel.drafts.discard.isEnabled();
                assert panel.drafts.submit.getText().equals("Submit review…") && panel.drafts.submit.isEnabled()
                    : "No batch review action for saved comments";
                panel.tabs.setSelectedIndex(1);
                assert panel.since.isEnabled() && !panel.since.isSelected();
                panel.since.doClick();
                panel.tabs.setSelectedIndex(0);
                panel.tabs.setSelectedIndex(1);
                assert panel.since.isEnabled() && panel.comparisonHint.getText().contains("cancel") && !panel.diff.isEnabled()
                    : "Cannot cancel comparison while loading: " + panel.comparisonHint.getText();
                panel.loadingChanges(100);
                assert panel.comparisonHint.getText().contains("100 files");
                panel.since.doClick();
                assert !panel.since.isSelected() && comparisons.get() == 2;
                panel.comparison(d, null);
                assert panel.diff.isEnabled();
                panel.since.doClick();
                assert comparisons.get() == 3;
                panel.comparison(since, null);
                assert panel.since.isSelected() && panel.selected == since;
                var card = (javax.swing.JComponent) panel.queue.getCellRenderer()
                    .getListCellRendererComponent(panel.queue, p, 0, false, false);
                assert card.getToolTipText().contains("1 file since review") : "Queue lost the comparison count: " + card.getToolTipText();
                assert Presentation.flags(p).startsWith("1 file since review");
                assert !Presentation.flags(firstReview.pull()).contains("since review");
                assert Presentation.flags(caughtUp.pull()).startsWith("0 files since review");
                assert Presentation.flags(pinned).startsWith("Counting files");
                assert panel.files.selectedFile().equals(incremental) && !panel.files.next.isEnabled();
                assert panel.comparisonHint.getText().contains("old");
                panel.comparison(d, null);
                assert !panel.since.isSelected() && panel.selected == d && panel.files.next.isEnabled();
                assert panel.title.getText().equals("Review plan") : panel.title.getText();
                assert panel.count.getText().equals("1 of 3 assigned") : panel.count.getText();
                assert panel.number.getText().equals("#42") && panel.people.getComponentCount() == 2;
                assert panel.reviewers.getText().startsWith("1/2 approved");
                assert ((javax.swing.JLabel) panel.people.getComponent(1)).getText().contains("Approved");
                assert panel.actions.getComponent(0) == panel.comment && panel.actions.getComponent(1) == panel.needs
                    && panel.actions.getComponent(2) == panel.approve && panel.actions.getComponent(4) == panel.mark;
                assert panel.actions.getComponent(6) == panel.copy && panel.actions.getComponent(7) == panel.open;
                assert panel.files.selectedFile().equals(d.files().getFirst());
                assert panel.approve.isEnabled() && panel.preview.isEnabled();
                panel.tabs.setSelectedIndex(2);
                assert panel.conversation.getText().contains("plan.md:2") && panel.conversation.getText().contains("Yes");
                panel.tabs.setSelectedIndex(1);
                panel.setSize(1386, 340);
                layout(panel);
                assert panel.search.getWidth() > 90 : panel.search.getSize();
                assert panel.tabs.getWidth() > 800 && panel.tabs.getHeight() >= 230 : panel.tabs.getSize();
                panel.setSize(470, 740);
                layout(panel);
                assert panel.tabs.getWidth() >= 430 && panel.tabs.getHeight() > 320 : panel.tabs.getSize();
                panel.order.setSelectedIndex(1);
                assert panel.selected == d && panel.review.isEnabled();
                panel.files.setSelectionRow(0);
                assert !panel.diff.isEnabled() && !panel.preview.isEnabled();
                panel.files.setSelectionRow(2);
                assert panel.files.selectedFile().path().equals("plan.md");
                panel.diff.addActionListener(e -> clicks.add(panel.files.selectedFile().path()));
                panel.files.getActionMap().get("open").actionPerformed(null);
                assert clicks.removeFirst().equals("plan.md");
                panel.files.setSelectionRow(1);
                var tree = panel.files;
                var first = d.files().getFirst();
                var second = d.files().get(1);
                var last = d.files().getLast();
                assert tree.nextAfter(first) == second && tree.nextAfter(last) == first;
                tree.setReviewed(second, true);
                assert tree.reviewed(second) && tree.nextAfter(first) == last;
                var prefs = new com.intellij.ide.util.AppPropertyService();
                tree.save(prefs, "files", d);
                var saved = prefs.getList("files");
                tree.next.doClick();
                assert clicks.removeFirst().equals(last.path()) && !tree.reviewed(first);
                tree.setReviewed(first, true);
                assert tree.nextAfter(last) == null && !tree.next.isEnabled();
                tree.setReviewed(last, true);
                assert tree.nextAfter(null) == null;
                tree.display(d, saved);
                assert tree.reviewed(second) && !tree.reviewed(first) && !tree.reviewed(last);
                tree.setReviewed(second, false);
                tree.save(prefs, "files", d);
                tree.display(d, prefs.getList("files"));
                assert !tree.reviewed(second) : "Last cleared file returned on reload: " + tree.progress();
                var changed = new Bitbucket.Details(p, "other-base", d.to(), d.files(), d.threads(), d.commits(), d.build(), d.linearSinceReview());
                tree.display(changed, saved);
                assert !tree.reviewed(second) && tree.nextAfter(first) == second;
                queueLayout(p);
                largeComparison(tree, d);
                tree.display(d, null);
                commentNavigation(tree, d, clicks);
                var inline = (javax.swing.JScrollPane) panel.inlineThread(d, 0);
                var reader = (javax.swing.JEditorPane) inline.getViewport().getView();
                assert reader.getText().contains("Yes") && !reader.getText().contains("Show in diff");
                var replyEvent = link(reader, "reply/0");
                reader.fireHyperlinkUpdate(link(reader, "react/0"));
                assert clicks.removeFirst().equals("react17");
                reader.fireHyperlinkUpdate(replyEvent);
                assert clicks.removeFirst().equals("reply17");
                panel.tabs.setSelectedIndex(2);
                var event = link(panel.conversation, "diff/0");
                panel.conversation.fireHyperlinkUpdate(event);
                assert clicks.equals(List.of("diff17")) : clicks;
                var closed = d.threads().getFirst();
                closed.addProperty("threadResolved", true);
                panel.details(d, d, Presentation.markdown(d.pull().description), new Presentation.Discussion(d.threads()), null);
                panel.conversation.fireHyperlinkUpdate(event);
                assert clicks.size() == 1;
                panel.resolved.doClick();
                assert panel.conversation.getText().contains("Yes") && !panel.conversation.getText().contains("resolve/");
                panel.resolved.doClick();
                assert panel.conversation.getText().contains("All threads resolved") && !panel.conversation.getText().contains("href=");
                panel.search.setText("");
                loads.clear();
                panel.queue.setValueIsAdjusting(true);
                panel.queue.setSelectedValue(pinned, false);
                assert panel.selected == null && !panel.approve.isEnabled() && !panel.preview.isEnabled()
                    : "Stale controls for " + panel.number.getText() + " after selecting #" + pinned.id;
                assert panel.number.getText().equals("#75");
                assert panel.drafts.preview.getText().isEmpty() && !panel.drafts.edit.isEnabled();
                reader.fireHyperlinkUpdate(replyEvent);
                assert clicks.size() == 1;
                panel.queue.setValueIsAdjusting(false);
                assert loads.equals(List.of(pinned));
                panel.search.setText("non-matching");
                assert panel.selected == null && !panel.comment.isEnabled() && !panel.approve.isEnabled();
                panel.search.setText("");
                panel.queue.setSelectedValue(p, false);
                panel.details(firstReview, firstReview, "", new Presentation.Discussion(firstReview.threads()), null);
                assert !panel.since.isEnabled() && panel.comparisonHint.getText().contains("No previous");
                panel.details(caughtUp, caughtUp, "", new Presentation.Discussion(caughtUp.threads()), null);
                assert !panel.since.isEnabled() && panel.comparisonHint.getText().contains("No changes");
                panel.filter.setSelectedItem("Drafts");
                assert panel.queue.getModel().getSize() == 1 && panel.queue.getModel().getElementAt(0) == draft;
                var approved = new Pull(JsonParser.parseString(REQUEST.replace("UNAPPROVED", "APPROVED")).getAsJsonObject(), "alice");
                panel.display(List.of(approved, pinned));
                panel.filter.setSelectedItem("New commits");
                assert panel.queue.getModel().getSize() == 2 && panel.queue.getModel().getElementAt(1) == approved;
                assert Presentation.flags(approved).startsWith("1 file since review") : "Refresh discarded a matching count";
                queueCounts(panel, approved, firstReview.pull(), caughtUp.pull(), pinned, draft);
                System.out.println("Swing queue, filters, discussion, Markdown and selection checks passed");
            });
            assert p.snapshot().equals("head/2/1") && p.age() > 0;
            assert p.due.equals(java.time.LocalDate.of(2027, 2, 12));
            assert p.description.isEmpty() && p.participants.isEmpty() : "Dashboard retained full PR details";
            assert d.pull().description.contains("Deadline") && d.pull().participants.size() == 2;
            visibleCount(api);
            var move = d.files().getFirst();
            assert api.file(d, move).equals(new Bitbucket.FilePair("before", "after"));
            assert api.file(d, d.files().get(1)).equals(new Bitbucket.FilePair("", "# Plan"));
            assert api.file(d, d.files().get(2)).equals(new Bitbucket.FilePair("before", ""));
            for (String changed : List.of(REQUEST.replace("head", "new"), REQUEST.replace("target", "next"),
                    REQUEST.replace("OPEN", "MERGED"), REQUEST.replace("alice", "other"), REQUEST.replace("UNAPPROVED", "APPROVED"))) {
                current = changed;
                try { api.vote(p, "APPROVED"); throw new AssertionError("Stale vote"); }
                catch (IOException expected) { assert expected.getMessage().contains("changed"); }
            }
            current = REQUEST;
            who = "someone";
            try { api.comment(p, "message", false, null, null, 0, ""); throw new AssertionError(); }
            catch (IOException expected) { assert expected.getMessage().contains("Account changed"); }
            who = "alice";
            assert writes.isEmpty();
            api.vote(p, "NEEDS_WORK");
            assert calls.getLast().endsWith("/participants/alice-slug");
            assert Pull.str(Pull.object(writes.getFirst(), "user"), "name").equals("alice");
            assert writes.getFirst().get("status").getAsString().equals("NEEDS_WORK");
            assert !writes.getFirst().get("approved").getAsBoolean();
            api.comment(p, "Fix", true, null, move, 7, "REMOVED");
            var anchor = writes.getLast().getAsJsonObject("anchor");
            assert anchor.get("fileType").getAsString().equals("FROM") && anchor.get("line").getAsInt() == 7;
            assert anchor.get("srcPath").getAsString().equals("old.md") && writes.getLast().has("severity");
            api.comment(p, "reply 👍🏽 🚀", false, d.threads().getFirst(), null, 0, "");
            assert Pull.str(writes.getLast(), "text").equals("reply 👍🏽 🚀");
            assert writes.getLast().getAsJsonObject("parent").get("id").getAsInt() == 17;
            api.resolve(p, d.threads().getFirst());
            assert writes.getLast().get("version").getAsInt() == 3 && calls.getLast().endsWith("/comments/17");
            api.react(p, d.threads().getFirst(), "+1", false);
            assert calls.getLast().endsWith("/comments/17/reactions/%2B1");
            var rangeDrafts = new Drafts(storage, "other/alice/", p);
            rangeDrafts.add(rangeBody);
            assert rangeDrafts.preview().contains("old → head") : "Missing comparison on removed-line comment: " + rangeDrafts.preview();
            rangeDrafts.remove(0);
            assert new Drafts(storage, "other/alice/", p).entries().isEmpty();
            writes.clear();
            reopened.add(Bitbucket.commentBody("Reply", false, d.threads().getFirst(), null, 0, ""));
            reopened.add(Bitbucket.commentBody("General", true, null, null, 0, ""));
            String preview = reopened.preview();
            assert preview.contains("Updated") && preview.contains("Reply to #17") && preview.contains("General");
            assert writes.isEmpty();
            reopened.submit(api);
            assert writes.size() == 3 && writes.get(0).equals(edited.body());
            assert writes.get(1).getAsJsonObject("parent").get("id").getAsInt() == 17;
            assert writes.get(2).get("severity").getAsString().equals("BLOCKER");
            assert reopened.entries().isEmpty() && new Drafts(storage, "server/alice/", p).entries().isEmpty();
            writes.clear();
            for (String message : List.of("sent", "unknown", "not attempted"))
                reopened.add(Bitbucket.commentBody(message, false, null, null, 0, ""));
            var staleWindow = new Drafts(storage, "server/alice/", p);
            who = "someone";
            try { reopened.submit(api); throw new AssertionError("Wrong account"); }
            catch (IOException expected) { assert expected.getMessage().contains("Account changed"); }
            who = "alice";
            assert writes.isEmpty() && reopened.entries().size() == 3;
            failAt = 2;
            try { reopened.submit(api); throw new AssertionError("Expected HTTP failure"); }
            catch (IOException expected) { assert expected.getMessage().contains("503"); }
            assert writes.size() == 2;
            var remaining = new Drafts(storage, "server/alice/", p);
            assert remaining.entries().size() == 2 && remaining.entries().getFirst().text().equals("unknown")
                : "Expected only failed and unsent drafts, got " + remaining.entries().size();
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
                panel.showDrafts(remaining);
                assert !panel.drafts.submit.isEnabled() : "Ambiguous delivery still offers batch submission";
                assert panel.drafts.preview.getText().contains("Check delivery");
            });
            try { staleWindow.submit(api); throw new AssertionError("Submitted stale window"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("changed"); }
            try { remaining.submit(api); throw new AssertionError("Retried uncertain comment"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("delivery"); }
            assert writes.size() == 2;
            remaining.remove(0);
            var revised = new Pull(JsonParser.parseString(REQUEST.replace("head", "new")).getAsJsonObject(), "alice");
            current = REQUEST.replace("head", "new");
            try { new Drafts(storage, "server/alice/", revised).submit(api); throw new AssertionError("Stale revision"); }
            catch (IllegalStateException expected) { assert expected.getMessage().contains("revision"); }
            assert writes.size() == 2;
            current = REQUEST;
            remaining.submit(api);
            assert writes.size() == 3 && writes.getLast().get("text").getAsString().equals("not attempted");
            System.out.println("Loopback REST, inbox, revision and review checks passed");
        } finally {
            System.setProperty("user.home", originalHome);
            server.stop(0);
        }
    }
}
