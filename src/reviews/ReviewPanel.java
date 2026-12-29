package reviews;

import com.google.gson.JsonObject;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.components.JBTabbedPane;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.function.*;
import reviews.bitbucket.Bitbucket;
import reviews.diff.ChangedFiles;
import reviews.discussion.Discussion;
import reviews.discussion.DiscussionView;
import reviews.drafts.DraftPanel;
import reviews.drafts.Drafts;
import reviews.model.Change;
import reviews.model.Details;
import reviews.model.Pull;
import reviews.queue.QueuePanel;
import static reviews.bitbucket.Bitbucket.*;
import static reviews.ui.Controls.*;
import static reviews.model.Pull.*;

final class ReviewPanel extends JPanel {
    final JButton diff = new JButton("Open diff"), preview = new JButton("Preview Markdown"),
        inline = new JButton("File / line comment…");
    final JCheckBox since = new JCheckBox("Since my last review");
    final JLabel comparisonHint = label("");
    final ChangedFiles files = new ChangedFiles(diff, preview, inline);
    final JLabel status = label("Open the tool window options and choose Account to connect to Bitbucket.");
    final JEditorPane description = reader();
    final JTextArea commits = new JTextArea();
    final DraftPanel drafts = new DraftPanel();
    final JTabbedPane tabs = new JBTabbedPane();
    final ReviewHeader header = new ReviewHeader();
    private final JLabel empty = label("");
    private final JBSplitter split = new JBSplitter(false, 0.32f);
    final DiscussionView discussion;
    private String pendingOverview;
    private JsonObject pendingDiff;
    private List<String> pendingChecks;
    // Only indices, scroll offsets and expansion bits survive a switch. Never retain a Swing model.
    private static final class View {
        int tab;
        boolean resolved, range;
        final int[] scroll = new int[5];
        ChangedFiles.Position allFiles, rangeFiles;
    }
    private final LinkedHashMap<Revision, View> views = new LinkedHashMap<>(16, .75f, true);
    private View view = new View();
    final QueuePanel queue = new QueuePanel(this::changeSelection, header::updatePin);
    private final Consumer<Pull> select;
    private final BiConsumer<String, JsonObject> onThread;
    Details selected, full;

    ReviewPanel(Consumer<Pull> select, BiConsumer<String, JsonObject> onThread, Runnable changeComparison) {
        super(new BorderLayout());
        this.select = select;
        this.onThread = onThread;
        discussion = new DiscussionView(() -> selected, this::threadAction,
            reaction -> firePropertyChange("toggleReaction", null, reaction));
        var right = new JPanel(new BorderLayout());
        right.add(header, BorderLayout.NORTH);
        commits.setEditable(false);
        commits.setLineWrap(true);
        commits.setWrapStyleWord(true);
        commits.setMargin(JBUI.insets(8, 12));
        tabs.addTab("Overview", scroll(description));
        var fileActions = new JPanel(new GridLayout(1, 4, JBUI.scale(4), 0));
        fileActions.add(diff);
        fileActions.add(files.next);
        fileActions.add(preview);
        fileActions.add(inline);
        var fileBar = Box.createHorizontalBox();
        fileBar.add(fileActions);
        fileBar.add(Box.createHorizontalGlue());
        fileActions.setMaximumSize(fileActions.getPreferredSize());
        var changes = withBar(scroll(files), fileBar);
        comparisonHint.setForeground(MUTED);
        since.addActionListener(e -> {
            rememberFiles();
            if (since.isSelected()) {
                files.display(null, null);
                loadingChanges(0);
            }
            changeComparison.run();
        });
        changes.add(row(since, comparisonHint), BorderLayout.NORTH);
        tabs.addTab("Changes", changes);
        tabs.addTab("Discussion", withBar(scroll(discussion.conversation), discussion.resolved));
        tabs.addTab("Commits", scroll(commits));
        tabs.addTab("My drafts (0)", drafts);
        tabs.addChangeListener(e -> {
            pendingDiff = null;
            showSelectedTab();
        });
        discussion.resolved.addActionListener(e -> {
            updateDiscussionCount();
            showThreads();
        });
        empty.setHorizontalAlignment(SwingConstants.CENTER);
        empty.setForeground(MUTED);
        var body = new JPanel(new CardLayout());
        body.add(empty, "empty");
        body.add(tabs, "review");
        right.add(body);
        split.setFirstComponent(queue);
        split.setSecondComponent(right);
        split.setDividerWidth(JBUI.scale(1));
        queue.setMinimumSize(JBUI.size(325, 140));
        right.setMinimumSize(JBUI.size(380, 140));
        add(split);
        status.setBorder(JBUI.Borders.empty(4, 10));
        status.addPropertyChangeListener("text", e -> status.setVisible(!status.getText().isEmpty()));
        add(status, BorderLayout.SOUTH);
        clear();
    }

    @Override public void doLayout() {
        boolean vertical = getWidth() < JBUI.scale(730);
        if (split.isVertical() != vertical) split.setOrientation(vertical);
        super.doLayout();
    }

    void openAuthor(String key) {
        if (queue.openAuthor(key)) tabs.setSelectedIndex(2);
    }

    void display(List<Pull> pulls) { display(pulls, false); }

    void display(List<Pull> pulls, boolean retry) {
        display(pulls, retry, (p, old) -> {});
    }

    void display(List<Pull> pulls, boolean retry, BiConsumer<Pull, Pull> prepare) {
        queue.display(pulls, retry, prepare);
        if (queue.isEmpty()) views.clear();
    }

    private void rememberFiles() {
        if (pendingChecks != null || selected == null || files.getRowCount() == 0) return;
        if (selected == full) view.allFiles = files.position();
        else view.rangeFiles = files.position();
        view.scroll[selected == full ? 1 : 4] = files.getVisibleRect().y;
    }

    private void remember() {
        if (full == null) return;
        view.tab = tabs.getSelectedIndex();
        view.resolved = discussion.resolved.isSelected();
        if (pendingOverview == null) view.scroll[0] = description.getVisibleRect().y;
        if (!discussion.pending) view.scroll[2] = discussion.conversation.getVisibleRect().y;
        if (commits.getDocument().getLength() != 0) view.scroll[3] = commits.getVisibleRect().y;
        rememberFiles();
        views.put(full.pull().revision, view);
        if (views.size() > 10) views.pollFirstEntry();
    }

    private void restoreScroll(JComponent component, int index) {
        int y = view.scroll[index];
        if (y == 0) return;
        var owner = selected;
        SwingUtilities.invokeLater(() -> {
            if (selected == owner && component.getParent() instanceof JViewport viewport)
                ((JScrollPane) viewport.getParent()).getVerticalScrollBar().setValue(y);
        });
    }

    private void changeSelection(Pull p) {
        remember();
        clear();
        view = p == null ? null : views.get(p.revision);
        if (view == null) {
            view = new View();
            if (queue.mine()) tabs.setSelectedIndex(2);
        } else tabs.setSelectedIndex(view.tab);
        discussion.resolved.setSelected(view.resolved);
        if (p != null) {
            since.setVisible(!p.authored);
            comparisonHint.setVisible(!p.authored);
            inline.setVisible(!p.authored);
            drafts.add.setVisible(!p.authored);
            drafts.submit.setText(p.authored ? "Submit replies…" : "Submit review…");
            empty.setText("");
            header.display(p);
        }
        select.accept(p);
    }

    void loadFailed(Exception error, Runnable refresh) {
        if (full != null) clear();
        if (error instanceof ReviewChanged && !queue.retrying() && refresh != null) {
            empty.setText("Review changed. Updating the queue…");
            refresh.run();
            return;
        }
        empty.setText("Could not verify this review. Refresh to try again.");
        showError(error);
    }

    void showError(Exception e) {
        pendingDiff = null;
        status.setText((e instanceof java.io.IOException || e instanceof IllegalStateException)
            && e.getMessage() != null ? e.getMessage() : "Request failed (" + e.getClass().getSimpleName() + "). Check account and refresh.");
    }

    private void clear() {
        selected = full = null;
        since.setSelected(false);
        since.setEnabled(false);
        showDrafts(null);
        for (var b : List.of(diff, preview, inline)) b.setEnabled(false);
        header.clear();
        tabs.setVisible(false);
        empty.setText("Select a pull request to review");
        empty.setVisible(true);
        pendingOverview = null;
        pendingDiff = null;
        pendingChecks = null;
        discussion.display(null);
        if (description.getDocument().getLength() > 0)
            description.setDocument(description.getEditorKit().createDefaultDocument());
        if (commits.getDocument().getLength() > 0) commits.setDocument(new javax.swing.text.PlainDocument());
        if (files.getRowCount() > 0) files.display(null, null);
    }

    void showDrafts(Drafts store) {
        var entries = store == null ? List.<Drafts.Entry>of() : store.entries();
        drafts.display(store, entries);
        tabs.setTitleAt(tabs.indexOfComponent(drafts), "My drafts (" + entries.size() + ")");
    }

    Details initial(Bitbucket client, Details d) {
        if (view.range) {
            var range = client.cachedRange(d);
            if (range != null) return range;
        }
        return d;
    }

    void details(Details d, Details initial, String html, Discussion discussion, List<String> saved) {
        remember();
        full = d;
        this.discussion.display(discussion);
        var p = d.pull();
        header.details(p, d.build(), queue.active().tasks);
        pendingOverview = html;
        updateDiscussionCount();
        if (selected != null && selected.files() == initial.files() && selected.pull().sameComparison(initial.pull())) {
            // Mutable data changed while this tree was visible. Retain its live selection and checks.
            selected = initial;
            updateTabCounts(initial);
            showSelectedTab();
        } else comparison(initial, saved);
        empty.setVisible(false);
        tabs.setVisible(true);
    }

    void loadingChanges(int count) {
        comparisonHint.setText("Loading changes… " + count + " files loaded · Uncheck to cancel");
    }

    void authorTab(Details data) {
        var thread = pendingDiff;
        pendingDiff = null;
        full = selected = data;
        updateTabCounts(data);
        showSelectedTab();
        if (thread != null) onThread.accept("diff", thread);
    }

    private void updateTabCounts(Details d) {
        tabs.setTitleAt(1, d.files() == null ? "Changes" : "Changes (" + d.files().size() + ")");
        tabs.setTitleAt(3, d.commits() == null ? "Commits" : "Commits (" + d.commits().size() + ")");
    }

    void comparison(Details d, List<String> saved) {
        selected = d;
        view.range = d != full;
        since.setSelected(view.range);
        var p = full.pull();
        if (d != full && queue.active() != null && queue.active().sameComparison(p)) {
            queue.active().filesSinceReview = d.files().size();
            queue.list.repaint();
        }
        since.setEnabled(p.newCommits);
        String previous = p.lastReviewed;
        comparisonHint.setText(previous.isBlank() ? "No previous Bitbucket review" :
            !p.newCommits ? "No changes since your last review" :
            d == full ? "Last reviewed at " + shortHash(previous) :
            d.files().isEmpty() ? "No file changes" :
            range(previous, p.head));
        comparisonHint.setToolTipText(previous.isBlank() ? null : previous + " → " + p.head);
        pendingChecks = saved == null ? List.of() : saved;
        updateTabCounts(d);
        showSelectedTab();
    }

    // The full PR and its range share the same overview, commits and discussion.
    private void showSelectedTab() {
        if (selected == null) return;
        int tab = tabs.getSelectedIndex();
        if ((tab == 1 && full.files() == null) || (tab == 3 && full.commits() == null)) {
            firePropertyChange("loadTab", -1, tab);
            return;
        }
        if (tab == 2 && queue.active().unreadComments && !queue.active().authored) {
            queue.active().unreadComments = false;
            queue.list.repaint();
        }
        if ((tab == 1 || tab == 3) && queue.active().unreadCommits) {
            queue.active().unreadCommits = false;
            queue.list.repaint();
        }
        switch (tab) {
            case 0 -> {
                if (pendingOverview == null) return;
                description.setText(pendingOverview);
                description.setCaretPosition(0);
                restoreScroll(description, 0);
                pendingOverview = null;
            }
            case 1 -> ensureFiles();
            case 2 -> { if (discussion.pending) showThreads(); }
            case 3 -> {
                if (commits.getDocument().getLength() != 0) return;
                commits.setText(String.join("\n\n", full.commits()));
                commits.setCaretPosition(0);
                restoreScroll(commits, 3);
            }
        }
    }

    Change fileForAnchor(JsonObject anchor) {
        ensureFiles();
        return files.fileForAnchor(anchor);
    }

    // A discussion link can open a diff before the Changes tab is visited.
    void ensureFiles() {
        if (pendingChecks == null) return;
        var saved = pendingChecks;
        pendingChecks = null;
        files.display(selected, saved, view.range ? view.rangeFiles : view.allFiles);
        restoreScroll(files, view.range ? 4 : 1);
    }

    private void threadAction(String action, JsonObject thread) {
        if ("diff".equals(action) && selected.files() == null) {
            // While Changes loads, follow the latest click without restarting the request.
            boolean loading = pendingDiff != null;
            pendingDiff = thread;
            if (!loading) firePropertyChange("loadTab", -1, 1);
        } else onThread.accept(action, thread);
    }

    private void updateDiscussionCount() {
        tabs.setTitleAt(2, "Discussion (" + discussion.visibleCount() + ")");
    }

    private void showThreads() {
        if (selected == null) return;
        discussion.showThreads(selected);
        restoreScroll(discussion.conversation, 2);
    }

    private static JPanel withBar(Component center, Component actions) {
        var panel = new JPanel(new BorderLayout());
        panel.add(center);
        panel.add(actions, BorderLayout.SOUTH);
        return panel;
    }
}
