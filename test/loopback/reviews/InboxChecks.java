package reviews;

import java.io.IOException;
import static reviews.ReviewSamples.*;

final class InboxChecks {
    private static final String PROFILE = """
        {"%s":{"versionPrefix":"train/","comparisonCacheMiB":0,"jira":true,"priorities":["Urgent","Critical|High"],
            "qaTypes":["Story"],"testedStatuses":["Accepted","7"],
            "testRequiredField":"customfield_12","validationField":"customfield_34","validationOption":"8"}}
        """;

    static void run() throws Exception {
        defaults();
        unknownServer();
        invalidField();
        configuredInbox();
        sharedBuilds();
        missingIdentity();
        qaStatuses();
    }

    private static void defaults() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            var defaults = api.inbox().pulls().getFirst();
            assert defaults.qa.isEmpty() && defaults.priority.isEmpty() : "Fresh installs should not use Jira";
            assert defaults.version().equals("train/blue");
        }
    }

    private static void unknownServer() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            site.profile(PROFILE.formatted(site.host + "/other"));
            assert api.inbox().pulls().getFirst().qa.isEmpty();
            assert site.calls.stream().noneMatch(c -> c.contains("jira-integration"));
        }
    }

    private static void invalidField() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            site.profile(PROFILE.formatted(site.host).replace("customfield_12", "field&issueKey=EXTRA-1"));
            try { api.inbox(); throw new AssertionError("Invalid Jira field"); }
            catch (IOException expected) { assert expected.getMessage().contains("server profile"); }
        }
    }

    private static void configuredInbox() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            site.profile(PROFILE.formatted(site.host));
            var settings = ServerSettings.load(site.host);
            assert settings.comparisonCacheBytes == 0 && settings.cachedReviews == 10;
            assert settings.reviewCacheBytes == 16L << 20 && settings.fileCacheBytes == 32L << 20;
            var inbox = api.inbox();
            assert site.calls.stream().anyMatch(c -> c.contains("customfield_12") && c.contains("customfield_34") && c.contains("issueKey=DEMO-123"));
            assert inbox.user().equals("alice") && inbox.pulls().size() == 1;
            var p = inbox.pulls().getFirst();
            assert p.newCommits && p.lastCandidate && p.build.equals("Build passed") && p.version().equals("blue");
            assert p.qa.equals("Test required") && p.priorityRank() == 1 && p.tasks == 1;
            assert site.calls.get(2).contains("role=REVIEWER") && site.calls.get(2).endsWith("start=73");
            assert p.snapshot().equals("head/2/1") && p.age() > 0;
            assert p.due.equals(java.time.LocalDate.of(2027, 2, 12));
            assert p.description.isEmpty() && p.participants.isEmpty() : "Dashboard retained full PR details";
            var d = api.details(p);
            assert d.files().size() == 3 && d.threads().size() == 1;
            assert d.pull().description.contains("Deadline") && d.pull().participants.size() == 2;
        }
    }

    private static void sharedBuilds() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            site.profile(PROFILE.formatted(site.host));
            site.dashboard = REQUEST + "," + REQUEST.replace("42,", "43,").replace("train/blue", "train/green")
                + "," + REQUEST.replace("42,", "44,").replace("head", "different");
            for (int refresh = 0; refresh < 2; refresh++) {
                int start = site.calls.size();
                var shared = api.inbox();
                var reads = site.calls.subList(start, site.calls.size());
                assert shared.pulls().size() == 3 && shared.pulls().stream().allMatch(row -> row.build.equals("Build passed"));
                assert reads.stream().filter(call -> call.contains("jira-integration")).count() == 1;
                long builds = reads.stream().filter(call -> call.contains("/stats/")).count();
                assert builds == 2 : "Two distinct heads made " + builds + " build requests during refresh " + refresh;
            }
        }
    }

    private static void missingIdentity() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            for (String invalid : new String[]{null, "anonymous"}) {
                site.who = invalid;
                try { api.inbox(); throw new AssertionError("Missing authenticated identity"); }
                catch (IOException expected) { assert expected.getMessage().contains("sign-in required"); }
            }
        }
    }

    private static void qaStatuses() throws Exception {
        try (var site = new Loopback()) {
            var api = site.api;
            site.profile(PROFILE.formatted(site.host));
            String initial = site.jira;
            site.jira = initial.replace("Story", "Bug");
            assert api.inbox().pulls().getFirst().qa.isEmpty();
            site.jira = site.jira.replace("\"fields\":{", "\"fields\":{\"customfield_12\":[{}],");
            assert api.inbox().pulls().getFirst().qa.equals("Test required");
            site.jira = site.jira.replace("\"fields\":{", "\"fields\":{\"customfield_34\":{\"id\":\"8\"},");
            assert api.inbox().pulls().getFirst().qa.equals("Tested");
            site.jira = initial.replace("\"name\":\"In progress\"", "\"id\":\"7\"");
            assert api.inbox().pulls().getFirst().qa.equals("Tested");
            site.jira = initial.replace("In progress", "Accepted");
            assert api.inbox().pulls().getFirst().qa.equals("Tested");
            site.jira = "{\"errors\":[{}]}";
            var fallback = api.inbox();
            assert fallback.jiraFailed() && fallback.pulls().getFirst().qa.equals("QA unknown");
        }
    }
}
