# Bitbucket Reviews for Rider

This Java 21 plugin reviews assigned Bitbucket Data Center PRs across repositories without requiring a checkout. Read [README.md](README.md) for setup and [SPECIFICATION.md](SPECIFICATION.md) for the workflow and acceptance checks. Check the working tree and any local instructions before editing.

## Build and test

- Use TDD for behavior changes. Extend the owning suite and run it with `./build.sh --test Switching` (substitute the appropriate suite names). Confirm the failing assertion reproduces the missing behavior. Fix fixture or compilation errors before counting a test as red. Implement, rerun and refactor while green. For a structural refactor, start with a green baseline and preserve the existing behavior.
- For every bug reproduced with Computer Use or other manual testing, add or extend an automated regression test in the same change. Recreate the starting state and action sequence with synthetic data. Exercise the affected controls and assert the user-visible result. For example, open an authored PR from Discussion and verify that Changes shows files and Commits shows messages in either order.
- Confirm the test fails for the observed reason before fixing the bug and passes afterward. If the fix already exists, check the test against the pre-fix revision in an isolated build when available. Repeat the original steps in Rider when authorized. Report the failing symptom, the automated result and any behavior that still requires manual verification.
- `./build.sh` compiles against the local Rider SDK, runs assertions on the packaged JAR with headless Swing and a loopback HTTP server, then produces `build/BitbucketReviews.zip`. A failed run can leave an older ZIP. Check the exit status.
- On macOS the default SDK is `~/Applications/Rider.app/Contents`. Override `RIDER_HOME` and `JDK_HOME` as described in the README. Check the supported build range in `resources/META-INF/plugin.xml`.
- Run `./test/rider-smoke.sh` after packaging. It checks Rider’s boot classpath and starts an isolated profile under `build/`. If the profile lacks a license, report discovery separately from factory activation.
- For an authorized install, bump the descriptor version and update the README. Verify the installed version and exercise the changed controls in Rider. Check for plugin exceptions. Restore temporary filters and remove only your own test data with the required permission.

## Test philosophy

- Start with a promise to a reviewer, author or API consumer. Name the action, the production decision it forces and the observable result. A refactor that preserves the promise should keep the test green. Avoid assertions on private helpers, diagnostic logs, framework internals or how many times internal collaborators call one another.
- Give each behavior one owner. Use the lightest setup that exercises the actual decision. Put direct rules in `test/rules`, headless interactions in `test/ui`, and Bitbucket request, response and recovery scenarios in `test/loopback`. Exercise packaged Rider integration through the smoke probe. See [the suite guide](test/README.md).
- Name new and revised cases `whenCondition_expectedOutcome`. Use one explicit `// Arrange`, `// Act`, `// Assert` sequence per case or data row, with blank lines between sections. Put prerequisite actions in Arrange. Capture the deciding action's result in Act. A second action after an assertion belongs in a separate case.
- Check one outcome per case, such as the exact return or rejection, observable state, or external effect. Separate a rejection reason from the persisted aftermath. Reopen saved state through production code. Parameterize inputs with the same assertion shape and give different outcomes their own cases.
- Keep the distinguishing inputs and expected results in the test. Reuse setup and actions in `test/support`. Use the real parser, cache, storage path and Swing controls where relevant. Substitute only external boundaries, such as Bitbucket on loopback. Keep tests independent of suite order, local profiles, real services and wall-clock sleeps.
- Treat user-visible responsiveness and resource limits as observable requirements. Deterministic checks can count outgoing HTTP requests, rendered rows, file reads or scanned candidates when they protect those requirements. Keep timing and allocation measurements separate from correctness assertions.

## Code map and invariants

Each folder under `src/reviews` is one feature and one Java package. A package may use only the ones listed above it.

| Package | Owns |
| --- | --- |
| `model` | `Pull`, `Change`, `Details`, deadline parsing and JSON access. No I/O or Swing. |
| `ui` | Colors and plain controls shared by features. |
| `discussion` | Markdown, emoji, reactions, the rendered `Discussion` and its views. |
| `bitbucket` | HTTP, caching, comparisons, server profiles and the saved token. |
| `drafts` | Saved drafts, batch submission, the comment form and the drafts tab. |
| `queue` | The queue tabs and filters, row text, visible file counts, polling, alerts and the author badge. |
| `diff` | File tree, inline threads and unresolved navigation. |
| `worktree` | The Working Tree Diff tool window: parent branch lookup, comparison, conflict check and refresh. The only package that uses the Git plugin. |
| `reviews` | `ReviewsWindow`, `ReviewSession`, `OpenReview`, `ReviewActions`, `ReviewPanel`, `ReviewHeader` and `ReviewDialog`, which connect the features. |

- `build.sh` compiles the packages in this order, so a reverse import fails the build. Add a new package to its `packages` list. When two features need the same code, move it to the earliest package that fits. When a feature needs something from the window, pass a callback.
- Put new code in the package of its feature and keep members package-private until another package needs them. `reviews` should connect features, so move logic that belongs to one feature out of it.
- The Git plugin is an optional dependency. `working-tree.xml` registers `WorkingTreeWindow` when that plugin is enabled, so no other package may use `worktree`. `GitWorkingTree` talks to Git and Rider’s comparison panel. `WorkingTreePanel` decides when to compare and what to redraw.
- `plugin.xml` names `ReviewsWindow` and `ReviewDiff` by their full class names, and `working-tree.xml` names `WorkingTreeWindow`. Update them when moving either, then run the smoke check.
- `ReviewSession` owns the connection, refresh timer, queue updates and background jobs. `OpenReview` owns the selected review, its loads, diff window and drafts. `ReviewActions` confirms and sends votes, comments, reactions and draft changes. Return UI updates through `onUi`. Invalidate late responses on selection changes, cancellation and disposal. Scope listeners to the owning panel or viewer.
- `Bitbucket` coordinates review reads, revision checks, writes and cache invalidation. `BitbucketHttp` owns transport, response limits and pagination. Follow the server’s `nextPageStart`. `ReviewChanges` validates both hashes on every changes page and shares comparison logic across queue counts and opened reviews. `Pull`, `Deadline` and `ServerSettings` handle reviewer state and configuration.
- `QueuePanel` owns the queue rows, filters and selection. `ReviewPanel` owns the review tabs and restores their state. `ReviewHeader` owns the title, reviewers and Review menu. `DiscussionView` shares one sanitized `Discussion` between the tab and inline threads. `ReviewDialog` owns the modeless diff controls. `ReviewDiff` adds inlays and gutter actions to Rider's viewer. `ChangedFiles` and `CommentNavigation` own file progress and navigation. Compare the authenticated reviewer’s `lastReviewedCommit` with the source head. Keep full and range progress separate. Preserve old paths for renames and translate Rider’s zero-based lines to Bitbucket’s one-based anchors.
- `Drafts` and `DraftPanel` keep plaintext drafts local to the server, account and PR. Preserve revision and anchor data. Revalidate each write. Batch posts are sequential. Stop on failure, retain unsent drafts and require manual reconciliation of uncertain delivery. Voting and thread resolution are independent actions.

## UI responsiveness, performance and memory

- Every change must keep Rider smooth, with no perceptible pauses or micro-lags. Treat a brief hitch during typing, scrolling, hovering, switching PRs or tabs, opening diffs, navigating comments or refreshing in the background as a regression to investigate.
- Measure the affected path before and after changes on the same JetBrains Runtime. Check first use, repeated interactions and the slowest samples. A good average can hide a stall. Measure event dispatch thread (EDT) work, allocations, retained data and request counts as relevant. Report what was measured and any verification gaps. Avoid machine-specific timing thresholds.
- Keep network and file I/O, parsing, comparisons and expensive preparation off the EDT. Apply small UI updates, preserve selection and scroll position, and avoid rebuilding unaffected models. Coalesce redundant work, cancel obsolete requests and keep caches bounded by size and entry count.
- Use `./build.sh --test Switching LargeDiff` for repeated PR selections and 9,000-file navigation. Headless checks measure synchronous work. For authorized Rider verification, also watch for delayed paints, focus changes and pauses while background tasks complete.
- Avoid expanding every folder in large trees, scanning from the beginning on each navigation step or loading file bodies before a diff or preview needs them. Preserve cancellation and page limits. Release obsolete models, listeners and inlays. Check both memory and request counts when adjusting page sizes.

## Privacy and release

- Use synthetic fixtures. Exercise POST, PUT and DELETE only on loopback during verification. In live Rider, inspect the queue and diffs, preview a batch and cancel. Do not post comments, click reaction counts, resolve threads, vote or change review status while testing.
- Keep tokens in Rider Password Safe and server profiles outside the repo. Keep real hostnames, identities, PR data, screenshots, logs and local paths out of fixtures, docs and commits.
- Commit each green logical change separately. Review the diff, run `git diff --check` and verify the configured author and committer use a public-safe identity. Keep generated files under ignored `build/`. Push only when authorized and verification has passed.
