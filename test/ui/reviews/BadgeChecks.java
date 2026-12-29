package reviews;

import java.util.*;
import static reviews.ReviewSamples.*;

final class BadgeChecks {
    static void run() throws Exception {
        reviewIcon();
        javax.swing.SwingUtilities.invokeAndWait(BadgeChecks::authorBadge);
    }

    private static void reviewIcon() throws Exception {
        var xml = javax.xml.parsers.DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder();
        try (var descriptor = ReviewsWindow.class.getResourceAsStream("/META-INF/plugin.xml")) {
            var window = xml.parse(descriptor).getElementsByTagName("toolWindow").item(0);
            var icon = window.getAttributes().getNamedItem("icon").getNodeValue();
            assert icon.endsWith(".svg") : "Expected a distinct review icon, got " + icon;
            assert ReviewsWindow.class.getResource(icon.replace(".svg", "_dark.svg")) != null : "Missing dark icon";
            com.intellij.openapi.util.IconLoader.activate();
            var normal = com.intellij.openapi.util.IconLoader.getIcon(icon, ReviewsWindow.class);
            // Rider recolors the light SVG when the tool window gains focus.
            var focused = com.intellij.ui.icons.StrokeKt.toStrokeIcon(normal, java.awt.Color.WHITE);
            var image = new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            var graphics = image.createGraphics();
            focused.paintIcon(null, graphics, 0, 0);
            graphics.dispose();
            assert image.getRGB(8, 1) == java.awt.Color.WHITE.getRGB()
                : "Focused review icon stroke is " + Integer.toHexString(image.getRGB(8, 1));
        }
    }

    private static void authorBadge() {
        var original = com.intellij.openapi.util.IconLoader.getIcon("/icons/bitbucketReviews.svg", ReviewsWindow.class);
        var icons = new ArrayList<javax.swing.Icon>();
        var lifetime = com.intellij.openapi.util.Disposer.newDisposable();
        var type = com.intellij.openapi.wm.ToolWindow.class;
        var window = (com.intellij.openapi.wm.ToolWindow) java.lang.reflect.Proxy.newProxyInstance(
            type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> switch (method.getName()) {
                case "getIcon" -> original;
                case "setIcon" -> { icons.add((javax.swing.Icon)args[0]); yield null; }
                case "getDisposable" -> lifetime;
                default -> throw new AssertionError(method.getName());
            });
        var badge = new AuthorBadge();
        badge.attach(window);
        var one = samplePull(MINE);
        var two = samplePull(MINE.replace("42,", "43,"));
        var rows = java.util.Map.of(one.key, one, two.key, two);
        var quiet = new Bitbucket.AuthorCheck("alice", 1, rows, java.util.Map.of());
        badge.apply(quiet);
        assert icons.isEmpty();
        badge.apply(new Bitbucket.AuthorCheck("alice", 2, rows, java.util.Map.of(one.key, "First", two.key, "Second")));
        assert icons.size() == 1 && icons.getFirst() instanceof com.intellij.ui.BadgeIcon
            : "No badge before opening the tool window";
        var button = new javax.swing.JButton();
        badge.bind(window, button, key -> {}, () -> {});
        assert badge.current("", "alice").rows() == rows && badge.current("", "bob") == null;
        assert badge.current("other", "alice") == null && one.unreadComments && two.unreadComments;
        assert button.isVisible() && button.getText().contains("2");
        badge.dismiss(one.key);
        badge.apply(quiet);
        assert icons.size() == 1 && button.getText().contains("1") : "Lost the second unread PR";
        badge.apply(new Bitbucket.AuthorCheck("alice", 3, java.util.Map.of(one.key, one), java.util.Map.of()));
        assert icons.size() == 2 && icons.getLast() == original && !button.isVisible();
        com.intellij.openapi.util.Disposer.dispose(lifetime);
        badge.apply(new Bitbucket.AuthorCheck("alice", 4, rows, java.util.Map.of(one.key, "First")));
        assert icons.size() == 2 : "Updated a closed window";
    }
}
