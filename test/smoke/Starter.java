package smoke;

import com.intellij.openapi.application.*;
import com.intellij.openapi.wm.ToolWindowEP;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.openapi.extensions.PluginId;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class Starter implements ApplicationStarter {
    @Override public boolean isHeadless() { return true; }

    @Override public void main(List<String> args) {
        try {
            verify(whenRiderActivatesExtension_createsReviewWindow());
            System.out.println("RIDER_SMOKE_PASSED");
        } catch (Throwable ex) {
            ex.printStackTrace();
            System.exit(1);
        }
        System.exit(0);
    }

    public static void main(String[] args) throws Exception {
        verify(new reviews.ReviewsWindow().getClass().getClassLoader());
        System.out.println("Packaged factory and Markdown checks passed on Rider boot classpath.");
    }

    private static ClassLoader whenRiderActivatesExtension_createsReviewWindow() {
        // Arrange
        var descriptor = PluginManagerCore.getPlugin(PluginId.getId("dev.otorba.bitbucket.reviews"));
        var ep = ToolWindowEP.EP_NAME.getExtensionList().stream()
            .filter(it -> "Bitbucket Reviews".equals(it.id)).findFirst().orElseThrow();

        // Act
        var factory = ep.getToolWindowFactory(descriptor);

        // Assert
        if (!(factory instanceof reviews.ReviewsWindow)) throw new AssertionError(factory);
        return factory.getClass().getClassLoader();
    }

    private static void verify(ClassLoader loader) throws Exception {
        try (var names = new BufferedReader(new InputStreamReader(
                Starter.class.getResourceAsStream("/review-classes.txt"), StandardCharsets.UTF_8))) {
            whenLoadingPlugin_resolvesAllSignatures(loader, names.lines().toList());
        }
        whenLoadingPlugin_resolvesAllSignatures(loader, List.of("com.intellij.ui.BadgeIcon",
            "com.intellij.util.io.LimitedInputStream", "com.intellij.diff.DiffManager",
            "com.intellij.ide.passwordSafe.PasswordSafe", "com.google.gson.JsonObject"));
        whenRenderingMarkdown_formatsHeading(loader);
    }

    private static void whenLoadingPlugin_resolvesAllSignatures(ClassLoader loader, List<String> names) {
        // Arrange
        var unresolved = new java.util.ArrayList<String>();

        // Act
        for (String name : names) {
            try {
                loader.loadClass(name).getDeclaredMethods();
            } catch (ClassNotFoundException | LinkageError failure) {
                unresolved.add(name + " (" + failure + ")");
            }
        }

        // Assert
        if (names.isEmpty() || !unresolved.isEmpty()) throw new AssertionError("Rider classpath check failed " + unresolved);
    }

    private static void whenRenderingMarkdown_formatsHeading(ClassLoader loader) throws Exception {
        // Arrange
        var md = loader.loadClass("reviews.Presentation").getDeclaredMethod("markdown", String.class);
        md.setAccessible(true);

        // Act
        var html = md.invoke(null, "# Plan").toString();

        // Assert
        if (!html.contains("<h1>Plan")) throw new AssertionError(html);
    }
}
