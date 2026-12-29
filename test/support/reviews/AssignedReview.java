package reviews;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import reviews.discussion.Discussion;
import reviews.discussion.Markdown;
import reviews.model.Details;
import reviews.model.Pull;
import static reviews.ReviewSamples.*;

// Construct on the EDT. HTTP setup runs before dispatch.
final class AssignedReview {
    final Pull p = samplePull(REQUEST);
    final Pull pinned = samplePull(REQUEST.replace("42,", "75,"));
    final Pull draft = samplePull(REQUEST.replace("42,", "64,\"draft\":true,"));
    final ArrayList<String> clicks = new ArrayList<>();
    final ArrayList<Pull> loads = new ArrayList<>();
    final AtomicInteger comparisons = new AtomicInteger();
    final ReviewPanel panel = new ReviewPanel(loads::add, (action, thread) -> clicks.add(action + thread.get("id")),
        comparisons::incrementAndGet);

    AssignedReview() {
        pinned.pinned = true;
        panel.display(List.of(p, draft, pinned));
    }

    void open(Details d) {
        panel.queue.search.setText("repo#42");
        panel.queue.list.setSelectedIndex(0);
        panel.details(d, d, Markdown.markdown(d.pull().description), new Discussion(d.threads()), null);
    }

    void changes(Details d) {
        open(d);
        panel.tabs.setSelectedIndex(1);
        panel.files.setSelectionRow(1);
        panel.diff.addActionListener(e -> clicks.add(panel.files.selectedFile().path()));
    }
}
