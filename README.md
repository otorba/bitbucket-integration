# Bitbucket Reviews for Rider

Review assigned Bitbucket Data Center PRs and reply to comments on your own PRs across repositories in a Rider tool window. The plugin works independently of Bitbucket Integration Pro and Chrome. [SPECIFICATION.md](SPECIFICATION.md) describes the workflow and acceptance checks.

## Install

1. Build with `./build.sh` or use the local `build/BitbucketReviews.zip`.
2. In Rider 2026.1, open **Settings → Plugins → ⚙ → Install Plugin from Disk** and choose the ZIP. Restart only if Rider asks.
3. Open **View → Tool Windows → Bitbucket Reviews** or use Find Action. Open the tool window options (⋯) and choose **Account**, enter the HTTPS Bitbucket base URL, then enter your personal HTTP access token. There is no default server. Use a user token that can access your repositories and perform the review actions you need. Rider Password Safe stores the token for that server. A blank token reuses the saved one.
4. Use the refresh icon in the tool window title bar. **Account** shows the identity Bitbucket returned. The plugin reads the open reviewer dashboard for that account. It never needs a local checkout.

## Review a PR

* **Awaiting me** shows active assignments and pinned items. Switch to **All assigned**, **Drafts**, **Reviewed** or **Approved** for the other groups. Filter by target, type part of a title, repository, branch, number or author, and sort by deadline or Jira priority.
* **New commits** lists assigned PRs updated since your last Bitbucket review, including approved PRs. Each reviewed row shows the number of files changed since that review. A positive count is highlighted. **0 files since review** can mean the author merged the target branch without changing the PR. PRs without a previous review have no count.
* Counts load in the background for visible rows, one PR at a time. **Counting files…** means the result is pending. **Count unavailable** means the comparison failed. Use **Refresh reviews** to retry. Rider reuses successful counts in the current window while the account, PR, source, target and review revisions match.
* The star pins an item to the top. **Review → Mark reviewed** is a private local marker. A changed head or a change in comment or task totals clears it on refresh, including changes you made yourself. Bitbucket approvals are separate.
* **Overview** shows the formatted description. Click the approval count for reviewer names and statuses. Hover over the branch line for the full source revision and over a queue row for its exact deadline and age. **Changes** groups files by directory and shows the previous path for renames. Double-click or press Enter to see the Rider diff between the effective comparison base and reviewed head. For Markdown, **Preview Markdown** shows the rendered result, or the previous content for a deletion. Remote images, scripts and active links are stripped. **Commits** lists commit messages.
* **Discussion** hides resolved threads by default. Read replies below each comment and choose **Show in diff**, **Reply** or **Resolve** on the thread. **Review → Comment** opens a general comment. The same menu contains voting, copy link and browser actions. For a file or line, use **File / line comment** or the diff toolbar action. Confirm the path, one-based source line and line type. Use ADDED for new lines, CONTEXT for unchanged lines on the right, REMOVED for deleted lines on the left, or 0 for a file comment. The diff action preselects the line when Rider supplies a matching editor. A blocking task counts toward Bitbucket's task gate.
* **Save draft** keeps the comment in Rider. **Post now** sends just that comment immediately. Votes and resolution prompt for confirmation. Each write rechecks the signed-in user, open state, author or reviewer role, source and target commits, draft flag and prior reviewer status. These checks and the write are separate REST requests. Refresh after an ambiguous error before retrying. No automatic merging or branch changes occur.
* **Tool window options → Alerts** opts into Rider notifications for new commits, increases in the comment count, due reviews and last-reviewer requests with passing builds.

## My PRs

Choose the **My PRs** tab next to **Assigned** to see your open PRs, including drafts, with unread feedback first. Each tab keeps its own search and version filter. The list shows Bitbucket’s comment and open task counts separately. Select a PR to open **Discussion**, which counts visible threads, including tasks. Choose **Reply** under a thread to respond, then **Save draft** or **Post now**. You can edit and submit saved replies from **My drafts**. Use **Show resolved** for resolved threads.

Choose **Show in diff** under a line or file comment to jump straight to its location, then **Reply** beside the code. The first jump loads the changed file list if needed and fetches only the selected file’s contents. File comments open at the top. General comments, orphaned threads and comments tied to a separate review range stay in **Discussion**.

An orange dot on the Bitbucket Reviews icon means someone else added a comment or reply to one of your open PRs. **New comments on my PRs** takes you directly to the selected discussion in Rider. Viewing the loaded discussion clears that PR’s indicator. **Dismiss all** clears all indicators locally. PRs assigned to you as a reviewer never trigger this dot.

**My PRs** reuses the badge’s dashboard rows, or loads them on demand when the badge is off. **Refresh reviews** updates the current list. Opening an authored PR loads its details and activity, including inline comment locations. **Changes** and **Commits** load separately the first time you open them. Each tab shows its count once loaded. Open a file to see its native diff or preview Markdown. You can reply to existing threads in the diff and track files locally. Voting, starting a new thread, resolving threads and comparing against your last review are available in **Assigned**.

**Tool window options → Comment badge on my PRs** is on by default and independent of **Alerts**. With a saved account, one background check runs across all open Rider projects every two minutes, even before you open the tool window. The first successful check establishes a baseline. Each quiet check reads one page at a time from the author dashboard. Only increases in comment count trigger activity reads. Failures back off to ten minutes.

The dot is local to this Rider session. Reading a PR in another app does not clear it. Edits and additions offset by deletions between checks may go unnoticed.

## Working Tree Diff

The **Working Tree Diff** tool window shows what your checked-out branch changed since its parent branch, including uncommitted edits. It uses the same file tree and diffs as Rider's **Show Diff with Working Tree** and keeps them current while you work. Open it from the tool window bar or **View → Tool Windows → Working Tree Diff**. It is separate from Bitbucket Reviews and needs no Bitbucket account.

* The parent is the `branch.<name>.parent` value in the repository's Git config. If it is missing or names a deleted branch, choose **Select parent branch…** and type to filter the list. The choice is saved to the same setting. The branch icon in the toolbar, after the view options, changes it later.
* The header reads `feature → parent`. Diffs show the parent on the left and your files on the right.
* Files are compared with the last commit your branch shares with the parent, as in a pull request. Work that others added to the parent stays out of the list, before and after you merge it. The window uses the parent's `origin` copy unless your local one has commits that were never pushed.
* The list updates after edits, commits, checkouts and fetches. Unsaved edits to tracked files count. New files appear once you add them to Git. While the window is visible, changes made outside Rider, such as in a terminal or by a coding agent, are picked up within a few seconds without switching to Rider. A hidden window does no work and catches up when you open it.
* **Conflicts** means that merging the parent needs manual resolution. Hover over it for the files. The check uses committed work only. The window never fetches, so fetch first to match Bitbucket's latest state. It needs Git 2.38 or later.
* In a project with several repositories, the window follows the one selected in Rider's branch widget.

The window needs Rider's bundled Git plugin. Without it, the rest of Bitbucket Reviews works as before.

## Finding new activity in assigned reviews

Once the queue has loaded, Rider checks the reviewer dashboard every **30 seconds** while the tool window is visible. With the window hidden it checks every **two minutes** if Alerts is enabled and pauses otherwise. Checks wait while a diff is open or a request is busy. Repeated failures increase the interval up to ten minutes.

* **New comments** marks an increase in Bitbucket’s dashboard comment count since the previous check. Open **Discussion** to clear the indicator. Edits or a deletion and addition with the same net count may go unmarked.
* **New commits** marks a changed source commit. Open **Changes** or **Commits** to clear the indicator. The **New commits** filter and file counts still use your last Bitbucket review.
* These indicators belong to the current session. Viewing a tab never posts anything or changes your review status.

A quiet check requests one GET per dashboard page. Rider keeps the current review open when another PR changes. A full refresh every ten minutes also checks Jira, builds and the selected discussion. **Refresh reviews** runs that check immediately.

## Emoji and reactions

* Choose **Emoji…** in a comment, reply or draft editor to insert one of 30 common emoji at the caret or replace a selection. You can also paste Unicode emoji. Rider displays familiar shortcodes such as `:robot:`, `:sparkles:` and `:thumbsup:` in Markdown prose and leaves code samples unchanged.
* In **Discussion** or the diff, hover over a reaction on a comment or reply to see who reacted. Your name is marked **(you)**. Clicking the emoji or its count immediately adds or removes your reaction without confirmation. The count updates in place after Bitbucket accepts the change.
* To choose another emoji, open **React**. The picker highlights your reactions and shows names on hover for emoji with counts. Select an emoji and confirm the change. **Cancel** sends nothing.
* Names and counts come from the PR activity feed. Hovering makes no requests. Reactions use Bitbucket Data Center’s `comment-likes` endpoint independently of replies, drafts and votes. Available reactions can vary by server.

## Work through a diff

1. Open a file in **Changes**. Check a file in the tree or use **Reviewed locally** in the diff. Rider saves this progress by server, account, PR and comparison hashes. Refreshing the same comparison preserves checks. Changing either revision starts a fresh comparison. These checks never vote or mark the PR reviewed.
2. For comparisons over 500 files, only the first selected file’s folder opens automatically. **Next unreviewed** in either view skips checked files, wraps at the end and stops when no other unchecked file remains. Opening a file leaves its checkmark alone.
3. In the native side-by-side or unified viewer, move over a line number or place the caret to reveal **+**. Click it to open the existing comment form. Verify the proposed source line and line type. **Cancel** discards the form.
4. Read threads beside the corresponding lines. Use **Show resolved** to include closed ones. File comments appear at the beginning of the file. The **Discussion** tab retains general discussions and threads with obsolete anchors. Selecting another PR or refreshing the queue closes the current comparison. Automatic refresh pauses while the diff is open.
5. In **Assigned** or **My PRs**, use the arrows beside the unresolved count to jump to the previous or next open thread. The counter shows your position, for example **Unresolved 2/5**. Navigation follows the file tree, then line number, and wraps in both directions. **Show in diff** starts you at that thread. **Show resolved** leaves the navigation order unchanged.

### Diff keyboard shortcuts

These shortcuts work while the Bitbucket review diff has focus. Hover over a navigation button to see its shortcut.

| Action | macOS | Windows and Linux |
| --- | --- | --- |
| Previous unresolved comment | ⌃⌥⌘↑ | Ctrl+Alt+Shift+3 |
| Next unresolved comment | ⌃⌥⌘↓ | Ctrl+Alt+Shift+4 |
| Next unreviewed file | ⌃⌥⌘→ | Ctrl+Alt+Shift+5 |

## Review changes since your last review

In **Changes**, select **Since my last review** to compare the commit recorded for your Bitbucket reviewer account with the current source tip. After a target branch merge, Rider compares the files the PR changed at each revision. Files inherited only from the target branch are excluded. Reverted PR edits still appear. If both branches touched a PR file, Rider shows the actual two revisions so you can inspect any conflict resolution.

For large ranges, Rider shows how many files have loaded. Uncheck the box to cancel and return to the full PR. The toggle is disabled if Bitbucket has no previous review or the tip is unchanged. The local **Mark reviewed** flag and file checks do not advance this baseline. The **Commits** and **Discussion** tabs still show the full PR.

The file list, previews, diffs and new line comments use the selected comparison. The plugin keeps separate file checks for the two comparisons. Switch back to the full PR to find threads anchored to its old side. If the server cannot supply the requested commits, Rider restores the full comparison and shows an error.

## Prepare and submit comments

* Choose **Save draft** in a general, file, line or reply form. The draft retains its task flag and anchor. **My drafts** lists the comments for this PR. From a diff, the same button returns to the drafts tab.
* Rider saves draft text and targets in its local application settings, scoped to server, account and PR. Drafts are plain text outside Password Safe. Saving, editing or discarding a draft makes no Bitbucket request. Use **Edit** to change the message or task flag. To change the target, recreate the comment on the correct file or thread.
* **Submit review** opens a preview of all drafts. Check the account, PR, revision, targets and text. **Cancel** leaves them untouched. The final **Post** button sends the comments in order with separate requests. Voting and thread resolution remain separate actions.
* The batch stops at the first failure. Confirmed posts leave the queue. If delivery is uncertain, check Bitbucket before continuing. Discard the local copy if it arrived. Otherwise edit and save it to enable submission again. Drafts from an older source or target revision remain readable but block submission until recreated or discarded.

## Optional server profiles

Without a profile the filter lists full target branch names and the plugin makes no Jira requests. To enable custom grouping or Jira checks, create `~/.config/bitbucket-reviews/servers.json` outside the repository. Use the exact base URL from **Account**, including any context path and omitting the trailing slash. Click **Refresh** after editing. Tokens belong only in Password Safe.

```json
{
  "https://code.example.org": {
    "versionPrefix": "train/",
    "jira": true,
    "priorities": ["Urgent", "Critical|High", "Medium", "Low"],
    "qaTypes": ["Story"],
    "testedStatuses": ["Accepted", "7"],
    "testRequiredField": "customfield_12",
    "validationField": "customfield_34",
    "validationOption": "8"
  }
}
```

All example values are fictional. You can list multiple servers. Each profile is optional.

* `versionPrefix` groups matching targets by suffix and puts others under **Other**. With the example above, `train/blue` appears as **blue**. The prefix also limits which targets receive QA checks.
* `jira` enables batched lookups through Bitbucket's Jira integration for issue keys in source branch names. List priority names from highest to lowest, with aliases separated by `|`. The first two ranks receive extra emphasis.
* QA applies to the listed issue types or issues with a nonempty array in `testRequiredField`. Leave both settings out to display priority alone. A matching status name or ID clears the warning. An optional single-select field can also clear it when its option ID matches. Supply `validationField` and `validationOption` together.
* An unavailable Jira connection leaves the queue usable. A missing issue on a configured QA target displays **QA unknown**.

## Switching between reviews

Return to a recently opened PR to see its cached details immediately. Rider remembers the tab, **Show resolved**, scroll positions, selected files and expanded folders for the ten most recent revisions. It restores **Since my last review** while the comparison is cached. Full and incremental comparisons have separate file selections.

After 30 seconds or a full queue refresh, selecting a cached PR also checks the PR, discussion and build in the background. **Refresh reviews** does this for the selected PR right away. An unchanged revision reuses the commits and file list. A new source, target or review commit requires a new comparison. Writes still check current server state.

If the PR or your reviewer status changes between loading the queue and opening the review, Rider refreshes the queue once and reopens the PR if it is still visible. Switching away cancels the reopen. If the refreshed entry still disagrees with Bitbucket, Rider stops and shows the error. This recovery never retries comments, votes or other writes.

Each tool window keeps its own in-memory caches. Reconnecting, changing account or closing the session clears them. Set these optional integers in the server profile above and refresh to adjust the limits. Values range from 0 to 512. Zero disables retention for that limit.

| Setting | Default | What it limits |
| --- | ---: | --- |
| `cachedReviews` | 10 | Number of review snapshots |
| `reviewCacheMiB` | 16 | Review details, rendered description and discussion data |
| `fileCacheMiB` | 32 | Text shared across previews and diffs, up to 512 file revisions |
| `comparisonCacheMiB` | 8 | Comparison results shared with queue counts, up to 128 revisions |

These are estimated retained payload sizes. Active views, in-flight requests and JVM overhead use additional memory. Oversized results are displayed without caching. Large queue comparisons retain only a count until opened.

## Scope of 0.6.15

The **Working Tree Diff** header is now just `feature → parent`, and changing the parent moved to the toolbar.

Look for the speech bubble with a checkmark in Rider’s tool window bar to open Bitbucket Reviews.

Long PR titles stay inside the queue so they cannot cover the file list and intercept clicks. Hover over a row to read the full title.

Rider creates the file tree, commit text and discussion view when you first use them. Assigned reviews show tab counts as soon as the PR finishes loading. Opening a diff from a discussion also prepares the file tree for navigation. Switching PRs cancels obsolete loads and releases the previous review’s documents. Markdown previews download only the displayed revision.

Targets Rider 2026.1 (RD-261). Dates are inferred from the description and should be checked against the author's text.

This release covers assigned reviews and discussions on your own PRs. It omits PR creation, merge, decline, checkout, author readiness tracking, scheduled quiet hours, manually ordered pins, saved custom tabs and preview-to-source range mapping. File previews require UTF-8 text up to 4 MiB. Open the PR in the browser for binaries, larger files or server-truncated change lists.

## Build and verification

The shell scripts use the local Rider SDK and bundled JBR on macOS, plus zip, unzip and Python 3. Set `RIDER_HOME` to the Rider app's Contents directory if it differs from `~/Applications/Rider.app/Contents`. If the runtime lacks javac, set `JDK_HOME` to a JDK compatible with the installed Rider SDK.

```sh
./build.sh
./test/rider-smoke.sh
```

The build compiles Java 21 classes, tests the packaged JAR with a loopback HTTP fixture and headless Swing controls, then writes the ZIP. The smoke script loads classes against Rider's boot libraries and starts a separate headless Rider profile under `build/`. Its test-only starter is excluded from the ZIP. If that profile lacks a license, it reports discovery and skips the in-IDE factory check. Neither script uses a real Bitbucket token or posts live reviews.

While developing, run specific suites with `./build.sh --test Switching LargeDiff`. This compiles the current code and runs only the named suites, leaving the installable ZIP untouched. The [test guide](test/README.md) maps each feature to the production code and suites that cover it.

### Performance checks

Run `./build.sh` with the same Rider runtime when comparing changes. The synthetic checks report queue layout for 500 rows, Overview with 9,000 files, 80 threads and 1,000 commits, file navigation, comment matching, draft counts, batch previews and bounded HTTP reads. Assertions cover request counts, renderer calls, lazy tab content and the number of candidate threads examined per diff.

Allocation figures cover the measured thread during each operation. They exclude other threads, retained heap and the rest of the IDE. Overview measurements start after network loading and Markdown preparation. Treat elapsed times as diagnostics because they vary with JVM warmup and machine load.
