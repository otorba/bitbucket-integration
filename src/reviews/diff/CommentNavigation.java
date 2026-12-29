package reviews.diff;

import com.google.gson.JsonObject;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.keymap.KeymapUtil;
import com.intellij.openapi.util.SystemInfo;
import javax.swing.*;
import java.util.*;
import java.util.function.BiConsumer;
import reviews.discussion.Discussion;
import reviews.model.Change;
import static reviews.model.Json.*;

public final class CommentNavigation extends Box {
    private record Stop(Change file, JsonObject thread, int position, int line) {}
    private static final Comparator<Stop> ORDER = Comparator.comparingInt(Stop::position)
        .thenComparingInt(Stop::line).thenComparingLong(s -> s.thread.get("id").getAsLong());

    public final JButton previous = new JButton(AllIcons.Actions.PreviousOccurence);
    public final JButton next = new JButton(AllIcons.Actions.NextOccurence);
    private final JLabel count = new JLabel();
    private final ChangedFiles files;
    private final List<Stop> stops = new ArrayList<>();
    private int before, after;
    private boolean pending;

    public CommentNavigation(ChangedFiles files, List<JsonObject> threads, BiConsumer<Change, JsonObject> open) {
        super(BoxLayout.X_AXIS);
        this.files = files;
        for (var thread : threads) {
            if (!(thread.get("anchor") instanceof JsonObject anchor) || Discussion.settled(thread)) continue;
            var file = files.fileForAnchor(anchor);
            if (file != null) stops.add(new Stop(file, thread, files.position(file), number(anchor, "line")));
        }
        stops.sort(ORDER);
        add(count);
        for (var button : List.of(previous, next)) {
            String name = (button == previous ? "Previous" : "Next") + " unresolved comment";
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

    public void bindShortcuts(JComponent diff, JButton nextFile) {
        bind(diff, previous, SystemInfo.isMac ? "ctrl alt meta UP" : "ctrl alt shift 3");
        bind(diff, next, SystemInfo.isMac ? "ctrl alt meta DOWN" : "ctrl alt shift 4");
        bind(diff, nextFile, SystemInfo.isMac ? "ctrl alt meta RIGHT" : "ctrl alt shift 5");
    }

    private static void bind(JComponent diff, JButton button, String shortcut) {
        var key = KeyStroke.getKeyStroke(shortcut);
        var name = button.getAccessibleContext().getAccessibleName();
        button.setToolTipText(name + " (" + KeymapUtil.getKeystrokeText(key) + ")");
        diff.registerKeyboardAction(e -> button.doClick(0), key, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
    }

    public void cancelled() { pending = false; }

    // Advance only after a successful load. Direct file opens start before its first thread.
    public void opened(Change file, JsonObject thread) {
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
