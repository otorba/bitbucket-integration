package reviews;

import com.google.gson.*;
import java.util.*;
import static reviews.ReviewSamples.*;
import static reviews.SwingFixture.*;

final class AuthorTabsChecks {
    static void run() throws Exception {
        for (var order : List.of(List.of(3, 1), List.of(1, 3))) {
            try (var site = new Loopback()) {
                var p = site.myPull();
                authorTabs(site, site.api, p, order);
            }
        }
        queueTabs();
    }

    private static void authorTabs(Loopback site, Bitbucket client, Pull p, List<Integer> order) throws Exception {
        int start = site.calls.size();
        var review = client.overview(p, 2);
        assert review.discussion().messages[0].contains("Question") && review.discussion().messages[0].contains("Yes");
        assert client.overview(p, 2) == review && site.calls.size() == start + 2 && site.calls.getLast().contains("/activities?")
            : "Author discussion requested unrelated data " + site.calls.subList(start, site.calls.size());

        var owner = new ReviewPanel[1];
        var requests = new ArrayList<Integer>();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var panel = owner[0] = new ReviewPanel(selected -> {}, (action, thread) -> {}, () -> {});
            panel.authored(Map.of(p.key, p), false);
            panel.openAuthor(p.key);
            panel.details(review.data(), review.data(), review.html(), review.discussion(), null);
            assert panel.tabs.getSelectedIndex() == 2 && panel.discussion.conversation.getText().contains("Question");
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
            int before = site.calls.size();
            var loaded = client.authorTab(data, requests.removeFirst());
            assert site.calls.size() == before + 2 && site.calls.getLast().contains(tab == 1 ? "/changes?" : "/commits?")
                : site.calls.subList(before, site.calls.size());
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
                var inline = (javax.swing.JScrollPane) panel.discussion.inlineThread(loaded, 0);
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
        assert site.calls.size() == start + 6 : "Reopening an authored PR reloaded its tabs";
        assert client.file(warm.data(), warm.data().files().getFirst()).equals(new Bitbucket.FilePair("before", "after"));
    }

    private static void queueTabs() throws Exception {
        try (var site = new Loopback()) {
            var client = site.api;
            var p = site.myPull();
            assert p.due == null && p.issue.isEmpty() : "Author polling parsed unused review metadata";
            var review = client.overview(p, 2);
            var parent = review.data().threads().getFirst();
            var assigned = samplePull(REQUEST.replace("42,", "73,"));
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var loads = new ArrayList<Pull>();
                var replies = new ArrayList<JsonObject>();
                var panel = new ReviewPanel(loads::add, (action, thread) -> {
                    assert action.equals("reply");
                    replies.add(thread);
                }, () -> {});
                panel.display(List.of(assigned));
                panel.authored(Map.of(p.key, p), false);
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
                assert panel.discussion.conversation.getText().contains("plan.md:2") && panel.discussion.conversation.getText().contains("Yes");
                var reply = link(panel.discussion.conversation, "reply/0");
                panel.discussion.conversation.fireHyperlinkUpdate(reply);
                assert !panel.discussion.conversation.getText().contains("resolve/") && replies.equals(List.of(parent));
                loads.clear();
                panel.display(List.of(assigned));
                panel.authored(Map.of(p.key, p), false);
                assert loads.isEmpty() && panel.full == review.data();
                panel.search.setText("42");
                queues.setSelectedIndex(0);
                assert panel.filter.isVisible() && panel.order.isVisible() && "All assigned".equals(panel.filter.getSelectedItem());
                assert panel.search.getText().equals("73") && panel.versions.getSelectedIndex() == 1;
                assert panel.queue.getModel().getElementAt(0) == assigned && panel.full == null;
                panel.discussion.conversation.fireHyperlinkUpdate(reply);
                assert replies.size() == 1;
                panel.queue.setSelectedIndex(0);
                assert panel.review.isVisible() && panel.tabs.isEnabledAt(1) && panel.drafts.add.isVisible();
                assert panel.inline.isVisible() && panel.since.isVisible();
                panel.filter.setSelectedItem("Awaiting me");
                queues.setSelectedIndex(1);
                assert panel.search.getText().equals("42") && panel.queue.getModel().getElementAt(0) == p;
            });
        }
    }
}
