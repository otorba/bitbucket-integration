package reviews.queue;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.ui.BadgeIcon;
import com.intellij.ui.JBColor;
import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.function.Consumer;
import javax.swing.*;
import reviews.bitbucket.AccountToken;
import reviews.bitbucket.Bitbucket;

// One saved account and one author dashboard poll across projects, independent of lazy review panels.
public final class AuthorBadge {
    private static final int INTERVAL = 120_000;
    private final IdentityHashMap<ToolWindow, Indicator> windows = new IdentityHashMap<>();
    private final LinkedHashMap<String, String> unread = new LinkedHashMap<>();
    private Thread worker;
    private String host = "";
    private Bitbucket.AuthorCheck latest;

    private static final class Indicator {
        Icon original;
        JButton button;
        Runnable changed;

        void update(ToolWindow window, int count) {
            if (count > 0 && original == null) {
                original = window.getIcon();
                window.setIcon(new BadgeIcon(original, JBColor.ORANGE));
            } else if (count == 0 && original != null) {
                window.setIcon(original);
                original = null;
            }
            if (button != null) {
                button.setVisible(count > 0);
                if (count > 0) button.setText("New comments on my PRs (" + count + ") ▾");
            }
        }
    }

    public void attach(ToolWindow window) {
        var indicator = new Indicator();
        windows.put(window, indicator);
        indicator.update(window, unread.size());
        Disposer.register(window.getDisposable(), () -> {
            windows.remove(window);
            if (windows.isEmpty()) watch("", false);
        });
    }

    public Bitbucket.AuthorCheck current(String server, String user) {
        return latest != null && host.equals(server) && latest.user().equals(user) ? latest : null;
    }

    public void bind(ToolWindow window, JButton button, Consumer<String> open, Runnable changed) {
        var indicator = windows.get(window);
        indicator.button = button;
        indicator.changed = changed;
        indicator.update(window, unread.size());
        button.addActionListener(e -> {
            var menu = new JPopupMenu();
            var owner = worker;
            unread.forEach((key, title) -> {
                var item = new JMenuItem();
                item.putClientProperty("html.disable", true);
                item.setText(title);
                item.setToolTipText("Open discussion in Rider");
                item.addActionListener(event -> {
                    if (owner == worker && unread.containsKey(key)) open.accept(key);
                });
                menu.add(item);
            });
            menu.addSeparator();
            menu.add("Dismiss all").addActionListener(event -> {
                if (owner == worker) clear();
            });
            menu.show(button, 0, button.getHeight());
        });
    }

    public void watch(String server, boolean reconnect) {
        if (!reconnect && host.equals(server)) return;
        if (worker != null) worker.interrupt();
        host = server;
        clear();
        latest = null;
        worker = server.isBlank() ? null : Thread.ofVirtual().name("Bitbucket Reviews author check").start(() -> poll(server));
    }

    // Only the worker touches this HTTP client and the previous dashboard snapshot.
    private void poll(String server) {
        var owner = Thread.currentThread();
        int delay = INTERVAL;
        Bitbucket client = null;
        try {
            Bitbucket.AuthorCheck previous = null;
            while (!owner.isInterrupted()) {
                try {
                    if (client == null) {
                        var token = AccountToken.load(server, null);
                        if (token == null || token.isBlank()) return;
                        client = new Bitbucket(server, token);
                    }
                    var update = client.authored(previous);
                    if (previous == null || delay != INTERVAL)
                        Logger.getInstance(AuthorBadge.class).info("Authored PR comment check active");
                    previous = update;
                    ApplicationManager.getApplication().invokeLater(() -> {
                        if (worker == owner) apply(update);
                    });
                    delay = INTERVAL;
                } catch (IOException | RuntimeException error) {
                    if (delay == INTERVAL) Logger.getInstance(AuthorBadge.class).warn(
                        "Could not check authored PR comments. Retrying with backoff (" + error.getClass().getSimpleName() + ")");
                    delay = Math.min(delay * 2, 600_000);
                }
                Thread.sleep(delay);
            }
        } catch (InterruptedException interrupted) {
            owner.interrupt();
        } finally {
            if (client != null) client.close();
        }
    }

    public void apply(Bitbucket.AuthorCheck update) {
        var old = latest;
        latest = update;
        if (old != null && old.rows() == update.rows() && update.incoming().isEmpty()) return;
        int before = unread.size();
        unread.keySet().retainAll(update.rows().keySet());
        unread.putAll(update.incoming());
        for (String key : unread.keySet()) update.rows().get(key).unreadComments = true;
        if (unread.size() != before) render();
        for (var indicator : windows.values()) {
            if (indicator.changed != null) indicator.changed.run();
        }
    }

    public void dismiss(String key) {
        if (unread.remove(key) == null) return;
        latest.rows().get(key).unreadComments = false;
        render();
    }

    private void clear() {
        if (unread.isEmpty()) return;
        for (String key : unread.keySet()) latest.rows().get(key).unreadComments = false;
        unread.clear();
        render();
    }

    private void render() {
        windows.forEach((window, indicator) -> indicator.update(window, unread.size()));
    }
}
