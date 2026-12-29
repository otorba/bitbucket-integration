package reviews;

import java.util.*;
import static reviews.ReviewSamples.*;
import static reviews.SwingFixture.*;

final class ReviewPanelChecks {
    static void run() throws Exception {
        var d = Loopback.details();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            queueFilters();
            reviewHeader(d);
            panelLayout(d);
            openWithEnter(d);
            queueLayout(samplePull(REQUEST));
        });
    }

    private static void queueFilters() {
        var review = new AssignedReview();
        var panel = review.panel;

        panel.status.setText("");
        assert !panel.status.isVisible();
        assert panel.queue.getModel().getSize() == 2 && panel.queue.getModel().getElementAt(0) == review.pinned;
        panel.search.setText("repo#42");
        assert panel.queue.getModel().getSize() == 1;
        panel.queue.setSelectedIndex(0);
        assert !panel.approve.isEnabled();
        panel.search.setText("");
        panel.filter.setSelectedItem("Drafts");
        assert panel.queue.getModel().getSize() == 1 && panel.queue.getModel().getElementAt(0) == review.draft;
    }

    private static void reviewHeader(Bitbucket.Details d) {
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        assert panel.title.getText().equals("Review plan") : panel.title.getText();
        assert panel.count.getText().equals("1 of 3 assigned") : panel.count.getText();
        assert panel.number.getText().equals("#42") && panel.people.getComponentCount() == 2;
        assert panel.reviewers.getText().startsWith("1/2 approved");
        assert ((javax.swing.JLabel) panel.people.getComponent(1)).getText().contains("Approved");
        assert panel.actions.getComponent(0) == panel.comment && panel.actions.getComponent(1) == panel.needs
            && panel.actions.getComponent(2) == panel.approve && panel.actions.getComponent(4) == panel.mark;
        assert panel.actions.getComponent(6) == panel.copy && panel.actions.getComponent(7) == panel.open;
        panel.tabs.setSelectedIndex(1);
        assert panel.files.selectedFile().equals(d.files().getFirst());
        assert panel.approve.isEnabled() && panel.preview.isEnabled();
        panel.tabs.setSelectedIndex(2);
        assert panel.discussion.conversation.getText().contains("plan.md:2") && panel.discussion.conversation.getText().contains("Yes");
    }

    private static void panelLayout(Bitbucket.Details d) {
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        panel.tabs.setSelectedIndex(1);
        panel.setSize(1386, 340);
        layout(panel);
        assert panel.search.getWidth() > 90 : panel.search.getSize();
        assert panel.tabs.getWidth() > 800 && panel.tabs.getHeight() >= 230 : panel.tabs.getSize();
        panel.setSize(470, 740);
        layout(panel);
        assert panel.tabs.getWidth() >= 430 && panel.tabs.getHeight() > 320 : panel.tabs.getSize();
        panel.order.setSelectedIndex(1);
        assert panel.selected == d && panel.review.isEnabled();
    }

    private static void openWithEnter(Bitbucket.Details d) {
        var review = new AssignedReview();
        var panel = review.panel;
        review.open(d);
        panel.tabs.setSelectedIndex(1);
        panel.files.setSelectionRow(0);
        assert !panel.diff.isEnabled() && !panel.preview.isEnabled();
        panel.files.setSelectionRow(2);
        assert panel.files.selectedFile().path().equals("plan.md");
        panel.diff.addActionListener(e -> review.clicks.add(panel.files.selectedFile().path()));
        panel.files.getActionMap().get("open").actionPerformed(null);
        assert review.clicks.removeFirst().equals("plan.md");
    }

    private static void queueLayout(Pull p) {
        var panel = new ReviewPanel(ignored -> {}, (action, thread) -> {}, () -> {});
        var queue = panel.queue;
        queue.setSize(420, 270);
        var renderer = queue.getCellRenderer();
        int[] measured = {0};
        queue.setCellRenderer((list, value, index, selected, focused) -> {
            measured[0]++;
            return renderer.getListCellRendererComponent(list, value, index, selected, focused);
        });
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long bytes = bean.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        panel.display(Collections.nCopies(500, p));
        var last = queue.getCellBounds(499, 499);
        System.out.printf(Locale.ROOT, "Queue of 500, layout renderer calls: %d, %.1f ms, %.3f MiB allocated on EDT%n",
            measured[0], (System.nanoTime() - start) / 1e6, (bean.getCurrentThreadAllocatedBytes() - bytes) / 1048576.0);
        assert last.height > 0 && last.width == queue.getWidth() && last.y == 499 * last.height : last;
        assert measured[0] <= 2 : "Measured " + measured[0] + " cards for a fixed-height queue";
        panel.display(List.of());
        assert queue.getPrototypeCellValue() == null : "Disconnected queue retained a PR";
    }
}
