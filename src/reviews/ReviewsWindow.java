package reviews;

import com.google.gson.JsonObject;
import com.intellij.credentialStore.*;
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
import static reviews.Bitbucket.*;
import static reviews.Pull.*;
import static reviews.Presentation.*;
import static reviews.ReviewPanel.label;

public final class ReviewsWindow implements ToolWindowFactory, DumbAware {
    @Override public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow window) {
        var session = new Session(project, window);
        var content = ContentFactory.getInstance().createContent(session.ui, "", false);
        content.setDisposer(session);
        window.getContentManager().addContent(content);
        session.start();
    }

    private static final class Session implements Disposable {
        private static final String PREFIX = "dev.otorba.bitbucket.reviews.";
        private final Project project;
        private final ToolWindow window;
        private final PropertiesComponent prefs = PropertiesComponent.getInstance();
        private final ReviewPanel ui = new ReviewPanel(this::select);
        private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
        private final javax.swing.Timer timer;
        private final Set<String> seen = new HashSet<>();
        private String host = "", scope = "", account = "";
        private Bitbucket api;
        private boolean disposed, busy;
        private int selection;
        private Future<?> loading;

        Session(Project project, ToolWindow window) {
            this.project = project;
            this.window = window;
            timer = new javax.swing.Timer(600_000, e -> {
                if (api != null && !busy && (ui.alerts.isSelected() || window.isVisible())) refresh();
            });
            ui.connect.addActionListener(e -> configure());
            ui.refresh.addActionListener(e -> refresh());
            ui.alerts.setSelected(prefs.getBoolean(PREFIX + "alerts", false));
            ui.alerts.addActionListener(e -> prefs.setValue(PREFIX + "alerts", ui.alerts.isSelected()));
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
            });
            ui.open.addActionListener(e -> BrowserUtil.browse(host + link(ui.queue.getSelectedValue())));
            ui.copy.addActionListener(e -> CopyPasteManager.getInstance()
                .setContents(new StringSelection(host + link(ui.queue.getSelectedValue()))));
            ui.approve.addActionListener(e -> vote(ui.approve.getText(), ui.selected.pull().approved ? "UNAPPROVED" : "APPROVED"));
            ui.needs.addActionListener(e -> vote(ui.needs.getText(),
                "NEEDS_WORK".equals(str(ui.selected.pull().mine, "status")) ? "UNAPPROVED" : "NEEDS_WORK"));
            ui.comment.addActionListener(e -> compose(null, null, 0, ""));
            ui.reply.addActionListener(e -> compose(ui.threads.getSelectedValue(), null, 0, ""));
            ui.inline.addActionListener(e -> compose(null, ui.files.getSelectedValue(), 0, ""));
            ui.resolve.addActionListener(e -> {
                var p = ui.selected.pull();
                var thread = ui.threads.getSelectedValue();
                if (confirm("Resolve thread #" + str(thread, "id"), p))
                    submit(() -> { api.resolve(p, thread); return null; });
            });
            ui.preview.addActionListener(e -> view(ui.files.getSelectedValue(), true, 0, false));
            ui.diff.addActionListener(e -> view(ui.files.getSelectedValue(), false, 0, false));
            ui.jump.addActionListener(e -> {
                var anchor = object(ui.threads.getSelectedValue(), "anchor");
                for (var c : ui.selected.files()) {
                    if (c.path().equals(str(anchor, "path"))) {
                        view(c, false, number(anchor, "line"), "FROM".equals(str(anchor, "fileType")));
                        return;
                    }
                }
                ui.status.setText("This thread refers to a file outside the current changes.");
            });
        }


        void start() {
            ui.refresh.setEnabled(false);
            host = prefs.getValue(PREFIX + "host", "");
            if (!host.isBlank()) connect(host, null);
            timer.start();
        }

        @Override public void dispose() {
            disposed = true;
            timer.stop();
            pool.shutdownNow();
            if (api != null) api.close();
        }

        private void configure() {
            var url = new JTextField(host, 38);
            var password = new JPasswordField(38);
            var form = new Object[]{"Bitbucket Data Center URL (https://…)", url, "Personal HTTP access token", password,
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
            lock(true);
            ui.status.setText("Opening Bitbucket account…");
            background(() -> {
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
            }, token -> {
                if (token == null || token.isBlank()) {
                    lock(false);
                    ui.status.setText("No saved token for this server. Open Account to enter one.");
                    return;
                }
                if (api != null) api.close();
                api = new Bitbucket(server, token);
                host = server;
                prefs.setValue(PREFIX + "host", host);
                account = "";
                seen.clear();
                ui.display(List.of());
                lock(false);
                refresh();
            }, this::failed);
        }

        private void lock(boolean value) {
            busy = value;
            ui.connect.setEnabled(!value);
            ui.refresh.setEnabled(!value && api != null);
        }

        private void refresh() {
            if (busy) return;
            lock(true);
            ui.status.setText("Refreshing assigned reviews…");
            background(api::inbox, inbox -> {
                lock(false);
                scope = PREFIX + host + "/" + inbox.user() + "/";
                account = inbox.user() + "   ·   " + host + (inbox.jiraFailed() ? "   ·   Jira unavailable" : "");
                int due = 0;
                for (var p : inbox.pulls()) {
                    p.pinned = prefs.getBoolean(scope + "pin." + p.key);
                    String mark = scope + "seen." + p.key;
                    p.reviewed = p.snapshot().equals(prefs.getValue(mark));
                    if (!p.reviewed) prefs.unsetValue(mark);
                    if (urgent(p)) due++;
                    if (ui.alerts.isSelected() && !p.draft && !p.reviewed) {
                        if (urgent(p)) notifyOnce(p, "Due for review", p.due.toString());
                        if (p.newCommits) notifyOnce(p, "New commits", p.head);
                        if (p.lastCandidate && "Build passed".equals(p.build)) notifyOnce(p, "Last reviewer", p.head);
                    }
                }
                window.setTitle(due > 0 ? due + " due" : "");
                ui.status.setText(account);
                ui.display(inbox.pulls());
            }, this::failed);
        }

        private void notifyOnce(Pull p, String event, String revision) {
            if (seen.add(scope + event + p.key + "/" + revision)) {
                NotificationGroupManager.getInstance().getNotificationGroup("Bitbucket Reviews")
                    .createNotification(event, org.jsoup.nodes.Entities.escape(p.key + "   " + p.title),
                        NotificationType.INFORMATION).notify(project);
            }
        }

        private void select(Pull p) {
            int ticket = ++selection;
            if (loading != null) loading.cancel(true);
            if (p == null) {
                ui.status.setText(account);
                return;
            }
            ui.status.setText("Loading " + p.key + "…");
            var client = api;
            record Overview(Details data, String html) {}
            loading = background(() -> {
                var d = client.details(p);
                String source = d.pull().description;
                String body = markdown(source.isEmpty() ? "No description" : source);
                String reviewers = org.jsoup.nodes.Entities.escape(d.pull().participants());
                return new Overview(d, body.replace("<body>", "<body><p>" + reviewers + "</p><hr>"));
            }, result -> {
                if (selection != ticket) return;
                ui.details(result.data, result.html);
                ui.status.setText(account + "    ·    " + p.key + "    ·    " + p.head);
            }, error -> { if (selection == ticket) showError(error); });
        }

        private void vote(String action, String status) {
            var p = ui.selected.pull();
            if (confirm(action, p)) submit(() -> { api.vote(p, status); return null; });
        }

        private boolean confirm(String operation, Pull p) {
            if (busy) { ui.status.setText("Wait for the current request to finish."); return false; }
            return JOptionPane.showConfirmDialog(ui, new Object[]{label(p.key + "   " + p.title),
                label(p.source + " → " + p.target), label(p.head), label(operation + " as " + p.me + "?")},
                "Confirm Bitbucket action", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.OK_OPTION;
        }

        private void compose(JsonObject parent, Change file, int line, String type) {
            if (busy) { ui.status.setText("Wait for the current request to finish."); return; }
            var p = ui.selected.pull();
            var text = new JTextArea(8, 58);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            var task = new JCheckBox("Blocking task");
            var number = new JSpinner(new SpinnerNumberModel(line, 0, Integer.MAX_VALUE, 1));
            var side = new JComboBox<>(new String[]{"ADDED", "CONTEXT", "REMOVED"});
            side.setSelectedItem(type.isBlank() && file != null ? switch (file.type()) {
                case "DELETE" -> "REMOVED";
                case "ADD" -> "ADDED";
                default -> "CONTEXT";
            } : type);
            var form = new ArrayList<Object>();
            form.add(label(p.key + "   " + p.title));
            if (parent != null) form.add(label("Reply to thread #" + str(parent, "id")));
            if (file != null) {
                form.add(label(file.path()));
                form.add("Line number (0 for a file comment)");
                form.add(number);
                form.add(side);
            }
            form.add(new JScrollPane(text));
            form.add(task);
            form.add(label("Posts immediately as " + p.me + " on " + host));
            Object[] choices = {"Post to Bitbucket", "Cancel"};
            int previous = selection;
            if (JOptionPane.showOptionDialog(ui, form.toArray(), "Review comment", JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, choices, choices[1]) != 0 || text.getText().isBlank()) return;
            String message = text.getText().strip(), kind = String.valueOf(side.getSelectedItem());
            int at = (int) number.getValue();
            boolean blocker = task.isSelected();
            if (previous != selection || busy) { ui.status.setText("Review changed. Comment was not posted."); return; }
            submit(() -> { api.comment(p, message, blocker, parent, file, at, kind); return null; });
        }

        private void submit(Callable<Void> operation) {
            if (busy) return;
            lock(true);
            ui.status.setText("Sending review to Bitbucket…");
            background(operation, ignored -> { lock(false); refresh(); }, this::failed);
        }

        private void view(Change file, boolean preview, int line, boolean left) {
            int ticket = selection;
            var details = ui.selected;
            var client = api;
            ui.status.setText("Loading " + file.path() + "…");
            record Content(FilePair pair, String html) {}
            background(() -> {
                var pair = client.file(details, file);
                String html = preview ? markdown(file.type().equals("DELETE") ? pair.before() : pair.after()) : "";
                return new Content(pair, html);
            }, result -> {
                if (ticket != selection) return;
                ui.status.setText(account);
                if (preview) {
                    var pane = new JEditorPane("text/html", result.html);
                    pane.setEditable(false);
                    pane.setCaretPosition(0);
                    var scroll = new JScrollPane(pane);
                    scroll.setPreferredSize(new Dimension(820, 560));
                    Object[] choices = {"Close", "Comment…", "Open diff"};
                    int choice = JOptionPane.showOptionDialog(ui, scroll, file.path(), JOptionPane.DEFAULT_OPTION,
                        JOptionPane.PLAIN_MESSAGE, null, choices, choices[0]);
                    if (ticket != selection) return;
                    if (choice == 1) compose(null, file, 0, "");
                    if (choice == 2) view(file, false, 0, false);
                } else openDiff(details, file, result.pair, line, left);
            }, error -> { if (ticket == selection) showError(error); });
        }

        private void openDiff(Details d, Change file, FilePair pair, int line, boolean left) {
            var factory = DiffContentFactory.getInstance();
            var type = FileTypeManager.getInstance().getFileTypeByFileName(file.path());
            var before = factory.create(project, pair.before(), type);
            var after = factory.create(project, pair.after(), type);
            var request = new SimpleDiffRequest(d.pull().key + "   " + file.path(), before, after,
                file.oldPath() + "   " + d.from(), file.path() + "   " + d.to());
            if (line > 0) request.putUserData(DiffUserDataKeys.SCROLL_TO_LINE, Pair.create(left ? Side.LEFT : Side.RIGHT, line - 1));
            request.putUserData(DiffUserDataKeys.CONTEXT_ACTIONS, List.of(new DumbAwareAction("Comment on line…") {
                @Override public void actionPerformed(@NotNull AnActionEvent event) {
                    if (disposed || ui.selected != d) {
                        JOptionPane.showMessageDialog(ui, "Reopen the diff from the current review before commenting.");
                        return;
                    }
                    var editor = event.getData(CommonDataKeys.EDITOR);
                    boolean old = editor != null && editor.getDocument() == before.getDocument();
                    boolean known = old || editor != null && editor.getDocument() == after.getDocument();
                    int at = known ? editor.getCaretModel().getLogicalPosition().line + 1 : 0;
                    compose(null, file, at, old ? "REMOVED" : "");
                }
            }));
            DiffManager.getInstance().showDiff(project, request);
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
            lock(false);
            showError(e);
        }

        private void showError(Exception e) {
            ui.status.setText((e instanceof java.io.IOException || e instanceof IllegalStateException)
                && e.getMessage() != null ? e.getMessage() : "Request failed (" + e.getClass().getSimpleName() + "). Check account and refresh.");
        }
    }
}
