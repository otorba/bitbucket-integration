package reviews;

import com.intellij.icons.AllIcons;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.Locale;
import reviews.model.Pull;
import reviews.queue.QueueRow;
import static reviews.model.Json.*;
import static reviews.model.Pull.*;
import static reviews.ui.Controls.*;

// The open PR's title, build, reviewers and Review menu.
final class ReviewHeader extends JPanel {
    final JButton pin = new JButton(), review = new JButton("Review ▾") {
        @Override public boolean isDefaultButton() { return true; }
    };
    final JButton reviewers = new JButton();
    final JMenuItem mark = new JMenuItem("Mark reviewed"), open = new JMenuItem("Open in browser"),
        copy = new JMenuItem("Copy link"), approve = new JMenuItem("Approve"),
        needs = new JMenuItem("Needs work"), comment = new JMenuItem("Comment…");
    final JLabel title = label("Select a pull request"), number = label(""), summary = label("");
    final JLabel build = label(""), tasks = label("");
    final JPopupMenu actions = new JPopupMenu(), people = new JPopupMenu();

    ReviewHeader() {
        super(new BorderLayout());
        number.setForeground(MUTED);
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + JBUI.scale(1)));
        for (var b : List.of(pin, reviewers)) {
            b.setBorder(JBUI.Borders.empty(2, 4));
            b.setContentAreaFilled(false);
            b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }
        actions.add(comment);
        actions.add(needs);
        actions.add(approve);
        actions.addSeparator();
        actions.add(mark);
        actions.addSeparator();
        actions.add(copy);
        actions.add(open);
        review.addActionListener(e -> actions.show(review, review.getWidth() - actions.getPreferredSize().width, review.getHeight()));
        reviewers.addActionListener(e -> people.show(reviewers, 0, reviewers.getHeight()));
        summary.setForeground(MUTED);
        tasks.setForeground(AMBER);
        add(line(number, title, row(pin, review)), BorderLayout.NORTH);
        add(line(null, summary, row(build, reviewers, tasks)));
    }

    void display(Pull p) {
        pin.setVisible(!p.authored);
        review.setVisible(!p.authored);
        number.setText("#" + p.id);
        number.setToolTipText(p.key);
        title.setText(p.title);
        title.setToolTipText(p.key + "   " + p.title);
        String refs = p.source + " → " + p.target;
        summary.setText(refs);
        summary.setToolTipText(p.key + "   " + refs + "   " + p.head);
        updatePin(p);
        mark.setText(p.reviewed ? "Return to queue" : "Mark reviewed");
        for (var b : List.of(pin, review, open, copy)) b.setEnabled(true);
        setVisible(true);
    }

    void details(Pull p, String status, int openTasks) {
        build.setText(status);
        build.setForeground(switch (status) {
            case "Build passed" -> GREEN;
            case "Build failed" -> RED;
            default -> MUTED;
        });
        tasks.setText(QueueRow.openTasks(openTasks));
        reviewers.setText(p.approvals + "/" + p.reviewers + " approved ▾");
        var avatars = new Initials(p.reviewers);
        reviewers.setIcon(avatars);
        reviewers.setVisible(true);
        people.removeAll();
        for (var entry : p.participants) {
            var person = entry.getAsJsonObject();
            String name = user(person);
            if (name.isBlank()) name = str(object(person, "user"), "name");
            avatars.add(name);
            String state = approved(person) ? "Approved" : "NEEDS_WORK".equals(str(person, "status")) ? "Needs work" : "Pending";
            var item = label(name + "    ·    " + state);
            item.setBorder(JBUI.Borders.empty(4, 10));
            people.add(item);
        }
        approve.setText(p.approved ? "Unapprove" : "Approve");
        needs.setText("NEEDS_WORK".equals(p.status) ? "Clear needs work" : "Needs work");
        approve.setEnabled(p.assigned() && !p.draft);
        needs.setEnabled(p.assigned() && !p.draft);
        comment.setEnabled(p.assigned());
        mark.setEnabled(p.assigned());
    }

    void clear() {
        for (var b : List.of(pin, review, mark, copy, open, approve, needs, comment)) b.setEnabled(false);
        actions.setVisible(false);
        people.setVisible(false);
        people.removeAll();
        build.setText("");
        tasks.setText("");
        reviewers.setVisible(false);
        setVisible(false);
    }

    void updatePin(Pull p) {
        pin.setIcon(p.pinned ? AllIcons.Nodes.Favorite : AllIcons.Nodes.NotFavoriteOnHover);
        pin.setToolTipText(p.pinned ? "Unpin" : "Pin");
        pin.getAccessibleContext().setAccessibleName(pin.getToolTipText());
    }

    private static final class Initials implements Icon {
        private final String[] initials;
        private static final Color[] COLORS = {new Color(0x465984), new Color(0x795682), new Color(0x397464)};

        private int count;

        Initials(int reviewers) {
            initials = new String[Math.min(COLORS.length, reviewers)];
        }

        void add(String displayName) {
            if (count == initials.length) return;
            String name = displayName.strip();
            int last = name.lastIndexOf(' ');
            initials[count++] = name.isEmpty() ? "?" : (name.substring(0, 1) +
                (last < 0 ? "" : name.substring(last + 1, last + 2))).toUpperCase(Locale.ROOT);
        }

        public int getIconWidth() { return JBUI.scale(initials.length * 16 + 4); }
        public int getIconHeight() { return JBUI.scale(20); }

        public void paintIcon(Component c, Graphics g, int x, int y) {
            var graphics = (Graphics2D) g.create();
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setFont(c.getFont().deriveFont(Font.BOLD, (float) JBUI.scale(9)));
            var fm = graphics.getFontMetrics();
            int size = getIconHeight();
            for (int i = 0; i < initials.length; i++, x += JBUI.scale(16)) {
                graphics.setColor(COLORS[i]);
                graphics.fillOval(x, y, size, size);
                graphics.setColor(Color.WHITE);
                graphics.drawString(initials[i], x + (size - fm.stringWidth(initials[i])) / 2,
                    y + (size - fm.getHeight()) / 2 + fm.getAscent());
            }
            graphics.dispose();
        }
    }
}
