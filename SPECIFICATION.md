# Bitbucket Reviews for Rider

## Purpose

Let a reviewer find assigned Bitbucket Data Center pull requests across repositories, read the changes and discussion, and respond in Rider without checking out a branch. Keep server connections, credentials and team-specific rules outside the project.

## Switching and caching

* Open two reviews and return to the first within 30 seconds. Expect no detail requests on return. Restore the selected tab, resolved-thread visibility, scroll positions, expanded folders and file selection by revision. Keep full and incremental views separate. Release inactive Swing documents and models.
* Coalesce concurrent loads of the same review, comparison or file revision. Prioritize the selected tab on cold opens and debounce cold keyboard navigation. Discard responses after cancellation or a selection change.
* On refresh or after expiry, display matching cached details while rechecking assignment, discussion and build. Reuse unchanged commits and files. Reject obsolete revisions. Always validate writes remotely and invalidate the affected cached data even after uncertain delivery.
* Share immutable text by repository, path and hash across previews and diffs. Share small comparison lists with queue counts. Bound caches by entry count and estimated bytes as documented in the README. Verify eviction, oversized results, account isolation and clearing during an active load.

## Inbox

* Use the authenticated user's identity from the Bitbucket REST response. Load every page of open reviewer assignments and check membership against each PR's reviewer list. Include both project and repository in the identifier because PR numbers are local to a repository.
* Default to pending reviews. Make drafts, approvals, pinned items and locally reviewed PRs discoverable. Keep pins and local markers separate by account and server. Invalidate the marker when the source tip, comment count or task count changes.
* Show the author, age, target, inferred deadline, build and reviewer status. Support text search, target grouping and sorting by deadline or priority. Pinning takes precedence over sorting.
* Show the number of changed files since the signed-in user’s last Bitbucket review in the queue. Use the same comparison as the diff. Omit counts without a review baseline and show zero immediately for an unchanged tip. Distinguish loading and unavailable counts from confirmed zero. The **New commits** filter includes approved PRs and target-only merges with a count of zero.
* Load visible rows sequentially after scrolling settles. Cancel obsolete requests when the list changes or is hidden. Reuse successful counts on refresh only for the same server, account, PR, source, target and review commits. Never request file bodies, discussion or builds to calculate a count.
* Parse numeric dates and English and Russian month names. Prefer dates close to a deadline label. Avoid unrelated dates in code blocks. If several dates have no label, leave the deadline blank.
* Poll visible queues every 30 seconds and hidden queues with alerts every two minutes. Skip hidden queues without alerts, active diffs and overlapping requests. Back off on failure and retain the ten-minute full refresh.
* A quiet check reads only dashboard pages. Preserve unchanged rows and the selected review when another PR changes. Revalidate changed rows even inside the cache lifetime. Ignore stale results after navigation or a superseding request.
* Mark source changes and comment count increases in the queue. Clear the respective indicators on viewing Changes or Commits and Discussion. Keep them independent of the last server review, file progress and local review markers.
* Optional reminders cover due work, new commits, increases in comment counts and requests waiting only on the current reviewer with a passing build.

Keep the queue near one third of the bottom dock. Stack it above the review in a narrow side dock. Put search and filters above the queue and sorting and visible counts below it. Keep pending and overdue counts independent of active filters. Reserve the status line for connection, progress and errors.

## Authored PR comment badge

* With a saved account, check open authored PRs before opening the tool window. Share one check across projects every two minutes. Stop when disabled or the last window closes. Reset when the account changes and ignore late results.
* Use the authenticated username or slug and the destination repository plus PR number. Establish a quiet baseline, inspect activity only on count increases and include replies on older threads. Ignore self-comments, reviewer assignments, votes and commits.
* Show one dot while any PR has unread feedback. The badge menu opens the selected discussion in Rider. Clear that PR's indicator when the loaded discussion is visible or dismiss all locally. Remove closed PRs. Do not retain comment bodies, load diffs, check builds or query Jira for the badge.

## My PRs

* Show **Assigned** and **My PRs** as separate queue tabs with independent search and version selections. Keep assignment filters and sorting in **Assigned**. Reuse the badge snapshot for the same server and identity. Support on-demand loading when the badge is disabled. Preserve unchanged rows and sort unread feedback first.
* Open Discussion by default with thread locations, nested replies, resolved filtering and local reply drafts. Load only details and activities on a cold open. Share the existing bounded overview cache, separating author and reviewer roles.
* Load the file list and commit history separately on first use. Check the revision and reuse loaded results within the review cache budget. Support native diffs, local file progress, Markdown preview and inline replies.
* Offer **Show in diff** on file and line threads anchored to the full PR. Load missing changes on demand without switching away from Discussion. Follow the latest requested thread, cancel the jump on navigation, and reuse the file tree index for subsequent lookups. Keep inline replies attached to the original thread.
* Recheck identity, open state, authorship, PR key, both revisions and draft status before posting replies. Keep votes, new threads, resolution and the last-review comparison exclusive to assigned reviews.

## Working Tree Diff

* Use a tool window separate from Bitbucket Reviews. Compare the working tree with the last commit shared with the parent branch in `branch.<name>.parent`, so only changes made on the current branch appear. Use the pushed parent unless the local one is ahead of it or has diverged. Use Rider's own change tree and diffs, without actions that change files. When the parent is unset or gone, explain that and offer to select one. Save the choice to the same Git setting.
* Name the branch and its configured parent in one header that wraps instead of cutting a name. Always show the parent on the left of a diff. Offer another parent from the toolbar.
* Refresh after file, branch and repository changes, including unsaved edits to tracked files. Run one comparison at a time, merge bursts and wait at least as long as the last comparison took. A hidden window runs nothing until it is shown.
* While visible, notice changes made outside Rider without waiting for its window to be activated. Check only what the file watcher has already marked, so an idle repository costs no disk access.
* Leave the tree, selection and open diff alone when the files, their status and the shared commit are unchanged. Keep the last files when Git fails. Release the tree when the branch or parent changes.
* Show **Conflicts** when merging the parent into the current commit needs manual resolution, and name the files. Repeat the check only when one of the commits changes.
* Never fetch, merge or change files on its own. Reviews must work without the Git plugin or a checkout.

## Server profiles

The HTTPS URL comes from the user's account settings. Store the personal token in Rider Password Safe, scoped to that server. A project cannot supply the destination or override authentication. The [local profile format](README.md#optional-server-profiles) controls target grouping, priority order and Jira QA checks. Only use the matching profile, and keep the inbox usable when Jira is unavailable.

## Reading a review

Use the effective comparison hashes from the PR changes response. The current target branch may have advanced since the merge base. For a rename, use the old path at the base and the new path at the source tip. For an addition or deletion, leave the absent side empty. Read each side from its own repository.

Show description, changes, commits and discussions. Present a native Rider diff and a sanitized Markdown preview. Hide resolved threads by default and let the reviewer expand them. A response for a previous selection must never replace the current review.

Show emoji and reaction counts on comments and replies using activity metadata. Never fetch remote emoji images. Render known shortcodes outside code samples. Create the picker on demand and preserve Unicode through draft editing, reopening and submission.

Keep the title, branch direction, build, approval count and open tasks visible across tabs. Show individual reviewers on demand. Put the description first in Overview. Group files by directory, support Enter and double-click for diffs, and display comments with indented replies and actions attached to the originating thread. Only plugin-created links may trigger thread actions.

## Diff review

* Use the native viewer for changed files. Scope all decorations to review requests, rebuild them after diff recalculation and release them when the viewer closes. Keep source documents read-only.
* Place matching discussions on their source side and line. Do not guess positions for orphaned anchors. Reuse sanitized thread formatting, replies and resolution confirmations. Map gutter clicks to one-based Bitbucket lines, including deletions and context shifted by earlier changes.
* Navigate unresolved threads in both directions across files in the active comparison. Count each anchored thread once, including file comments. Skip resolved, general, orphaned and out-of-comparison threads. Index targets once per diff dialog in file tree and line order. Scroll existing inlays within a file and load other files only on demand.
* Scope the [navigation shortcuts](README.md#diff-keyboard-shortcuts) to the review diff. Show each shortcut in its button tooltip and use the same controls for mouse and keyboard navigation.
* Share file progress and next-unreviewed navigation between the tree and the diff. Store progress locally per server, reviewer, PR and effective comparison. Follow the tree order across folders, skip checked files, wrap once and disable the action if no other unchecked file exists. Neither opening nor checking a file writes to Bitbucket.

## Incremental comparison

Use the signed-in reviewer’s lastReviewedCommit as the lower bound and the current source tip as the upper bound. When the commit list proves the path between them is linear, request the direct range and verify both hashes on every page.

After a merge or rewritten history, reuse the current PR file list. Request the reviewed tip’s changes against the PR’s effective base through the source repository’s paged `compare/changes` endpoint, with both revisions pinned by hash. Compare paths, content IDs and executable flags. Keep changed PR files, reversions and conflict resolutions. Exclude files found only in the target branch update. Preserve the reviewed path through renames and pair renamed additions only when the content identifies a unique match. Keep actual file contents lazy. Work and memory should scale with the two PR file lists, independently of the size of the target update.

For a fork, load both range revisions from the source repository. Disable the selector when no baseline exists or no newer commits are present. Restore the full comparison on failure. Keep range anchors and full-comparison deletion anchors separate.

## Review drafts

Save drafts in local application settings per server, account and PR. Preserve reply IDs, paths, line types, comparison hashes and task flags. Require explicit confirmation after previewing the batch. Revalidate each write, stop on failure, retain unsent work and block automatic retries of uncertain deliveries. Prevent stale windows from replacing or resubmitting a newer queue. A batch cannot vote or resolve threads.

## Responding

Offer general comments, file and line comments, replies, blocking tasks, thread resolution and review status controls. Confirm each operation before sending it. Recheck account, assignment, open state, draft state, reviewer status and both commits. Stop if anything changed. The read and write are separate REST requests. Do not retry an uncertain submission automatically.

Authors and reviewers can hover over a reaction in Discussion, the diff or the picker to see names from the activity feed without extra requests. Mark the current user. A click on a displayed reaction in Discussion or the diff toggles it immediately. Keep confirmation for picker choices. Validate the same account, role and PR revision before a bodyless PUT or DELETE. Use the reply’s own ID when reacting to a reply. After a successful direct toggle, update both views in place and hide a count that reaches zero.

## Acceptance checks

1. A fresh setup has no default server. Jira remains disabled without a matching opt-in profile.
2. Loading a synthetic inbox across pages excludes unassigned PRs. Verify sorting, filters, QA states and missing Jira responses.
3. Exercise an addition, a deletion and a rename across repositories. Confirm Markdown rendering strips active and remote content.
4. Switch PRs and confirm stale controls clear. Simulate a changed head, changed target, changed account and lost assignment. No review operation should reach the fixture in these cases.
5. Reload edited drafts and check account isolation, stale revisions, changed reviewer state, partial batch delivery and duplicate prevention. Verify range selection on a fork and rejection of mismatched revision hashes.
6. Display the queue without selecting a PR. Verify visible counts against the comparison, including zero after a target-only merge. Check cancellation, stale results and request counts.
7. Check review payloads only against the loopback fixture. In a live account, verify the inbox, discussion, Markdown and source diffs read-only.
8. Switch from **Assigned** to **My PRs** and back. Verify each search and version filter survives. Open an authored PR, read Discussion, inspect Changes and Commits, open a diff and revisit both loaded tabs without fetching the lists again.
9. From a newly opened authored PR, use **Show in diff** before visiting Changes. Verify the file, side and line, open the inline reply editor and cancel. Check a repeat jump and confirm that navigation during loading abandons the jump.
10. Open a thread from Discussion and use the unresolved arrows to navigate within a file and across files. Check the counter, wraparound in both directions and unchanged file checkmarks. Showing resolved threads must leave the count unchanged. With no eligible threads, both arrows must be disabled.
11. Focus the diff editor and use the shortcuts for next and previous unresolved comment, then next unreviewed file. Verify the file, counter and unchanged progress after each jump. Confirm disabled buttons cannot be triggered by keyboard.
12. Insert emoji in a reply and cancel. Hover over reaction counts in Discussion, in the diff and in the React picker. Cancel the picker. Only click reaction counts on loopback. Check addition, removal, stale accounts and stale revisions there.
13. Open **Working Tree Diff** on a branch without a parent, select one and check the files. Edit a file without saving, save it, commit and switch branches. Each step must update the list without moving the selection. Check **Conflicts** against a branch that Bitbucket marks as conflicted.

See the [Bitbucket Data Center REST reference](https://developer.atlassian.com/server/bitbucket/rest/v1002/api-group-pull-requests/) for the PR endpoints.
