package reviews;

import com.intellij.icons.AllIcons;
import com.intellij.ide.BrowserUtil;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.*;
import com.intellij.openapi.wm.*;
import org.jetbrains.annotations.NotNull;
import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.util.List;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import reviews.bitbucket.AccountToken;
import reviews.bitbucket.Bitbucket;
import reviews.discussion.Reaction;
import reviews.queue.ActivityTimer;
import reviews.queue.QueueCounts;
import reviews.queue.ReviewAlerts;
import static reviews.bitbucket.Bitbucket.*;
import static reviews.bitbucket.BitbucketHttp.link;
import static reviews.model.Pull.*;
import static reviews.ui.Controls.label;
import static reviews.model.Json.*;
import static reviews.ReviewsWindow.*;

// One tool window's connection, queue refreshes, authored PRs and background work. Runs on the Swing thread.
final class ReviewSession implements Disposable {
    final Project project;
    final ToolWindow window;
    private final PropertiesComponent prefs = PropertiesComponent.getInstance();
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
    private final ActivityTimer timer;
    private Future<?> checking;
    private int checkGeneration;
    private final QueueCounts counts;
    private final ReviewAlerts notifications;
    final ReviewActions actions;
    final OpenReview open;
    final ReviewPanel ui;
    String host = "";
    String scope = "";
    private String account = "";
    private String pendingAuthor;
    private long authorTime;
    Bitbucket api;
    boolean busy;
    private boolean disposed, alerts;
    String notice = "";

    ReviewSession(Project project, ToolWindow window) {
        this.project = project;
        this.window = window;
        notifications = new ReviewAlerts(project);
        open = new OpenReview(this);
        ui = open.ui;
        actions = new ReviewActions(this);
        counts = new QueueCounts(ui.queue.list, (pull, done) -> {
            var client = api;
            return background(() -> client.countSinceReview(pull), done::accept, error -> done.accept(COUNT_UNAVAILABLE));
        });
        timer = new ActivityTimer(
            () -> api != null && !disposed && !busy && checking == null && open.idle(),
            window::isVisible, () -> alerts, () -> refreshAssigned("", 0), this::checkActivity);
        ui.queue.addPropertyChangeListener("myPRs", event -> {
            if (!ui.queue.mine()) pendingAuthor = null;
            else if (!account.isEmpty() && !authorUpdate()) refresh();
        });
        ui.addPropertyChangeListener("toggleReaction", event -> actions.toggleReaction((Reaction) event.getNewValue()));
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
        ui.header.pin.addActionListener(e -> {
            var p = ui.queue.list.getSelectedValue();
            p.pinned = !p.pinned;
            prefs.setValue(scope + "pin." + p.key, p.pinned);
            ui.queue.render(false);
        });
        ui.header.mark.addActionListener(e -> {
            var p = ui.queue.list.getSelectedValue();
            p.reviewed = !p.reviewed;
            prefs.setValue(scope + "seen." + p.key, p.reviewed ? p.snapshot() : null);
            ui.header.mark.setText(p.reviewed ? "Return to queue" : "Mark reviewed");
            ui.queue.render(false);
            updateTitle();
        });
        ui.header.open.addActionListener(e -> BrowserUtil.browse(host + link(ui.queue.list.getSelectedValue())));
        ui.header.copy.addActionListener(e -> CopyPasteManager.getInstance()
            .setContents(new StringSelection(host + link(ui.queue.list.getSelectedValue()))));
    }

    void start() {
        host = prefs.getValue(PREFIX + "host", "");
        if (!host.isBlank()) connect(host, null);
        timer.start();
    }

    @Override public void dispose() {
        disposed = true;
        open.closeDiff();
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
        background(() -> AccountToken.load(server, supplied), token -> {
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
            ui.queue.authored(Map.of(), false);
            window.setTitle("");
            notifications.clear();
            ui.display(List.of());
            busy = false;
            refreshAssigned("", 0);
        }, this::failed);
    }

    void beginRequest() {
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
        var rows = ui.queue.pulls();
        int generation = checkGeneration, ticket = open.selection, request = open.fileRequest;
        checking = background(() -> client.inbox(rows), inbox -> {
            if (generation != checkGeneration) return;
            checking = null;
            timer.succeeded(false);
            if (inbox == null || ticket != open.selection || request != open.fileRequest || open.diff != null) return;
            showInbox(inbox, notice, false);
        }, error -> {
            if (generation != checkGeneration) return;
            checking = null;
            timer.failed();
        });
    }

    void refresh() { refresh(""); }

    void refresh(String warning) { refresh(warning, 0); }

    void refresh(String warning, int retryTicket) {
        if (!ui.queue.mine() || account.isEmpty()) {
            refreshAssigned(warning, retryTicket);
            return;
        }
        if (busy) return;
        beginRequest();
        var client = api;
        ui.status.setText("Refreshing my PRs…");
        background(() -> client.authored(null), result -> {
            busy = false;
            if (retryTicket != 0 && retryTicket != open.selection) return;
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
            if (retryTicket != 0 && retryTicket != open.selection) return;
            timer.succeeded(true);
            showInbox(inbox, warning, retryTicket != 0);
        }, error -> {
            busy = false;
            timer.failed();
            if (retryTicket == 0) ui.showError(error);
            else if (retryTicket == open.selection) ui.loadFailed(error, null);
        });
    }

    private void showInbox(Inbox inbox, String warning, boolean retry) {
        if (!account.equals(inbox.user())) {
            authorTime = 0;
            ui.queue.authored(Map.of(), false);
        }
        scope = PREFIX + host + "/" + inbox.user() + "/";
        account = inbox.user();
        notice = warning.isEmpty() ? (inbox.jiraFailed() ? "Jira unavailable" : "") : warning;
        ui.display(inbox.pulls(), retry, (p, old) -> {
            p.pinned = prefs.getBoolean(scope + "pin." + p.key);
            String mark = scope + "seen." + p.key;
            p.reviewed = p.snapshot().equals(prefs.getValue(mark));
            if (!p.reviewed) prefs.unsetValue(mark);
            if (alerts) notifications.check(scope, p, old);
        });
        updateTitle();
        if (ui.queue.mine() && ui.isShowing()) {
            ui.status.setText(notice);
            if (!authorUpdate() && authorTime == 0) refresh();
        }
    }

    void openAuthor(String key) {
        pendingAuthor = key;
        if (!ui.queue.mine()) ui.queue.setSelectedIndex(1);
        else if (!account.isEmpty() && !authorUpdate()) refresh();
    }

    void visibleAuthorUpdate() {
        if (ui.isShowing() && ui.queue.mine() && !disposed) authorUpdate();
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
            ui.queue.authored(check.rows(), retry);
        }
        if (pendingAuthor != null) {
            String key = pendingAuthor;
            pendingAuthor = null;
            ui.openAuthor(key);
        }
    }

    void readAuthor() {
        if (ui.full == null || !ui.full.pull().authored || !ui.discussion.conversation.isShowing()) return;
        var latest = badge.current(host, account);
        if (latest == null) return;
        var p = ui.full.pull();
        var row = latest.rows().get(p.key);
        if (row != null && row.unreadComments && row.sameComparison(p) && p.observed >= row.observed) {
            badge.dismiss(p.key);
            ui.queue.list.repaint();
        }
    }

    private void updateTitle() {
        int pending = 0, overdue = 0;
        for (var p : ui.queue.pulls()) {
            if (p.pending()) {
                pending++;
                if (p.due != null && p.due.isBefore(java.time.LocalDate.now())) overdue++;
            }
        }
        window.setTitle(pending + " pending" + (overdue == 0 ? "" : "  ·  " + overdue + " overdue"));
    }

    <T> Future<?> background(Callable<T> work, Consumer<T> done, Consumer<Exception> fail) {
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

    void onUi(Runnable update) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!disposed && !project.isDisposed()) update.run();
        });
    }

    void failed(Exception e) {
        busy = false;
        ui.showError(e);
    }
}
