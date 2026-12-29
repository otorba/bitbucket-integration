# Bitbucket Reviews for Rider

This Java 21 plugin reviews assigned Bitbucket Data Center PRs across repositories without requiring a checkout. Read [README.md](README.md) for setup and [SPECIFICATION.md](SPECIFICATION.md) for the workflow and acceptance checks. Check the working tree and any local instructions before editing.

## Build and test

- Use TDD for behavior changes. Extend the production-path tests in `test/reviews/Checks.java` or `ServerChecks.java`. Run `./build.sh` and confirm the failing assertion reproduces the missing behavior. Fix fixture or compilation errors before counting a test as red. Implement, rerun and refactor while green.
- For every bug reproduced with Computer Use or other manual testing, add or extend an automated regression test in the same change. Recreate the starting state and action sequence with synthetic data. Exercise the affected controls and assert the user-visible result. For example, open an authored PR from Discussion and verify that Changes shows files and Commits shows messages in either order.
- Confirm the test fails for the observed reason before fixing the bug and passes afterward. If the fix already exists, check the test against the pre-fix revision in an isolated build when available. Repeat the original steps in Rider when authorized. Report the failing symptom, the automated result and any behavior that still requires manual verification.
- `./build.sh` compiles against the local Rider SDK, runs assertions on the packaged JAR with headless Swing and a loopback HTTP server, then produces `build/BitbucketReviews.zip`. A failed run can leave an older ZIP. Check the exit status.
- On macOS the default SDK is `~/Applications/Rider.app/Contents`. Override `RIDER_HOME` and `JDK_HOME` as described in the README. Check the supported build range in `resources/META-INF/plugin.xml`.
- Run `./test/rider-smoke.sh` after packaging. It checks Rider’s boot classpath and starts an isolated profile under `build/`. If the profile lacks a license, report discovery separately from factory activation.
- For an authorized install, bump the descriptor version and update the README. Verify the installed version and exercise the changed controls in Rider. Check for plugin exceptions. Restore temporary filters and remove only your own test data with the required permission.

## Code map and invariants

- `ReviewsWindow.Session` owns the connection, refresh timer, background jobs and modeless diff. Keep network and parsing work off Swing’s event dispatch thread. Return UI updates through `onUi`. Invalidate late responses on selection changes, cancellation and disposal. Scope listeners to the owning panel or viewer.
- `Bitbucket` owns HTTP, pagination, revision checks and write payloads. Follow the server’s `nextPageStart` and verify both hashes on every changes page. `Pull`, `Deadline` and `ServerSettings` handle reviewer state and optional configuration.
- `ReviewPanel`, `ChangedFiles` and `ReviewDiff` share a selection. Compare the authenticated reviewer’s `lastReviewedCommit` with the source head. Keep full and range progress separate. Preserve old paths for renames and translate Rider’s zero-based lines to Bitbucket’s one-based anchors. Keep remote content sanitized through `Presentation`.
- `Drafts` and `DraftPanel` keep plaintext drafts local to the server, account and PR. Preserve revision and anchor data. Revalidate each write. Batch posts are sequential. Stop on failure, retain unsent drafts and require manual reconciliation of uncertain delivery. Voting and thread resolution are independent actions.

## Performance

- Measure the affected path before and after changes. `ServerChecks.largeComparison` exercises 9,000 interleaved files, tree order, collapsed folders and wraparound. It reports display time, Swing-thread allocations and navigation time. Compare like runs on the same JBR. Keep assertions deterministic and avoid machine-specific timing thresholds.
- Avoid expanding every folder in large trees, scanning from the beginning on each navigation step or loading file bodies before a diff or preview needs them. Preserve cancellation and page limits. Release obsolete models, listeners and inlays. Check both memory and request counts when adjusting page sizes.

## Privacy and release

- Use synthetic fixtures. Exercise POST and PUT only on loopback during verification. In live Rider, inspect the queue and diffs, preview a batch and cancel. Do not post comments, resolve threads, vote or change review status while testing.
- Keep tokens in Rider Password Safe and server profiles outside the repo. Keep real hostnames, identities, PR data, screenshots, logs and local paths out of fixtures, docs and commits.
- Commit each green logical change separately. Review the diff, run `git diff --check` and verify the configured author and committer use a public-safe identity. Keep generated files under ignored `build/`. Push only when authorized and verification has passed.
