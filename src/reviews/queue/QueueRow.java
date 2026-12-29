package reviews.queue;

import com.intellij.util.ui.JBUI;
import javax.swing.*;
import java.awt.*;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.StringJoiner;
import reviews.model.Pull;
import static reviews.ui.Controls.*;
import static reviews.model.Pull.COUNT_UNAVAILABLE;

public final class QueueRow extends JPanel implements ListCellRenderer<Pull> {
    private final JLabel first = label(""), second = label(""), third = label("");
    private final JLabel id = label(""), deadline = label(""), approvals = label("");

    public QueueRow() {
        super(new GridLayout(3, 1, 0, JBUI.scale(3)));
        first.setFont(first.getFont().deriveFont(Font.BOLD));
        add(pair(first, id));
        add(pair(second, deadline));
        add(pair(third, approvals));
    }

    private JPanel pair(JLabel text, JLabel detail) {
        var line = new JPanel(new BorderLayout(JBUI.scale(5), 0));
        line.setOpaque(false);
        line.add(text);
        line.add(detail, BorderLayout.EAST);
        return line;
    }

    public Component getListCellRendererComponent(JList<? extends Pull> list, Pull p, int index, boolean selected, boolean focus) {
        setBackground(selected ? list.getSelectionBackground() : list.getBackground());
        setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, JBUI.scale(3), 0, 0, selected ? ACCENT : getBackground()),
            JBUI.Borders.empty(8, 9, 8, 12)));
        var color = selected ? list.getSelectionForeground() : list.getForeground();
        var secondary = selected ? color : MUTED;
        first.setForeground(color);
        id.setForeground(secondary);
        second.setForeground(secondary);
        approvals.setForeground(secondary);
        deadline.setForeground(urgent(p) ? (p.due.isBefore(LocalDate.now()) ? RED : AMBER) :
            p.pending() && LocalDate.now().plusDays(1).equals(p.due) ? AMBER : secondary);
        third.setForeground(p.filesSinceReview != null && p.filesSinceReview > 0 ? ACCENT :
            "Tested".equals(p.qa) ? GREEN : secondary);
        first.setText(p.title);
        id.setText("#" + p.id);
        second.setText((p.authored ? p.project : p.author) + "  ·  " + p.repo + " → " + p.version());
        third.setText(flags(p));
        deadline.setText(p.authored ? p.age() + "d old" : due(p));
        approvals.setText(p.approvals + "/" + p.reviewers + " approvals");
        setToolTipText(p.key + "   " + p.title + "   ·   " + p.age() + "d old" +
            (p.due == null ? "" : "   ·   Due " + p.due) + "   ·   " + third.getText());
        return this;
    }

    static String due(Pull p) {
        if (p.due == null) return "No deadline";
        long days = ChronoUnit.DAYS.between(LocalDate.now(), p.due);
        return days < 0 ? -days + "d overdue" : days == 0 ? "Due today" : days == 1 ? "Tomorrow" : "In " + days + "d";
    }

    public static boolean urgent(Pull p) {
        return p.pending() && p.due != null && !p.due.isAfter(LocalDate.now());
    }

    public static String openTasks(int count) {
        return count == 0 ? "" : count + (count == 1 ? " open task" : " open tasks");
    }

    public static String flags(Pull p) {
        var flags = new StringJoiner("   ·   ");
        if (p.filesSinceReview != null) {
            int count = p.filesSinceReview;
            flags.add(count == COUNT_UNAVAILABLE ? "Count unavailable" :
                count == 1 ? "1 file since review" : count + " files since review");
        } else if (p.newCommits) flags.add("Counting files…");
        if (p.unreadComments) flags.add("New comments");
        if (p.authored) {
            flags.add(p.comments == 1 ? "1 comment" : p.comments + " comments");
            if (p.tasks > 0) flags.add(openTasks(p.tasks));
        }
        if (p.unreadCommits) flags.add("New commits");
        if (p.pinned) flags.add("Pinned");
        if (p.draft) flags.add("Draft");
        if (p.approved) flags.add("Approved");
        else if (p.reviewed) flags.add("Reviewed");
        else if ("NEEDS_WORK".equals(p.status)) flags.add("Needs work");
        if (p.lastCandidate && "Build passed".equals(p.build)) flags.add("Last reviewer");
        if (!p.priority.isBlank()) flags.add(p.priority);
        if (!p.qa.isBlank()) flags.add(p.qa);
        return flags.toString();
    }
}
