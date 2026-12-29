package reviews;

import java.io.IOException;
import reviews.bitbucket.ServerSettings;
import static reviews.ReviewSamples.*;

final class InboxChecks {
    private static final String PROFILE = """
        {"%s":{"versionPrefix":"train/","comparisonCacheMiB":0,"jira":true,"priorities":["Urgent","Critical|High"],
            "qaTypes":["Story"],"testedStatuses":["Accepted","7"],
            "testRequiredField":"customfield_12","validationField":"customfield_34","validationOption":"8"}}
        """;

    static void run() throws Exception {
        whenNoProfileExists_showsUnmodifiedVersionWithoutJira();
        whenProfileBelongsToAnotherServer_skipsJira();
        whenProfileHasInvalidField_rejectsInbox();
        whenProfileOverridesOneCache_preservesOtherDefaults();
        whenProfileEnablesJira_usesConfiguredFieldsAndFollowsReviewerPagination();
        whenLoadingConfiguredInbox_keepsOnlySummaryData();
        whenOpeningInboxRow_loadsFilesThreadsAndParticipants();
        whenReviewsShareHeads_deduplicatesBuildAndJiraReadsPerRefresh();
        whenIdentityIsMissing_requiresSignIn();
        whenIssueFieldsVary_showsConfiguredTestStatus();
        whenJiraReturnsErrors_showsUnknownQa();
    }

    private static void whenNoProfileExists_showsUnmodifiedVersionWithoutJira() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;

            // Act
            var defaults = api.inbox().pulls().getFirst();

            // Assert
            assert defaults.qa.isEmpty() && defaults.priority.isEmpty() : "Fresh installs should not use Jira";
            assert defaults.version().equals("train/blue");
        }
    }

    private static void whenProfileBelongsToAnotherServer_skipsJira() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            site.profile(PROFILE.formatted(site.host + "/other"));

            // Act
            var review = api.inbox().pulls().getFirst();

            // Assert
            assert review.qa.isEmpty();
            assert site.calls.stream().noneMatch(c -> c.contains("jira-integration"));
        }
    }

    private static void whenProfileHasInvalidField_rejectsInbox() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            site.profile(PROFILE.formatted(site.host).replace("customfield_12", "field&issueKey=EXTRA-1"));

            // Act
            var failure = Checks.rejection(IOException.class, api::inbox);

            // Assert
            assert failure.getMessage().contains("server profile");
        }
    }

    private static void whenProfileOverridesOneCache_preservesOtherDefaults() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            site.profile(PROFILE.formatted(site.host));

            // Act
            var settings = ServerSettings.load(site.host);

            // Assert
            assert settings.comparisonCacheBytes == 0 && settings.cachedReviews == 10;
            assert settings.reviewCacheBytes == 16L << 20 && settings.fileCacheBytes == 32L << 20;
        }
    }

    private static void whenProfileEnablesJira_usesConfiguredFieldsAndFollowsReviewerPagination() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            site.profile(PROFILE.formatted(site.host));

            // Act
            var inbox = api.inbox();

            // Assert
            assert site.calls.stream().anyMatch(c -> c.contains("customfield_12") && c.contains("customfield_34") && c.contains("issueKey=DEMO-123"));
            assert inbox.user().equals("alice") && inbox.pulls().size() == 1;
            assert site.calls.get(2).contains("role=REVIEWER") && site.calls.get(2).endsWith("start=73");
        }
    }

    private static void whenLoadingConfiguredInbox_keepsOnlySummaryData() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            site.profile(PROFILE.formatted(site.host));

            // Act
            var inbox = api.inbox();

            // Assert
            var p = inbox.pulls().getFirst();
            assert p.newCommits && p.lastCandidate && p.build.equals("Build passed") && p.version().equals("blue");
            assert p.qa.equals("Test required") && p.priorityRank() == 1 && p.tasks == 1;
            assert p.snapshot().equals("head/2/1") && p.age() > 0;
            assert p.due.equals(java.time.LocalDate.of(2027, 2, 12));
            assert p.description.isEmpty() && p.participants.isEmpty() : "Dashboard retained full PR details";
        }
    }

    private static void whenOpeningInboxRow_loadsFilesThreadsAndParticipants() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            site.profile(PROFILE.formatted(site.host));
            var p = api.inbox().pulls().getFirst();

            // Act
            var d = api.details(p);

            // Assert
            assert d.files().size() == 3 && d.threads().size() == 1;
            assert d.pull().description.contains("Deadline") && d.pull().participants.size() == 2;
        }
    }

    private static void whenReviewsShareHeads_deduplicatesBuildAndJiraReadsPerRefresh() throws Exception {
        for (int refresh = 0; refresh < 2; refresh++) {
            try (var site = new Loopback()) {
                // Arrange
                var api = site.api;
                site.profile(PROFILE.formatted(site.host));
                site.dashboard = REQUEST + "," + REQUEST.replace("42,", "43,").replace("train/blue", "train/green")
                    + "," + REQUEST.replace("42,", "44,").replace("head", "different");
                if (refresh == 1) api.inbox();
                int start = site.calls.size();

                // Act
                var shared = api.inbox();

                // Assert
                var reads = site.calls.subList(start, site.calls.size());
                assert shared.pulls().size() == 3 && shared.pulls().stream().allMatch(row -> row.build.equals("Build passed"));
                assert reads.stream().filter(call -> call.contains("jira-integration")).count() == 1;
                long builds = reads.stream().filter(call -> call.contains("/stats/")).count();
                assert builds == 2 : "Two distinct heads made " + builds + " build requests during refresh " + refresh;
            }
        }
    }

    private static void whenIdentityIsMissing_requiresSignIn() throws Exception {
        for (String invalid : new String[]{null, "anonymous"}) {
            try (var site = new Loopback()) {
                // Arrange
                var api = site.api;
                site.who = invalid;

                // Act
                var failure = Checks.rejection(IOException.class, api::inbox);

                // Assert
                assert failure.getMessage().contains("sign-in required") : invalid;
            }
        }
    }

    private static void whenIssueFieldsVary_showsConfiguredTestStatus() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            site.profile(PROFILE.formatted(site.host));
            String initial = site.jira;
            String bug = initial.replace("Story", "Bug");
            String required = bug.replace("\"fields\":{", "\"fields\":{\"customfield_12\":[{}],");
            String validated = required.replace("\"fields\":{", "\"fields\":{\"customfield_34\":{\"id\":\"8\"},");
            record Case(String name, String issue, String expected) {}
            for (var row : java.util.List.of(
                    new Case("unconfigured type", bug, ""),
                    new Case("explicit field", required, "Test required"),
                    new Case("validation overrides requirement", validated, "Tested"),
                    new Case("status id", initial.replace("\"name\":\"In progress\"", "\"id\":\"7\""), "Tested"),
                    new Case("status name", initial.replace("In progress", "Accepted"), "Tested"))) {
                site.jira = row.issue;

                // Act
                var actual = api.inbox().pulls().getFirst().qa;

                // Assert
                assert actual.equals(row.expected) : row.name + " got " + actual;
            }
        }
    }

    private static void whenJiraReturnsErrors_showsUnknownQa() throws Exception {
        try (var site = new Loopback()) {
            // Arrange
            var api = site.api;
            site.profile(PROFILE.formatted(site.host));
            site.jira = "{\"errors\":[{}]}";

            // Act
            var fallback = api.inbox();

            // Assert
            assert fallback.jiraFailed() && fallback.pulls().getFirst().qa.equals("QA unknown");
        }
    }
}
