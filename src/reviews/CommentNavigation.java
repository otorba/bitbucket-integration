package reviews;

import com.google.gson.JsonObject;
import com.intellij.icons.AllIcons;
import javax.swing.*;
import java.util.*;
import java.util.function.BiConsumer;
import static reviews.Bitbucket.Change;
import static reviews.Pull.*;

final class CommentNavigation extends Box {
    private record Stop(Change file, JsonObject thread, int position, int line) {}
    private static final Comparator<Stop> ORDER = Comparator.comparingInt(Stop::position)
        .thenComparingInt(Stop::line).thenComparingLong(s -> s.thread.get("id").getAsLong());

    final JButton previous = new JButton(AllIcons.Actions.PreviousOccurence);
    final JButton next = new JButton(AllIcons.Actions.NextOccurence);
    private final JLabel count = new JLabel();
    private final ChangedFiles files;
    private final List<Stop> stops = new ArrayList<>();
    private int before, after;
    private boolean pending;

    CommentNavigation(ChangedFiles files, List<JsonObject> threads, BiConsumer<Change, JsonObject> open) {
        super(BoxLayout.X_AXIS);
        this.files = files;
        for (var thread : threads) {
            if (!(thread.get("anchor") instanceof JsonObject anchor) || Presentation.settled(thread)) continue;
            var file = files.fileForAnchor(anchor);
            if (file != null) stops.add(new Stop(file, thread, files.position(file), number(anchor, "line")));
        }
        stops.sort(ORDER);
        add(count);
        for (var button : List.of(previous, next)) {
            String name = (button == previous ? "Previous" : "Next") + " unresolved comment";
            button.setToolTipText(name);
            button.getAccessibleContext().setAccessibleName(name);
            button.addActionListener(e -> {
                if (pending) return;
                pending = true;
                var target = stops.get(button == previous ? before : after);
                open.accept(target.file, target.thread);
            });
            add(button);
        }
    }

    void cancelled() { pending = false; }

    // Advance only after a successful load. Direct file opens start before its first thread.
    void opened(Change file, JsonObject thread) {
        pending = false;
        int size = stops.size();
        int index = -1;
        if (size > 0) {
            if (stops.get(after).thread == thread) index = after;
            else if (stops.get(before).thread == thread) index = before;
            else {
                int line = thread == null ? -1 : number(object(thread, "anchor"), "line");
                index = Collections.binarySearch(stops, new Stop(file, thread, files.position(file), line), ORDER);
            }
            int position = index >= 0 ? index : -index - 1;
            before = position == 0 ? size - 1 : position - 1;
            after = (index >= 0 ? position + 1 : position) % size;
        }
        count.setText(index >= 0 ? "Unresolved " + (index + 1) + "/" + size : size + " unresolved");
        previous.setEnabled(size > 0);
        next.setEnabled(size > 0);
    }
}
