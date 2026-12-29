package reviews;

import com.google.gson.JsonObject;
import com.intellij.credentialStore.*;
import com.intellij.icons.AllIcons;
import com.intellij.diff.*;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.diff.util.*;
import com.intellij.ide.BrowserUtil;
import com.intellij.ide.passwordSafe.PasswordSafe;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.notification.*;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.*;
import com.intellij.openapi.util.Pair;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.util.ui.JBUI;
import com.intellij.openapi.wm.*;
import com.intellij.ui.content.ContentFactory;
import org.jetbrains.annotations.NotNull;
import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.util.List;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import reviews.ReviewChanges.Change;
import static reviews.Bitbucket.*;
import static reviews.BitbucketHttp.link;
import static reviews.Pull.*;
import static reviews.Presentation.*;
import static reviews.ReviewPanel.label;

public final class ReviewsWindow implements ToolWindowFactory, DumbAware {
    private static final String PREFIX = "dev.otorba.bitbucket.reviews.";
    private static final String BADGE = PREFIX + "authorBadge";
    private static final AuthorBadge badge = new AuthorBadge();

    @Override public void init(@NotNull ToolWindow window) {
        badge.attach(window);
        updateBadge(false);
    }

    private static void updateBadge(boolean reconnect) {
        var prefs = PropertiesComponent.getInstance();
        badge.watch(prefs.getBoolean(BADGE, true) ? prefs.getValue(PREFIX + "host", "") : "", reconnect);
    }

    static String token(String server, char[] supplied) {
        var credentials = new CredentialAttributes("Bitbucket Reviews — " + Bitbucket.server(server));
        var safe = PasswordSafe.getInstance();
        if (supplied != null && supplied.length > 0) {
            try {
                var token = new String(supplied).strip();
                safe.set(credentials, new Credentials("personal-token", token));
                return token;
            } finally {
                Arrays.fill(supplied, '\0');
            }
        }
        var existing = safe.get(credentials);
        return existing == null ? null : existing.getPasswordAsString();
    }

    @Override public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow window) {
        var session = new Session(project, window);
        var comments = new JButton();
        badge.bind(window, comments, session::openAuthor, session::visibleAuthorUpdate);
        session.ui.add(comments, BorderLayout.NORTH);
        var content = ContentFactory.getInstance().createContent(session.ui, "", false);
        content.setDisposer(session);
        window.getContentManager().addContent(content);
        session.start();
    }

    private static final class Session implements Disposable {
        private final Project project;
        private final ToolWindow window;
        private final PropertiesComponent prefs = PropertiesComponent.getInstance();
        private final ReviewPanel ui = new ReviewPanel(this::select, this::threadAction, this::changeComparison);
        private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
        private final ActivityTimer timer;
        private Future<?> checking;
        private int checkGeneration;
        private final QueueCounts counts;
        private final Set<String> seen = new HashSet<>();
        private String host = "", scope = "", account = "";
        private String pendingAuthor;
        private long authorTime;
        private Bitbucket api;
        private boolean disposed, busy, alerts;
        private String notice = "";
        private int selection, fileRequest;
        private ReviewDialog review;
        private Drafts drafts;
        // Details, range and file loads replace one another. Writes and queue counts run independently.
        private Future<?> loading;

        Session(Project project, ToolWindow window) {
            this.project = project;
            this.window = window;
            counts = new QueueCounts(ui.queue, (pull, done) -> {
                var client = api;
                return background(() -> client.countSinceReview(pull), done::accept, error -> done.accept(COUNT_UNAVAILABLE));
            });
            timer = new ActivityTimer(
                () -> api != null && !disposed && review == null && !busy && checking == null &&
                    (loading == null || loading.isDone()),
                window::isVisible, () -> alerts, () -> refreshAssigned("", 0), this::checkActivity);
            ui.addPropertyChangeListener("myPRs", event -> {
                if (!ui.mine()) pendingAuthor = null;
                else if (!account.isEmpty() && !authorUpdate()) refresh();
            });
            ui.addPropertyChangeListener("loadTab", event -> loadAuthorTab((int) event.getNewValue()));
            ui.addPropertyChangeListener("toggleReaction", event -> toggleReaction((Reaction) event.getNewValue()));
            ui.addHierarchyListener(e -> {
                if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0) visibleAuthorUpdate();
            });
            ui.discussion.conversation.addHierarchyListener(e -> {
                if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0) readAuthor();
            });
            alerts = prefs.getBoolean(PREFIX + "alerts", false);
            window.setTitleActions(List.of(new DumbAwareAction("Refresh reviews", null, AllIcons.Actions.Refresh) {
                @Override public void actionPerformed(@NotNull AnActionEvent e) { refresh(); }
            }));
            window.setAdditionalGearActions(new DefaultActionGroup(
                new DumbAwareAction("Account…") {
                    @Override public void actionPerformed(@NotNull AnActionEvent e) { if (!busy) configure(); }
                },
                new ToggleAction("Comment badge on my PRs") {
                    @Override public boolean isSelected(@NotNull AnActionEvent e) { return prefs.getBoolean(BADGE, true); }
                    @Override public void setSelected(@NotNull AnActionEvent e, boolean value) {
                        prefs.setValue(BADGE, value, true);
                        updateBadge(false);
                    }
                    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.EDT; }
                },
                new ToggleAction("Alerts") {
                    @Override public boolean isSelected(@NotNull AnActionEvent e) { return alerts; }
                    @Override public void setSelected(@NotNull AnActionEvent e, boolean value) {
                        alerts = value;
                        prefs.setValue(PREFIX + "alerts", value);
                    }
                    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.EDT; }
                }));
            ui.pin.addActionListener(e -> {
                var p = ui.queue.getSelectedValue();
                p.pinned = !p.pinned;
                prefs.setValue(scope + "pin." + p.key, p.pinned);
                ui.render(false);
            });
            ui.mark.addActionListener(e -> {
                var p = ui.queue.getSelectedValue();
                p.reviewed = !p.reviewed;
                prefs.setValue(scope + "seen." + p.key, p.reviewed ? p.snapshot() : null);
                ui.mark.setText(p.reviewed ? "Return to queue" : "Mark reviewed");
                ui.render(false);
                updateTitle();
            });
            ui.open.addActionListener(e -> BrowserUtil.browse(host + link(ui.queue.getSelectedValue())));
            ui.copy.addActionListener(e -> CopyPasteManager.getInstance()
                .setContents(new StringSelection(host + link(ui.queue.getSelectedValue()))));
            ui.approve.addActionListener(e -> vote(ui.approve.getText(), ui.selected.pull().approved ? "UNAPPROVED" : "APPROVED"));
            ui.needs.addActionListener(e -> vote(ui.needs.getText(),
                "NEEDS_WORK".equals(ui.selected.pull().status) ? "UNAPPROVED" : "NEEDS_WORK"));
            ui.drafts.submit.addActionListener(e -> submitReview());
            ui.drafts.add.addActionListener(e -> ui.comment.doClick());
            ui.drafts.edit.addActionListener(e -> compose(null, null, 0, "", ui.drafts.list.getSelectedIndex()));
            ui.drafts.discard.addActionListener(e -> {
                if (busy) return;
                int index = ui.drafts.list.getSelectedIndex();
                var store = drafts;
                if (JOptionPane.showConfirmDialog(ui, label("Discard local draft for " + ui.drafts.list.getSelectedValue().target() + "?"),
                        "Discard draft", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION && store == drafts)
                    changeDrafts(() -> store.remove(index));
            });
            ui.comment.addActionListener(e -> compose(null, null, 0, ""));
            ui.inline.addActionListener(e -> compose(null, ui.files.selectedFile(), 0, ""));
            ui.preview.addActionListener(e -> view(ui.files.selectedFile(), true, null));
            ui.files.addPropertyChangeListener("fileReviewed", e -> {
                var d = ui.selected;
                ui.files.save(prefs, progressKey(d.pull(), d != ui.full), d);
            });
            ui.diff.addActionListener(e -> view(ui.files.selectedFile(), false, null));
        }

        private String progressKey(Pull p, boolean range) {
            return scope + (range ? "rangeFiles." : "files.") + p.key;
        }

        private void cancelLoad() {
            if (loading != null) loading.cancel(true);
            loading = null;
        }

        private void changeComparison() {
            if (review != null) review.doCancelAction();
            int ticket = ++selection;
            var full = ui.full;
            cancelLoad();
            if (!ui.since.isSelected()) {
                ui.comparison(full, prefs.getList(progressKey(full.pull(), false)));
                ui.status.setText(notice);
                return;
            }
            var client = api;
            var cached = client.cachedRange(full);
            if (cached != null) {
                ui.comparison(cached, prefs.getList(progressKey(full.pull(), true)));
                ui.status.setText(notice);
                return;
            }
            loading = background(() -> client.sinceReview(full, count -> onUi(() -> {
                if (ticket == selection) ui.loadingChanges(count);
            })), result -> {
                if (ticket != selection) return;
                fileRequest++;
                ui.comparison(result, prefs.getList(progressKey(full.pull(), true)));
                ui.status.setText(notice);
            }, error -> {
                if (ticket != selection) return;
                ui.comparison(full, prefs.getList(progressKey(full.pull(), false)));
                ui.showError(error);
            });
        }

        private void toggleReaction(Reaction reaction) {
            if (busy) return;
            var discussion = ui.discussion.model;
            var pull = ui.selected.pull();
            var client = api;
            beginRequest();
            ui.status.setText("Updating reaction…");
            background(() -> reaction.toggle(client, pull), mine -> {
                busy = false;
                if (discussion != ui.discussion.model) return;
                ui.discussion.reacted(reaction, mine);
                ui.status.setText(notice);
            }, error -> {
                busy = false;
                if (discussion != ui.discussion.model) return;
                ui.showError(error);
                refresh(ui.status.getText());
            });
        }

        private void threadAction(String action, JsonObject thread) {
            if ("reply".equals(action)) compose(thread, null, 0, "");
            else if ("react".equals(action)) {
                var current = ui.selected;
                var p = current.pull();
                var picker = new EmojiPicker(thread, p.me);
                picker.choose(owner(), "Reactions to comment #" + str(thread, "id"));
                if (picker.code == null || current != ui.selected) return;
                String code = picker.code;
                boolean remove = picker.remove;
                String operation = (remove ? "Remove " : "Add ") + EmojiPicker.glyph(code)
                    + (remove ? " from" : " to") + " comment #" + str(thread, "id");
                if (confirm(operation, p) && current == ui.selected)
                    submit(() -> { api.react(p, thread, code, remove); return null; });
            } else if ("resolve".equals(action)) {
                var p = ui.selected.pull();
                if (confirm("Resolve thread #" + str(thread, "id"), p))
                    submit(() -> { api.resolve(p, thread); return null; });
            } else if ("diff".equals(action)) {
                if (ui.since.isSelected() && ui.selected == ui.full) return;
                var anchor = object(thread, "anchor");
                var file = ui.fileForAnchor(anchor);
                if (file == null) ui.status.setText("This thread refers to a file outside the current changes.");
                else view(file, false, thread);
            }
        }

        void start() {
            host = prefs.getValue(PREFIX + "host", "");
            if (!host.isBlank()) connect(host, null);
            timer.start();
        }

        @Override public void dispose() {
            disposed = true;
            if (review != null) review.doCancelAction();
            timer.stop();
            counts.dispose();
            pool.shutdownNow();
            if (api != null) api.close();
        }

        private void configure() {
            var url = new JTextField(host, 38);
            var password = new JPasswordField(38);
            var form = new Object[]{label(account.isEmpty() ? "" : account + "   ·   " + host), "Bitbucket Data Center URL (https://…)", url, "Personal HTTP access token", password,
                "Stored in Rider Password Safe for this server. Leave blank to use a saved token."};
            if (JOptionPane.showConfirmDialog(ui, form, "Bitbucket account", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
            try {
                connect(Bitbucket.server(url.getText()), password.getPassword());
            } catch (IllegalArgumentException ex) {
                ui.status.setText("Enter a valid HTTPS Bitbucket URL.");
            } finally {
                password.setText("");
            }
        }

        private void connect(String server, char[] supplied) {
            beginRequest();
            ui.status.setText("Opening Bitbucket account…");
            background(() -> token(server, supplied), token -> {
                if (token == null || token.isBlank()) {
                    busy = false;
                    ui.status.setText("No saved token for this server. Open Account to enter one.");
                    return;
                }
                if (api != null) api.close();
                api = new Bitbucket(server, token);
                host = server;
                prefs.setValue(PREFIX + "host", host);
                if (supplied != null) updateBadge(supplied.length != 0);
                account = notice = "";
                authorTime = 0;
                ui.authored(Map.of(), false);
                window.setTitle("");
                seen.clear();
                ui.display(List.of());
                busy = false;
                refreshAssigned("", 0);
            }, this::failed);
        }

        private void beginRequest() {
            busy = true;
            if (checking != null) {
                checkGeneration++;
                checking.cancel(true);
                checking = null;
            }
        }

        private void checkActivity() {
            if (account.isEmpty()) {
                refresh();
                return;
            }
            var client = api;
            var rows = ui.pulls();
            int generation = checkGeneration, ticket = selection, request = fileRequest;
            checking = background(() -> client.inbox(rows), inbox -> {
                if (generation != checkGeneration) return;
                checking = null;
                timer.succeeded(false);
                if (inbox == null || ticket != selection || request != fileRequest || review != null) return;
                showInbox(inbox, notice, false);
            }, error -> {
                if (generation != checkGeneration) return;
                checking = null;
                timer.failed();
            });
        }

        private void refresh() { refresh(""); }

        private void refresh(String warning) { refresh(warning, 0); }

        private void refresh(String warning, int retryTicket) {
            if (!ui.mine() || account.isEmpty()) {
                refreshAssigned(warning, retryTicket);
                return;
            }
            if (busy) return;
            beginRequest();
            var client = api;
            ui.status.setText("Refreshing my PRs…");
            background(() -> client.authored(null), result -> {
                busy = false;
                if (retryTicket != 0 && retryTicket != selection) return;
                notice = warning;
                ui.status.setText(notice);
                showAuthorRows(result, retryTicket != 0);
            }, this::failed);
        }

        private void refreshAssigned(String warning, int retryTicket) {
            if (busy) return;
            if (api == null) { configure(); return; }
            beginRequest();
            ui.status.setText("Refreshing assigned reviews…");
            background(api::inbox, inbox -> {
                busy = false;
                if (retryTicket != 0 && retryTicket != selection) return;
                timer.succeeded(true);
                showInbox(inbox, warning, retryTicket != 0);
            }, error -> {
                busy = false;
                timer.failed();
                if (retryTicket == 0) ui.showError(error);
                else if (retryTicket == selection) ui.loadFailed(error, null);
            });
        }

        private void showInbox(Inbox inbox, String warning, boolean retry) {
            if (!account.equals(inbox.user())) {
                authorTime = 0;
                ui.authored(Map.of(), false);
            }
            scope = PREFIX + host + "/" + inbox.user() + "/";
            account = inbox.user();
            notice = warning.isEmpty() ? (inbox.jiraFailed() ? "Jira unavailable" : "") : warning;
            ui.display(inbox.pulls(), retry, (p, old) -> {
                p.pinned = prefs.getBoolean(scope + "pin." + p.key);
                String mark = scope + "seen." + p.key;
                p.reviewed = p.snapshot().equals(prefs.getValue(mark));
                if (!p.reviewed) prefs.unsetValue(mark);
                if (alerts && !p.draft && !p.reviewed) {
                    if (urgent(p)) notifyOnce(p, "Due for review", p.due.toString());
                    if (p.newCommits || old != null && !old.head.equals(p.head)) notifyOnce(p, "New commits", p.head);
                    if (old != null && p.comments > old.comments) notifyActivity(p, "New comments");
                    if (p.lastCandidate && "Build passed".equals(p.build)) notifyOnce(p, "Last reviewer", p.head);
                }
            });
            updateTitle();
            if (ui.mine() && ui.isShowing()) {
                ui.status.setText(notice);
                if (!authorUpdate() && authorTime == 0) refresh();
            }
        }

        private void openAuthor(String key) {
            pendingAuthor = key;
            if (!ui.mine()) ui.queues.setSelectedIndex(1);
            else if (!account.isEmpty() && !authorUpdate()) refresh();
        }

        private void visibleAuthorUpdate() {
            if (ui.isShowing() && ui.mine() && !disposed) authorUpdate();
        }

        private boolean authorUpdate() {
            var latest = badge.current(host, account);
            if (latest == null) return false;
            if (!busy) showAuthorRows(latest, false);
            return true;
        }

        private void showAuthorRows(AuthorCheck check, boolean retry) {
            if (check.started() > authorTime || retry) {
                authorTime = check.started();
                ui.authored(check.rows(), retry);
            }
            if (pendingAuthor != null) {
                String key = pendingAuthor;
                pendingAuthor = null;
                ui.openAuthor(key);
            }
        }

        private void readAuthor() {
            if (ui.full == null || !ui.full.pull().authored || !ui.discussion.conversation.isShowing()) return;
            var latest = badge.current(host, account);
            if (latest == null) return;
            var p = ui.full.pull();
            var row = latest.rows().get(p.key);
            if (row != null && row.unreadComments && row.sameComparison(p) && p.observed >= row.observed) {
                badge.dismiss(p.key);
                ui.queue.repaint();
            }
        }

        private void updateTitle() {
            int pending = 0, overdue = 0;
            for (var p : ui.pulls()) {
                if (p.pending()) {
                    pending++;
                    if (p.due != null && p.due.isBefore(java.time.LocalDate.now())) overdue++;
                }
            }
            window.setTitle(pending + " pending" + (overdue == 0 ? "" : "  ·  " + overdue + " overdue"));
        }

        private void notifyOnce(Pull p, String event, String revision) {
            if (seen.add(scope + event + p.key + "/" + revision)) notifyActivity(p, event);
        }

        private void notifyActivity(Pull p, String event) {
            NotificationGroupManager.getInstance().getNotificationGroup("Bitbucket Reviews")
                .createNotification(event, org.jsoup.nodes.Entities.escape(p.key + "   " + p.title),
                    NotificationType.INFORMATION).notify(project);
        }

        private void select(Pull p) {
            drafts = null;
            int ticket = ++selection;
            if (review != null) review.doCancelAction();
            cancelLoad();
            if (p == null) {
                ui.status.setText(notice);
                return;
            }
            var client = api;
            var cached = client.cached(p);
            boolean fresh = cached != null && client.fresh(cached, p);
            if (cached != null && (!p.authored || fresh)) {
                display(cached);
                if (fresh) return;
            }
            ui.status.setText((cached == null ? "Loading " : "Refreshing ") + p.key + "…");
            int tab = ui.tabs.getSelectedIndex(), request = fileRequest;
            boolean navigating = cached == null && EventQueue.getCurrentEvent() instanceof java.awt.event.KeyEvent;
            loading = background(() -> {
                if (navigating) Thread.sleep(80);
                return client.overview(p, tab);
            }, result -> {
                if (selection == ticket && request == fileRequest) display(result);
            }, error -> {
                if (selection != ticket || request != fileRequest) return;
                ui.loadFailed(error, busy ? null : () -> refresh("", ticket));
            });
        }

        private void loadAuthorTab(int tab) {
            if (review != null) review.doCancelAction();
            cancelLoad();
            var client = api;
            var current = ui.full;
            int request = ++fileRequest, ticket = selection;
            ui.status.setText(tab == 1 ? "Loading changes…" : "Loading commits…");
            loading = background(() -> client.authorTab(current, tab), result -> {
                if (ticket != selection || request != fileRequest) return;
                ui.status.setText(notice);
                ui.authorTab(result);
            }, error -> {
                if (ticket != selection || request != fileRequest) return;
                if (error instanceof ReviewChanged) ui.loadFailed(error, busy ? null : () -> refresh("", ticket));
                else ui.showError(error);
            });
        }

        private void display(Overview result) {
            var p = result.data().pull();
            drafts = new Drafts(prefs, scope, p);
            var initial = ui.initial(api, result.data());
            ui.status.setText(notice);
            ui.details(result.data(), initial, result.html(), result.discussion(),
                prefs.getList(progressKey(p, initial != result.data())));
            ui.showDrafts(drafts);
            readAuthor();
        }

        private void vote(String action, String status) {
            var p = ui.selected.pull();
            if (confirm(action, p)) submit(() -> { api.vote(p, status); return null; });
        }

        private Component owner() { return review == null ? ui : review.getContentPane(); }

        private boolean confirm(String operation, Pull p) {
            if (busy) { ui.status.setText("Wait for the current request to finish."); return false; }
            return JOptionPane.showConfirmDialog(owner(), new Object[]{label(p.key + "   " + p.title),
                label(p.source + " → " + p.target), label(p.head), label(operation + " as " + p.me + "?")},
                "Confirm Bitbucket action", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.OK_OPTION;
        }

        private void changeDrafts(Runnable edit) {
            try {
                edit.run();
                ui.showDrafts(drafts);
                if (review != null) review.updateProgress();
            } catch (IllegalStateException ex) {
                JOptionPane.showMessageDialog(owner(), label(ex.getMessage()), "Drafts", JOptionPane.WARNING_MESSAGE);
            }
        }

        private void compose(JsonObject parent, Change file, int line, String type) {
            compose(parent, file, line, type, -1);
        }

        private void compose(JsonObject parent, Change file, int line, String type, int index) {
            if (busy) { ui.status.setText("Wait for the current request to finish."); return; }
            var p = ui.selected.pull();
            var text = new JTextArea(8, 58);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            var task = new JCheckBox("Blocking task");
            task.setVisible(!p.authored);
            var existing = index < 0 ? null : ui.drafts.list.getSelectedValue();
            if (existing != null) {
                text.setText(existing.text());
                task.setSelected(existing.task());
            }
            var number = new JSpinner(new SpinnerNumberModel(line, 0, Integer.MAX_VALUE, 1));
            var side = new JComboBox<>(new String[]{"ADDED", "CONTEXT", "REMOVED"});
            side.setSelectedItem(type.isBlank() && file != null ? switch (file.type()) {
                case "DELETE" -> "REMOVED";
                case "ADD" -> "ADDED";
                default -> "CONTEXT";
            } : type);
            var form = new ArrayList<Object>();
            form.add(label(p.key + "   " + p.title));
            if (existing != null) {
                form.add(label(existing.target()));
                if (!drafts.warning(existing).isEmpty()) form.add(label(drafts.warning(existing)));
            }
            if (parent != null) form.add(label("Reply to thread #" + str(parent, "id")));
            if (file != null) {
                form.add(label(file.path() + (file.since().isEmpty() ? "" : "   ·   " + range(file.since(), file.until()))));
                form.add("Line number (0 for a file comment)");
                form.add(number);
                form.add(side);
            }
            form.add(new JScrollPane(text));
            var emoji = new JButton("Emoji…");
            emoji.addActionListener(e -> {
                var picker = new EmojiPicker();
                picker.choose(text, "Insert emoji");
                picker.insertInto(text);
            });
            var tools = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
            tools.add(emoji);
            tools.add(task);
            form.add(tools);
            if (existing == null) form.add(label("Drafts stay in Rider. Only Post now sends to " + host + " as " + p.me + "."));
            Object[] choices = existing == null ? new Object[]{"Save draft", "Cancel", "Post now"}
                : new Object[]{"Save changes", "Cancel"};
            int previous = selection;
            int choice = JOptionPane.showOptionDialog(owner(), form.toArray(), p.authored ? "Reply to discussion" : "Review comment", JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, choices, choices[0]);
            if (choice < 0 || choice == 1 || text.getText().isBlank()) return;
            String message = text.getText().strip(), kind = String.valueOf(side.getSelectedItem());
            int at = (int) number.getValue();
            boolean blocker = task.isSelected();
            if (previous != selection || busy) { ui.status.setText("Review changed. Comment was not posted."); return; }
            if (existing != null) changeDrafts(() -> drafts.edit(index, message, blocker));
            else if (choice == 0) changeDrafts(() -> drafts.add(commentBody(message, blocker, parent, file, at, kind)));
            else submit(() -> { api.comment(p, message, blocker, parent, file, at, kind); return null; });
        }

        private void submitReview() {
            if (busy) return;
            var store = drafts;
            var p = ui.selected.pull();
            int count = store.size();
            var preview = new JTextArea(store.preview(), 14, 62);
            preview.setLineWrap(true);
            preview.setWrapStyleWord(true);
            preview.setEditable(false);
            preview.setCaretPosition(0);
            var form = new Object[]{label(p.key + "   " + p.title), label(p.source + " → " + p.target), label(p.head),
                new JScrollPane(preview), label("Posting as " + p.me + " on " + host),
                "Comments post one at a time. Submission stops on the first failure. Your vote stays unchanged."};
            var choices = new Object[]{"Post " + count + (count == 1 ? " comment" : " comments"), "Cancel"};
            if (JOptionPane.showOptionDialog(owner(), form, "Submit review", JOptionPane.DEFAULT_OPTION,
                    JOptionPane.PLAIN_MESSAGE, null, choices, choices[1]) != 0 || busy || drafts != store) return;
            beginRequest();
            ui.drafts.submit.setEnabled(false);
            ui.status.setText("Submitting comments…");
            background(() -> { store.submit(api); return null; }, ignored -> {
                busy = false;
                if (drafts == store) ui.showDrafts(store);
                refresh();
            }, error -> {
                busy = false;
                if (drafts == store) ui.showDrafts(store);
                ui.showError(error);
                refresh("Submission stopped. " + store.size() + " drafts retained. " + ui.status.getText());
            });
        }

        private void submit(Callable<Void> operation) {
            if (busy) return;
            beginRequest();
            ui.status.setText("Sending review to Bitbucket…");
            background(operation, ignored -> { busy = false; refresh(); }, error -> {
                failed(error);
                refresh(ui.status.getText());
            });
        }

        private void view(Change file, boolean preview, JsonObject thread) {
            int ticket = selection, requestId = ++fileRequest;
            var details = ui.selected;
            var client = api;
            record Content(FilePair pair, String html) {}
            cancelLoad();
            if (review != null && thread != null && review.file == file) {
                review.jump(thread);
                review.getWindow().toFront();
                ui.status.setText(notice);
                return;
            }
            ui.status.setText("Loading " + file.path() + "…");
            if (review != null) {
                if (preview) review.comments.cancelled();
                else review.progress.setText("Loading…");
            }
            loading = background(() -> preview ? new Content(null, markdown(client.preview(details, file)))
                    : new Content(client.file(details, file), ""), result -> {
                if (ticket != selection || requestId != fileRequest) return;
                ui.status.setText(notice);
                if (preview) {
                    var pane = ReviewPanel.reader();
                    pane.setText(result.html);
                    pane.setCaretPosition(0);
                    var scroll = new JScrollPane(pane);
                    scroll.setPreferredSize(new Dimension(820, 560));
                    Object[] choices = details.pull().authored ? new Object[]{"Close", "Open diff"}
                        : new Object[]{"Close", "Comment…", "Open diff"};
                    int choice = JOptionPane.showOptionDialog(ui, scroll, file.path(), JOptionPane.DEFAULT_OPTION,
                        JOptionPane.PLAIN_MESSAGE, null, choices, choices[0]);
                    if (ticket != selection || requestId != fileRequest) return;
                    if (choice == choices.length - 1) view(file, false, null);
                    else if (choice == 1) compose(null, file, 0, "");
                } else {
                    if (review == null) {
                        review = new ReviewDialog(details);
                        review.display(file, result.pair, thread);
                        review.show();
                    } else {
                        review.display(file, result.pair, thread);
                        review.getWindow().toFront();
                    }
                }
            }, error -> {
                if (ticket == selection && requestId == fileRequest) {
                    ui.showError(error);
                    if (review != null) {
                        review.comments.cancelled();
                        review.progress.setText(ui.status.getText());
                    }
                }
            });
        }

        private final class ReviewDialog extends DialogWrapper {
            private final Details details;
            private final DiffRequestPanel panel;
            private final JCheckBox checked = new JCheckBox("Reviewed locally");
            private final JCheckBox resolved = new JCheckBox("Show resolved");
            private final JButton showDrafts = new JButton();
            private final JButton next = new JButton("Next unreviewed");
            private final JLabel progress = label("");
            private Change file;
            private FilePair pair;
            private final CommentNavigation comments;
            private JsonObject currentThread;
            private Predicate<JsonObject> scrollToAnchor;
            private final java.beans.PropertyChangeListener listener = e -> updateProgress();

            ReviewDialog(Details details) {
                super(project, false, IdeModalityType.MODELESS);
                this.details = details;
                panel = DiffManager.getInstance().createRequestPanel(project, getDisposable(), getWindow());
                ui.ensureFiles();
                comments = new CommentNavigation(ui.files, details.threads(), (target, thread) -> view(target, false, thread));
                resolved.setSelected(ui.discussion.resolved.isSelected());
                resolved.addActionListener(e -> display(file, pair, currentThread));
                showDrafts.addActionListener(e -> {
                    doCancelAction();
                    ui.tabs.setSelectedComponent(ui.drafts);
                    window.activate(null);
                });
                checked.addActionListener(e -> ui.files.setReviewed(file, checked.isSelected()));
                next.addActionListener(e -> {
                    var target = ui.files.nextAfter(file);
                    if (target != null) view(target, false, null);
                });
                ui.files.addPropertyChangeListener("fileReviewed", listener);
                init();
            }

            @Override protected JComponent createCenterPanel() {
                var body = new JPanel(new BorderLayout());
                var bar = Box.createHorizontalBox();
                bar.setBorder(JBUI.Borders.empty(4, 8));
                bar.add(checked);
                bar.add(Box.createHorizontalStrut(JBUI.scale(12)));
                bar.add(resolved);
                bar.add(showDrafts);
                bar.add(Box.createHorizontalGlue());
                bar.add(comments);
                bar.add(Box.createHorizontalGlue());
                bar.add(progress);
                bar.add(Box.createHorizontalStrut(JBUI.scale(12)));
                bar.add(next);
                body.add(bar, BorderLayout.NORTH);
                body.add(panel.getComponent());
                comments.bindShortcuts(body, next);
                body.setPreferredSize(JBUI.size(1150, 730));
                return body;
            }

            @Override protected String getDimensionServiceKey() { return PREFIX + "diff"; }
            @Override protected Action[] createActions() { return new Action[0]; }

            @Override protected void dispose() {
                ui.files.removePropertyChangeListener("fileReviewed", listener);
                review = null;
                cancelLoad();
                fileRequest++;
                if (details == ui.selected && !busy) ui.status.setText(notice);
                super.dispose();
            }

            private void updateProgress() {
                showDrafts.setText("My drafts (" + drafts.size() + ")");
                checked.setSelected(ui.files.reviewed(file));
                next.setEnabled(ui.files.hasNext(file));
                progress.setText(ui.files.progress());
            }

            private void jump(JsonObject thread) {
                if (!scrollToAnchor.test(object(thread, "anchor"))) {
                    display(file, pair, thread);
                    return;
                }
                currentThread = thread;
                comments.opened(file, thread);
                progress.setText(ui.files.progress());
            }

            private void display(Change change, FilePair contents, JsonObject thread) {
                file = change;
                pair = contents;
                currentThread = thread;
                comments.opened(file, thread);
                ui.files.select(file);
                updateProgress();
                var factory = DiffContentFactory.getInstance();
                var type = FileTypeManager.getInstance().getFileTypeByFileName(file.path());
                var before = factory.create(project, contents.before(), type);
                var after = factory.create(project, contents.after(), type);
                String title = details.pull().key + (file.since().isEmpty() ? "" : "   ·   Since my last review") + "   " + file.path();
                setTitle(title);
                var request = new SimpleDiffRequest(title, before, after,
                    file.oldPath() + "   " + details.from(), file.path() + "   " + details.to());
                if (thread != null) {
                    var anchor = object(thread, "anchor");
                    request.putUserData(DiffUserDataKeys.SCROLL_TO_LINE,
                        Pair.create(ReviewDiff.side(file, anchor), ReviewDiff.editorLine(anchor)));
                }
                scrollToAnchor = ReviewDiff.attach(request, file, ui.discussion.model, resolved.isSelected(),
                    i -> ui.discussion.inlineThread(details, i), details.pull().authored ? null : (at, kind) -> {
                        if (review == this && details == ui.selected && file == change)
                            compose(null, change, at, kind);
                    });
                panel.setRequest(request);
            }
        }

        private <T> Future<?> background(Callable<T> work, Consumer<T> done, Consumer<Exception> fail) {
            return pool.submit(() -> {
                try {
                    T result = work.call();
                    onUi(() -> done.accept(result));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (Exception error) {
                    onUi(() -> fail.accept(error));
                }
            });
        }

        private void onUi(Runnable update) {
            ApplicationManager.getApplication().invokeLater(() -> {
                if (!disposed && !project.isDisposed()) update.run();
            });
        }

        private void failed(Exception e) {
            busy = false;
            ui.showError(e);
        }
    }
}
