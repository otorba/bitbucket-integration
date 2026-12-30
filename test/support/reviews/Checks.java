package reviews;

import java.util.*;
import reviews.bitbucket.RetentionChecks;
import reviews.model.DeadlinesChecks;
import reviews.worktree.ParentBranchChecks;
import reviews.worktree.WorkingTreeChecks;

public final class Checks {
    @FunctionalInterface
    interface Action { void run() throws Exception; }

    static <T extends Exception> T rejection(Class<T> expected, Action action) throws Exception {
        try {
            action.run();
        } catch (Exception failure) {
            if (expected.isInstance(failure)) return expected.cast(failure);
            throw failure;
        }
        throw new AssertionError("Expected " + expected.getSimpleName() + " but the action succeeded");
    }

    public static void main(String[] args) throws Exception {
        if (!Checks.class.desiredAssertionStatus()) throw new IllegalStateException("Tests require -ea");
        var suites = new LinkedHashMap<String, Action>();
        // rules
        suites.put("Deadlines", DeadlinesChecks::run);
        suites.put("Retention", RetentionChecks::run);
        suites.put("Polling", PollingChecks::run);
        suites.put("ServerAddress", ServerAddressChecks::run);
        suites.put("Markdown", MarkdownChecks::run);
        suites.put("Anchors", AnchorsChecks::run);
        suites.put("Drafts", DraftsChecks::run);
        suites.put("ParentBranch", ParentBranchChecks::run);
        // ui
        suites.put("Badge", BadgeChecks::run);
        suites.put("Emoji", EmojiChecks::run);
        suites.put("ReviewPanel", ReviewPanelChecks::run);
        suites.put("DraftPanel", DraftPanelChecks::run);
        suites.put("Discussion", DiscussionChecks::run);
        suites.put("ReviewProgress", ReviewProgressChecks::run);
        suites.put("Navigation", NavigationChecks::run);
        suites.put("LargeDiff", LargeDiffChecks::run);
        suites.put("QueueCounts", QueueCountsChecks::run);
        suites.put("WorkingTree", WorkingTreeChecks::run);
        // loopback
        suites.put("Inbox", InboxChecks::run);
        suites.put("AuthoredActivity", AuthoredActivityChecks::run);
        suites.put("AssignedActivity", AssignedActivityChecks::run);
        suites.put("SelectionRefresh", SelectionRefreshChecks::run);
        suites.put("Switching", SwitchingChecks::run);
        suites.put("FileContent", FileContentChecks::run);
        suites.put("VisibleCounts", VisibleCountsChecks::run);
        suites.put("AuthorTabs", AuthorTabsChecks::run);
        suites.put("DiscussionJump", DiscussionJumpChecks::run);
        suites.put("Reactions", ReactionsChecks::run);
        suites.put("AuthorActions", AuthorActionsChecks::run);
        suites.put("Comparison", ComparisonChecks::run);
        suites.put("ReviewActions", ReviewActionsChecks::run);
        suites.put("BatchSubmission", BatchSubmissionChecks::run);

        var selected = args.length == 0 ? List.copyOf(suites.keySet()) : List.of(args);
        for (String name : selected) {
            var suite = suites.get(name);
            if (suite == null) throw new IllegalArgumentException("Unknown suite " + name + ". Choose from " + suites.keySet());
            System.out.println("Running " + name);
            suite.run();
        }
        System.out.println("Suites passed: " + selected.size());
    }
}
