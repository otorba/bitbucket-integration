package reviews;

import com.google.gson.JsonObject;
import javax.swing.*;
import java.util.*;

import reviews.bitbucket.Bitbucket;
import reviews.discussion.Reaction;
import reviews.model.Details;
import reviews.model.Pull;
import static reviews.SwingFixture.link;

// The calling test thread owns HTTP. Swing controls are accessed on the EDT.
final class AuthoredReview {
    final Bitbucket client;
    final Pull pull;
    final Bitbucket.Overview overview;
    final ReviewPanel panel;
    final List<Integer> requests = new ArrayList<>();
    final List<String> actions = new ArrayList<>();
    final List<JsonObject> targets = new ArrayList<>();
    final List<Reaction> toggles = new ArrayList<>();
    Details data;

    AuthoredReview(Loopback site) throws Exception {
        this(site, site.myPull());
    }

    AuthoredReview(Loopback site, Pull pull) throws Exception {
        client = site.api;
        this.pull = pull;
        overview = client.overview(pull, 2);
        data = overview.data();
        var owner = new ReviewPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            var view = owner[0] = new ReviewPanel(selected -> {}, (action, thread) -> {
                actions.add(action);
                targets.add(thread);
            }, () -> {});
            view.queue.authored(Map.of(pull.key, pull), false);
            view.openAuthor(pull.key);
            view.addPropertyChangeListener("loadTab", e -> requests.add((Integer) e.getNewValue()));
            view.addPropertyChangeListener("toggleReaction", e -> toggles.add((Reaction) e.getNewValue()));
            view.details(data, data, overview.html(), overview.discussion(), null);
        });
        panel = owner[0];
    }

    void openTab(int tab) throws Exception {
        SwingUtilities.invokeAndWait(() -> panel.tabs.setSelectedIndex(tab));
        deliver(requestedTab());
    }

    Details requestedTab() throws Exception {
        return client.authorTab(data, requests.removeFirst());
    }

    void deliver(Details loaded) throws Exception {
        data = loaded;
        SwingUtilities.invokeAndWait(() -> panel.authorTab(loaded));
    }

    void follow(String href) {
        var reader = panel.discussion.conversation;
        reader.fireHyperlinkUpdate(link(reader, href));
    }

    JEditorPane inline() {
        var scroll = (JScrollPane) panel.discussion.inlineThread(data, 0);
        return (JEditorPane) scroll.getViewport().getView();
    }
}
