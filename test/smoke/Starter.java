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
            var descriptor = PluginManagerCore.getPlugin(PluginId.getId("dev.otorba.bitbucket.reviews"));
            var ep = ToolWindowEP.EP_NAME.getExtensionList().stream()
                .filter(it -> "Bitbucket Reviews".equals(it.id)).findFirst().orElseThrow();
            var factory = ep.getToolWindowFactory(descriptor);
            if (!(factory instanceof reviews.ReviewsWindow)) throw new AssertionError(factory);
            verify(factory.getClass().getClassLoader());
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

    private static void verify(ClassLoader loader) throws Exception {
        try (var names = new BufferedReader(new InputStreamReader(
                Starter.class.getResourceAsStream("/review-classes.txt"), StandardCharsets.UTF_8))) {
            for (String name; (name = names.readLine()) != null;)
                loader.loadClass(name).getDeclaredMethods();
        }
        for (String name : List.of("com.intellij.ui.BadgeIcon", "com.intellij.util.io.LimitedInputStream",
            "com.intellij.diff.DiffManager", "com.intellij.ide.passwordSafe.PasswordSafe", "com.google.gson.JsonObject")) {
            loader.loadClass(name).getDeclaredMethods();
        }
        var md = loader.loadClass("reviews.Presentation").getDeclaredMethod("markdown", String.class);
        md.setAccessible(true);
        if (!md.invoke(null, "# Plan").toString().contains("<h1>Plan")) throw new AssertionError();
    }
}
