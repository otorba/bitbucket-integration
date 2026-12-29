package reviews;

import com.google.gson.*;
import java.util.*;
import reviews.bitbucket.Bitbucket;
import reviews.model.Pull;
import static reviews.ReviewSamples.*;
import static reviews.SwingFixture.*;

final class AuthorTabsChecks {
    private record Visit(int tab, boolean second) {}
    private static final List<Visit> TAB_VISITS = List.of(
        new Visit(1, false), new Visit(3, false), new Visit(1, true), new Visit(3, true));

    static void run() throws Exception {
        whenPollingMyPulls_skipsReviewOnlyMetadata();
        whenReopeningDiscussion_usesOnlyReviewAndActivities();
        whenOpeningAuthoredQueue_defaultsToDiscussion();
        whenSelectingUnloadedTab_requestsOnlyThatTab();
        whenLoadingAuthoredTab_preservesOtherTabAndFetchesOnlyMissingData();
        whenDeliveringRequestedTab_rendersItsContent();
        whenReadingInlineOnMyChanges_offersReplyOnly();
        whenRevisitingLoadedTabs_showsContentsWithoutRequests();
        whenReopeningAfterBothTabs_reusesEnrichedSnapshot();
        whenOpeningAuthoredDiff_loadsBeforeAndAfter();
        whenAuthoredRowsArrive_keepsAssignedQueue();
        whenOpeningMyPulls_separatesFiltersAndSelectsDiscussion();
        whenAuthoredDetailsArrive_disablesReviewOnlyActions();
        whenFollowingReplyLink_targetsOriginalComment();
        whenRefreshingQueues_keepsCurrentAuthorDiscussion();
        whenReturningToAssigned_restoresFilters();
        whenLeavingAuthorDiscussion_ignoresOldReply();
        whenSelectingAssignedReview_restoresReviewerControls();
        whenSwitchingBackToMyPulls_restoresAuthorSearch();
    }

    private static void whenPollingMyPulls_skipsReviewOnlyMetadata() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            site.current = site.authored = MINE;

            // Act
            var p = client.authored(null).rows().get("DEMO/repo#42");

            // Assert
            assert p.due == null && p.issue.isEmpty() : "Author polling parsed unused review metadata";
        }
    }

    private static void whenReopeningDiscussion_usesOnlyReviewAndActivities() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            int start = site.calls.size();
            var review = client.overview(p, 2);

            // Act
            var again = client.overview(p, 2);

            // Assert
            assert review.discussion().messages[0].contains("Question") && review.discussion().messages[0].contains("Yes");
            assert again == review && site.calls.size() == start + 2 && site.calls.getLast().contains("/activities?")
                : "Author discussion requested unrelated data " + site.calls.subList(start, site.calls.size());
        }
    }

    private static void whenOpeningAuthoredQueue_defaultsToDiscussion() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var pull = site.myPull();

            // Act
            var review = new AuthoredReview(site, pull);

            // Assert
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = review.panel;
                assert panel.tabs.getSelectedIndex() == 2 && panel.discussion.conversation.getText().contains("Question");
                assert review.requests.isEmpty() && panel.full.files() == null;
            });
        }
    }

    private static void whenSelectingUnloadedTab_requestsOnlyThatTab() throws Exception {
        for (var row : TAB_VISITS) {
            try (var site = new Loopback()) {
                // Arrange
                var review = new AuthoredReview(site);
                int tab = row.tab;
                if (row.second) review.openTab(tab == 1 ? 3 : 1);
                javax.swing.SwingUtilities.invokeAndWait(() -> {
                    var panel = review.panel;
                    var requests = review.requests;
                    boolean enabled = panel.tabs.isEnabledAt(tab);

                    // Act
                    panel.tabs.setSelectedIndex(tab);

                    // Assert
                    assert enabled : panel.tabs.getTitleAt(tab) + " disabled on My PRs";
                    assert requests.size() == 1 && requests.getFirst() == tab : "Unexpected tab requests " + requests;
                    if (tab == 1) assert panel.files.getRowCount() == 0;
                    else assert panel.commits.getText().isEmpty();
                });
            }
        }
    }

    private static void whenLoadingAuthoredTab_preservesOtherTabAndFetchesOnlyMissingData() throws Exception {
        for (var row : TAB_VISITS) {
            try (var site = new Loopback()) {
                // Arrange
                var review = new AuthoredReview(site);
                int tab = row.tab;
                if (row.second) review.openTab(tab == 1 ? 3 : 1);
                var panel = review.panel;
                javax.swing.SwingUtilities.invokeAndWait(() -> panel.tabs.setSelectedIndex(tab));
                var data = review.data;
                int before = site.calls.size();

                // Act
                var loaded = review.requestedTab();

                // Assert
                assert site.calls.size() == before + 2 && site.calls.getLast().contains(tab == 1 ? "/changes?" : "/commits?")
                    : site.calls.subList(before, site.calls.size());
                if (tab == 1) assert loaded.commits() == data.commits();
                else assert loaded.files() == data.files();
            }
        }
    }

    private static void whenDeliveringRequestedTab_rendersItsContent() throws Exception {
        for (var row : TAB_VISITS) {
            try (var site = new Loopback()) {
                // Arrange
                var review = new AuthoredReview(site);
                int tab = row.tab;
                if (row.second) review.openTab(tab == 1 ? 3 : 1);
                var panel = review.panel;
                javax.swing.SwingUtilities.invokeAndWait(() -> panel.tabs.setSelectedIndex(tab));
                var loaded = review.requestedTab();

                // Act
                review.deliver(loaded);

                // Assert
                javax.swing.SwingUtilities.invokeAndWait(() -> {
                    assert panel.tabs.getSelectedIndex() == tab;
                    if (tab == 3) {
                        assert panel.tabs.indexOfTab("Commits (1)") == 3 && panel.commits.getText().contains("Update plan");
                        return;
                    }
                    assert loaded.files().size() == 3 && loaded.from().equals("mergebase");
                    assert panel.tabs.indexOfTab("Changes (3)") == 1 && panel.files.selectedFile() == loaded.files().getFirst();
                    assert panel.diff.isEnabled() && panel.preview.isEnabled() && !panel.inline.isVisible() && !panel.since.isVisible();
                });
            }
        }
    }

    private static void whenReadingInlineOnMyChanges_offersReplyOnly() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var review = new AuthoredReview(site);
            review.openTab(1);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var panel = review.panel;
                var loaded = review.data;

                // Act
                var inline = (javax.swing.JScrollPane) panel.discussion.inlineThread(loaded, 0);
                var body = ((javax.swing.JEditorPane) inline.getViewport().getView()).getText();

                // Assert
                assert body.contains("Reply") && !body.contains("Resolve");
            });
        }
    }

    private static void whenRevisitingLoadedTabs_showsContentsWithoutRequests() throws Exception {
        for (var order : List.of(List.of(3, 1), List.of(1, 3))) {
            try (var site = new Loopback()) {
                // Arrange
                var review = new AuthoredReview(site);
                for (int tab : order) review.openTab(tab);
                javax.swing.SwingUtilities.invokeAndWait(() -> {
                    var panel = review.panel;
                    var requests = review.requests;

                    // Act
                    panel.tabs.setSelectedIndex(1);
                    var selected = panel.files.selectedFile();
                    panel.tabs.setSelectedIndex(3);

                    // Assert
                    assert selected != null;
                    assert panel.commits.getText().contains("Update plan");
                    assert requests.isEmpty() : "Revisiting loaded tabs requested " + requests;
                });
            }
        }
    }

    private static void whenReopeningAfterBothTabs_reusesEnrichedSnapshot() throws Exception {
        for (var order : List.of(List.of(3, 1), List.of(1, 3))) {
            try (var site = new Loopback()) {
                // Arrange
                var client = site.api;
                var pull = site.myPull();
                int before = site.calls.size();
                var review = new AuthoredReview(site, pull);
                for (int tab : order) review.openTab(tab);
                var data = review.data;
                var initial = review.overview;

                // Act
                var warm = client.overview(review.pull, 1);

                // Assert
                assert warm.data() == data && warm.discussion() == initial.discussion() && warm.bytes() > initial.bytes();
                assert site.calls.size() == before + 6 : "Reopening an authored PR reloaded its tabs";
            }
        }
    }

    private static void whenOpeningAuthoredDiff_loadsBeforeAndAfter() throws Exception {
        for (var order : List.of(List.of(3, 1), List.of(1, 3))) {
            try (var site = new Loopback()) {
                // Arrange
                var review = new AuthoredReview(site);
                for (int tab : order) review.openTab(tab);
                var warm = site.api.overview(review.pull, 1);

                // Act
                var content = site.api.file(warm.data(), warm.data().files().getFirst());

                // Assert
                assert content.equals(new Bitbucket.FilePair("before", "after"));
            }
        }
    }

    private static final class Queues {
        final Pull assigned = samplePull(REQUEST.replace("42,", "73,"));
        final List<Pull> loads = new ArrayList<>();
        final List<String> actions = new ArrayList<>();
        final List<JsonObject> replies = new ArrayList<>();
        final ReviewPanel panel = new ReviewPanel(loads::add, (action, thread) -> {
            actions.add(action);
            replies.add(thread);
        }, () -> {});
        final javax.swing.JTabbedPane queues = (javax.swing.JTabbedPane) javax.swing.SwingUtilities.getAncestorOfClass(
            javax.swing.JTabbedPane.class, panel.queue.list);

        Queues() {
            panel.display(List.of(assigned));
        }

        void open(Pull p) {
            panel.queue.authored(Map.of(p.key, p), false);
            panel.queue.filter.setSelectedItem("All assigned");
            panel.queue.search.setText("73");
            panel.queue.versions.setSelectedIndex(1);
            panel.openAuthor(p.key);
        }

        void display(Bitbucket.Overview review) {
            panel.details(review.data(), review.data(), review.html(), review.discussion(), null);
        }

        void returnToAssigned(Pull p, Bitbucket.Overview review) {
            open(p);
            display(review);
            panel.queue.search.setText("42");
            queues.setSelectedIndex(0);
        }
    }

    private static void whenAuthoredRowsArrive_keepsAssignedQueue() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var p = site.myPull();
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var q = new Queues();
                var panel = q.panel;
                var assigned = q.assigned;

                // Act
                panel.queue.authored(Map.of(p.key, p), false);

                // Assert
                assert panel.queue.list.getModel().getElementAt(0) == assigned;
            });
        }
    }

    private static void whenOpeningMyPulls_separatesFiltersAndSelectsDiscussion() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var p = site.myPull();
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var q = new Queues();
                var panel = q.panel;
                var assigned = q.assigned;

                // Act
                q.open(p);

                // Assert
                var queues = (javax.swing.JTabbedPane) javax.swing.SwingUtilities.getAncestorOfClass(
                    javax.swing.JTabbedPane.class, panel.queue.list);
                assert queues != null && queues.indexOfTab("Assigned") == 0 && queues.indexOfTab("My PRs") == 1
                    : "My PRs is missing from the queue tabs";
                assert queues.getSelectedIndex() == 1 && !panel.queue.filter.isVisible() && !panel.queue.order.isVisible();
                for (int i = 0; i < panel.queue.filter.getItemCount(); i++)
                    assert !"My PRs".equals(panel.queue.filter.getItemAt(i));
                assert panel.queue.search.getText().isEmpty() && panel.queue.versions.getSelectedIndex() == 0;
                assert panel.queue.list.getSelectedValue() == p && panel.queue.count.getText().equals("1 of 1 authored");
                assert panel.tabs.getSelectedIndex() == 2 && panel.queue.pulls().equals(List.of(assigned));
            });
        }
    }

    private static void whenAuthoredDetailsArrive_disablesReviewOnlyActions() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var q = new Queues();
                var panel = q.panel;
                q.open(p);

                // Act
                panel.details(review.data(), review.data(), review.html(), review.discussion(), null);

                // Assert
                assert !panel.header.approve.isEnabled() && !panel.header.needs.isEnabled() && !panel.header.mark.isEnabled();
                assert !panel.header.review.isVisible() && !panel.drafts.add.isVisible() && !panel.header.comment.isEnabled();
                assert panel.discussion.conversation.getText().contains("plan.md:2") && panel.discussion.conversation.getText().contains("Yes");
            });
        }
    }

    private static void whenFollowingReplyLink_targetsOriginalComment() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var q = new Queues();
                var panel = q.panel;
                q.open(p);
                q.display(review);
                var parent = review.data().threads().getFirst();
                var replies = q.replies;
                var reply = link(panel.discussion.conversation, "reply/0");

                // Act
                panel.discussion.conversation.fireHyperlinkUpdate(reply);

                // Assert
                assert q.actions.equals(List.of("reply"));
                assert !panel.discussion.conversation.getText().contains("resolve/") && replies.equals(List.of(parent));
            });
        }
    }

    private static void whenRefreshingQueues_keepsCurrentAuthorDiscussion() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var q = new Queues();
                var panel = q.panel;
                q.open(p);
                q.display(review);
                var loads = q.loads;
                var assigned = q.assigned;
                loads.clear();
                panel.display(List.of(assigned));

                // Act
                panel.queue.authored(Map.of(p.key, p), false);

                // Assert
                assert loads.isEmpty() && panel.full == review.data();
            });
        }
    }

    private static void whenReturningToAssigned_restoresFilters() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var q = new Queues();
                var panel = q.panel;
                q.open(p);
                q.display(review);
                var queues = q.queues;
                var assigned = q.assigned;
                panel.queue.search.setText("42");

                // Act
                queues.setSelectedIndex(0);

                // Assert
                assert panel.queue.filter.isVisible() && panel.queue.order.isVisible() && "All assigned".equals(panel.queue.filter.getSelectedItem());
                assert panel.queue.search.getText().equals("73") && panel.queue.versions.getSelectedIndex() == 1;
                assert panel.queue.list.getModel().getElementAt(0) == assigned && panel.full == null;
            });
        }
    }

    private static void whenLeavingAuthorDiscussion_ignoresOldReply() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var q = new Queues();
                var panel = q.panel;
                q.open(p);
                q.display(review);
                var reply = link(panel.discussion.conversation, "reply/0");
                panel.discussion.conversation.fireHyperlinkUpdate(reply);
                panel.queue.search.setText("42");
                q.queues.setSelectedIndex(0);

                // Act
                panel.discussion.conversation.fireHyperlinkUpdate(reply);

                // Assert
                assert q.actions.equals(List.of("reply")) && q.replies.size() == 1;
            });
        }
    }

    private static void whenSelectingAssignedReview_restoresReviewerControls() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var q = new Queues();
                var panel = q.panel;
                q.returnToAssigned(p, review);

                // Act
                panel.queue.list.setSelectedIndex(0);

                // Assert
                assert panel.header.review.isVisible() && panel.tabs.isEnabledAt(1) && panel.drafts.add.isVisible();
                assert panel.inline.isVisible() && panel.since.isVisible();
            });
        }
    }

    private static void whenSwitchingBackToMyPulls_restoresAuthorSearch() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var client = site.api;
            var p = site.myPull();
            var review = client.overview(p, 2);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                var q = new Queues();
                var panel = q.panel;
                q.returnToAssigned(p, review);
                panel.queue.list.setSelectedIndex(0);
                panel.queue.filter.setSelectedItem("Awaiting me");

                // Act
                q.queues.setSelectedIndex(1);

                // Assert
                assert panel.queue.search.getText().equals("42") && panel.queue.list.getModel().getElementAt(0) == p;
            });
        }
    }
}
