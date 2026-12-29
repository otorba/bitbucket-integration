# Working on Bitbucket Reviews tests

Run commands from the repository root with the [local Rider SDK](../README.md#build-and-verification).

```sh
./build.sh --test Comparison QueueCounts VisibleCounts
./build.sh
./test/rider-smoke.sh
```

The first command exercises file counts from server comparison through visible queue rows. Named suites run in argument order and can be repeated to investigate shared state. Each invocation uses a fresh home under `build/`. Only a successful full build replaces the installable ZIP. Run the smoke check against that ZIP after changes to Rider integration or packaging.

## Find the owner

Production classes live in [src/reviews](../src/reviews). Each suite name below corresponds to a file ending in `Checks.java` and an entry in the [runner](support/reviews/Checks.java).

| Feature | Start in | Suites |
| --- | --- | --- |
| Connection, queue, deadlines | `BitbucketHttp`, `ServerSettings`, `Bitbucket`, `Pull`, `Deadline` | ServerAddress, Inbox, Deadlines |
| Refresh, activity and author badge | `ReviewsWindow.Session`, `ActivityTimer`, `AuthorBadge` | Polling, AssignedActivity, AuthoredActivity, Badge, SelectionRefresh |
| PR switching and file loading | `ReviewPanel`, `Bitbucket`, `ReadCache` | ReviewPanel, Switching, Retention, FileContent, AuthorTabs |
| Changes since review | `ReviewChanges`, `QueueCounts` | Comparison, VisibleCounts, QueueCounts |
| Discussions and reactions | `Presentation`, `DiscussionView`, `EmojiPicker` | Markdown, Discussion, DiscussionJump, Emoji, Reactions |
| Diff and progress | `ReviewDialog`, `ReviewDiff`, `ChangedFiles`, `CommentNavigation` | Anchors, Navigation, ReviewProgress, LargeDiff |
| Drafts and review actions | `Drafts`, `DraftPanel`, `Bitbucket` | Drafts, DraftPanel, BatchSubmission, ReviewActions, AuthorActions |

## Add a behavior

Choose the smallest test that reaches the production decision. These directories are separate Java source roots sharing package `reviews`, so tests can use package-private code.

- [rules](rules/reviews) covers decisions such as cache eviction and deadlines. [PollingChecks](rules/reviews/PollingChecks.java) drives timer events directly and uses rows for boundary cases.
- [ui](ui/reviews) exercises real Swing controls. [DraftPanelChecks](ui/reviews/DraftPanelChecks.java) loads data first and performs interactions and assertions on the event dispatch thread.
- [loopback](loopback/reviews) exercises the real client against synthetic Bitbucket responses. [BatchSubmissionChecks](loopback/reviews/BatchSubmissionChecks.java) separates an HTTP failure, the drafts recovered after reopening and the writes that reached the server.
- [smoke](smoke) covers packaged classes on Rider's boot classpath and discovery in an isolated profile. A license is needed for in-IDE factory activation.

Extend the owning suite's `run()` method. For a distinct new suite, create `ExampleChecks.java` in the appropriate `reviews` directory with a package-private `static void run() throws Exception`. Register `suites.put("Example", ExampleChecks::run);` in the runner. Run it by name to confirm the new case executes.

Use a name that explains the trigger and outcome. This case from [ComparisonChecks](loopback/reviews/ComparisonChecks.java) distinguishes a target-only merge from a new change that needs review.

```java
private static void whenOnlyTargetChanged_returnsNoFiles() throws Exception {
    try (var site = new Loopback()) {
        // Arrange
        var api = site.api;
        targetOnly(site);
        var p = site.assigned();
        var full = api.details(p);

        // Act
        var result = api.sinceReview(full, ignored -> {});

        // Assert
        assert result.files().isEmpty() : "Target-only merge";
    }
}
```

Keep each case independent. Use [shared fixtures](support/reviews) for mechanics. `ReviewSamples` provides synthetic input. `Loopback` owns the client and server for one scenario. `AssignedReview` opens a queue and `SwingFixture` drives rendered links. Keep the decisive inputs and expectations in the case. Use `Checks.rejection` to capture a specific exception type and assert the reason separately from recovery tests.

For a bug fix, first confirm the failing assertion shows the observed symptom. For a refactor, start green and preserve the existing guarantees. For responsiveness work, run `./build.sh --test Switching LargeDiff` before and after the change on the same runtime. Check the slowest selection alongside typical timings, allocation and HTTP counts. Headless checks cannot detect a delayed paint in the running IDE.
