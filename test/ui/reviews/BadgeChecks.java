package reviews;

import java.util.*;
import reviews.bitbucket.Bitbucket;
import reviews.model.Pull;
import reviews.queue.AuthorBadge;
import static reviews.ReviewSamples.*;

final class BadgeChecks {
    static void run() throws Exception {
        whenPluginIsPackaged_hasLightAndDarkWindowIcons();
        whenWindowIsFocused_paintsVisibleStroke();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            whenDashboardIsQuiet_keepsOriginalIcon();
            whenCommentsArrive_badgesUnopenedWindow();
            whenBindingWindow_showsUnreadCountForCurrentAccount();
            whenQuietUpdateFollowsDismissal_preservesOtherUnreadReview();
            whenLastUnreadReviewLeavesQueue_restoresOriginalIcon();
            whenWindowCloses_ignoresLaterNotification();
        });
    }

    private static void whenPluginIsPackaged_hasLightAndDarkWindowIcons() throws Exception {
        for (String file : List.of("plugin.xml", "working-tree.xml")) {
            // Arrange
            var xml = javax.xml.parsers.DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder();

            // Act
            try (var descriptor = ReviewsWindow.class.getResourceAsStream("/META-INF/" + file)) {
                var window = xml.parse(descriptor).getElementsByTagName("toolWindow").item(0);
                var icon = window.getAttributes().getNamedItem("icon").getNodeValue();

                // Assert
                assert icon.endsWith(".svg") && ReviewsWindow.class.getResource(icon) != null : file + " has no icon at " + icon;
                assert ReviewsWindow.class.getResource(icon.replace(".svg", "_dark.svg")) != null : file + " has no dark icon";
            }
        }
    }

    private static void whenWindowIsFocused_paintsVisibleStroke() throws Exception {
        // Arrange
        var xml = javax.xml.parsers.DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder();
        try (var descriptor = ReviewsWindow.class.getResourceAsStream("/META-INF/plugin.xml")) {
            var window = xml.parse(descriptor).getElementsByTagName("toolWindow").item(0);
            var icon = window.getAttributes().getNamedItem("icon").getNodeValue();
            com.intellij.openapi.util.IconLoader.activate();
            var normal = com.intellij.openapi.util.IconLoader.getIcon(icon, ReviewsWindow.class);
            // Rider recolors the light SVG when the tool window gains focus.
            var focused = com.intellij.ui.icons.StrokeKt.toStrokeIcon(normal, java.awt.Color.WHITE);
            var image = new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            var graphics = image.createGraphics();

            // Act
            try {
                focused.paintIcon(null, graphics, 0, 0);
            } finally {
                graphics.dispose();
            }

            // Assert
            assert image.getRGB(8, 1) == java.awt.Color.WHITE.getRGB()
                : "Focused review icon stroke is " + Integer.toHexString(image.getRGB(8, 1));
        }
    }

    private static final class Window implements AutoCloseable {
        final javax.swing.Icon original = com.intellij.openapi.util.IconLoader.getIcon("/icons/bitbucketReviews.svg", ReviewsWindow.class);
        final ArrayList<javax.swing.Icon> icons = new ArrayList<>();
        final com.intellij.openapi.Disposable lifetime = com.intellij.openapi.util.Disposer.newDisposable();
        final Class<?> type = com.intellij.openapi.wm.ToolWindow.class;
        final com.intellij.openapi.wm.ToolWindow window = (com.intellij.openapi.wm.ToolWindow) java.lang.reflect.Proxy.newProxyInstance(
            type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> switch (method.getName()) {
                case "getIcon" -> original;
                case "setIcon" -> { icons.add((javax.swing.Icon)args[0]); yield null; }
                case "getDisposable" -> lifetime;
                default -> throw new AssertionError(method.getName());
            });
        final AuthorBadge badge = new AuthorBadge();
        final Pull one = samplePull(MINE);
        final Pull two = samplePull(MINE.replace("42,", "43,"));
        final Map<String, Pull> rows = Map.of(one.key, one, two.key, two);
        final Bitbucket.AuthorCheck quiet = new Bitbucket.AuthorCheck("alice", 1, rows, Map.of());
        final javax.swing.JButton button = new javax.swing.JButton();

        Window() {
            badge.attach(window);
        }

        void notifyBoth() {
            badge.apply(quiet);
            badge.apply(new Bitbucket.AuthorCheck("alice", 2, rows, java.util.Map.of(one.key, "First", two.key, "Second")));
        }

        void bind() {
            badge.bind(window, button, key -> {}, () -> {});
        }

        @Override public void close() {
            com.intellij.openapi.util.Disposer.dispose(lifetime);
        }
    }

    private static void whenDashboardIsQuiet_keepsOriginalIcon() {
        try (var w = new Window()) {
            // Arrange
            var badge = w.badge;

            // Act
            badge.apply(w.quiet);

            // Assert
            assert w.icons.isEmpty();
        }
    }

    private static void whenCommentsArrive_badgesUnopenedWindow() {
        try (var w = new Window()) {
            // Arrange
            w.badge.apply(w.quiet);

            // Act
            w.badge.apply(new Bitbucket.AuthorCheck("alice", 2, w.rows, Map.of(w.one.key, "First", w.two.key, "Second")));

            // Assert
            assert w.icons.size() == 1 && w.icons.getFirst() instanceof com.intellij.ui.BadgeIcon
                : "No badge before opening the tool window";
        }
    }

    private static void whenBindingWindow_showsUnreadCountForCurrentAccount() {
        try (var w = new Window()) {
            // Arrange
            w.notifyBoth();

            // Act
            w.bind();

            // Assert
            assert w.badge.current("", "alice").rows() == w.rows && w.badge.current("", "bob") == null;
            assert w.badge.current("other", "alice") == null && w.one.unreadComments && w.two.unreadComments;
            assert w.button.isVisible() && w.button.getText().contains("2");
        }
    }

    private static void whenQuietUpdateFollowsDismissal_preservesOtherUnreadReview() {
        try (var w = new Window()) {
            // Arrange
            w.notifyBoth();
            w.bind();
            w.badge.dismiss(w.one.key);

            // Act
            w.badge.apply(w.quiet);

            // Assert
            assert w.icons.size() == 1 && w.button.getText().contains("1") : "Lost the second unread PR";
        }
    }

    private static void whenLastUnreadReviewLeavesQueue_restoresOriginalIcon() {
        try (var w = new Window()) {
            // Arrange
            w.notifyBoth();
            w.bind();
            w.badge.dismiss(w.one.key);
            w.badge.apply(w.quiet);

            // Act
            w.badge.apply(new Bitbucket.AuthorCheck("alice", 3, Map.of(w.one.key, w.one), Map.of()));

            // Assert
            assert w.icons.size() == 2 && w.icons.getLast() == w.original && !w.button.isVisible();
        }
    }

    private static void whenWindowCloses_ignoresLaterNotification() {
        // Arrange
        var w = new Window();
        try (w) {
            w.notifyBoth();
            w.bind();
            w.badge.dismiss(w.one.key);
            w.badge.apply(w.quiet);
            w.badge.apply(new Bitbucket.AuthorCheck("alice", 3, Map.of(w.one.key, w.one), Map.of()));
        }

        // Act
        w.badge.apply(new Bitbucket.AuthorCheck("alice", 4, w.rows, Map.of(w.one.key, "First")));

        // Assert
        assert w.icons.size() == 2 : "Updated a closed window";
    }
}
