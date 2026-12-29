package reviews;

import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.ui.BadgeIcon;
import com.intellij.ui.JBColor;
import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import javax.swing.*;

// One saved account and one author dashboard poll across projects, independent of lazy review panels.
final class AuthorBadge {
    private static final int INTERVAL = 120_000;
    private final IdentityHashMap<ToolWindow, Indicator> windows = new IdentityHashMap<>();
    private final LinkedHashMap<String, String> unread = new LinkedHashMap<>();
    private Thread worker;
    private String host = "";

    private static final class Indicator {
        Icon original;
        JButton button;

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

    void attach(ToolWindow window) {
        var indicator = new Indicator();
        windows.put(window, indicator);
        indicator.update(window, unread.size());
        Disposer.register(window.getDisposable(), () -> {
            windows.remove(window);
            if (windows.isEmpty()) watch("", false);
        });
    }

    void bind(ToolWindow window, JButton button) {
        var indicator = windows.get(window);
        indicator.button = button;
        indicator.update(window, unread.size());
        button.addActionListener(e -> {
            var menu = new JPopupMenu();
            var owner = worker;
            unread.forEach((path, title) -> {
                var item = new JMenuItem();
                item.putClientProperty("html.disable", true);
                item.setText(title);
                item.setToolTipText("Open in Bitbucket: " + path);
                item.addActionListener(event -> {
                    if (owner != worker || !unread.containsKey(path)) return;
                    BrowserUtil.browse(host + path);
                    dismiss(path);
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

    void watch(String server, boolean reconnect) {
        if (!reconnect && host.equals(server)) return;
        if (worker != null) worker.interrupt();
        host = server;
        clear();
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
                        var token = ReviewsWindow.token(server, null);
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

    void apply(Bitbucket.AuthorCheck update) {
        int before = unread.size();
        unread.keySet().retainAll(update.counts().keySet());
        unread.putAll(update.incoming());
        if (unread.size() != before) render();
    }

    void dismiss(String path) {
        unread.remove(path);
        render();
    }

    private void clear() {
        if (unread.isEmpty()) return;
        unread.clear();
        render();
    }

    private void render() {
        windows.forEach((window, indicator) -> indicator.update(window, unread.size()));
    }
}
