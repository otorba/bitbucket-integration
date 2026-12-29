package reviews;

import com.google.gson.JsonObject;
import com.intellij.icons.AllIcons;
import com.intellij.ui.JBColor;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.components.*;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import javax.swing.event.*;
import javax.swing.text.html.*;
import java.awt.*;
import java.lang.ref.WeakReference;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.*;
import reviews.ReviewChanges.Change;
import static reviews.Bitbucket.*;
import static reviews.Pull.*;
import static reviews.Presentation.*;

final class ReviewPanel extends JPanel {
    static final Color GREEN = new JBColor(0x20733D, 0x89C990), RED = new JBColor(0xAD302D, 0xFF998B);
    private static final Color AMBER = new JBColor(0x8B5700, 0xEAC07D);
    private static final Color MUTED = JBColor.namedColor("Label.infoForeground", new JBColor(0x646A73, 0xADB3BD));
    private static final Color ACCENT = new JBColor(0x255FCC, 0x88B4FF);

    final JButton pin = new JButton(), review = new JButton("Review ▾") {
        @Override public boolean isDefaultButton() { return true; }
    };
    final JButton reviewers = new JButton();
    final JMenuItem mark = new JMenuItem("Mark reviewed"), open = new JMenuItem("Open in browser"),
        copy = new JMenuItem("Copy link"), approve = new JMenuItem("Approve"),
        needs = new JMenuItem("Needs work"), comment = new JMenuItem("Comment…");
    final JButton diff = new JButton("Open diff"), preview = new JButton("Preview Markdown"),
        inline = new JButton("File / line comment…");
    final JBTextField search = new JBTextField();
    final JTabbedPane queues = new JBTabbedPane();
    final JComboBox<String> filter = new JComboBox<>(new String[]{"Awaiting me", "All assigned", "Drafts", "Reviewed", "Approved", "New commits"});
    final JComboBox<String> versions = new JComboBox<>(new String[]{"All versions"});
    final JComboBox<String> order = new JComboBox<>(new String[]{"By deadline", "By priority"});
    final JCheckBox since = new JCheckBox("Since my last review");
    final JLabel comparisonHint = label("");
    final JCheckBox resolved = new JCheckBox("Show resolved");
    final JBList<Pull> queue = new JBList<>() {
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
    };
    final ChangedFiles files = new ChangedFiles(diff, preview, inline);
    final JLabel status = label("Open the tool window options and choose Account to connect to Bitbucket.");
    final JLabel count = label(""), title = label("Select a pull request"), number = label(""), summary = label("");
    final JLabel build = label(""), tasks = label("");
    final JEditorPane description = reader(), conversation = reader();
    final JTextArea commits = new JTextArea();
    final DraftPanel drafts = new DraftPanel();
    final JTabbedPane tabs = new JBTabbedPane();
    final JPopupMenu actions = new JPopupMenu(), people = new JPopupMenu();
    private final JPanel header = new JPanel(new BorderLayout());
    private final JLabel empty = label("");
    private final JBSplitter split = new JBSplitter(false, 0.32f);
    private List<Pull> pulls = List.of();
    private Map<String, Pull> authored = Map.of();
    private String otherSearch = "";
    private Object otherVersion = "All versions";
    Discussion discussion;
    private final Map<Integer, WeakReference<JEditorPane>> inlineReaders = new HashMap<>();
    private String pendingOverview;
    private JsonObject pendingDiff;
    private List<String> pendingChecks;
    private boolean pendingDiscussion, adjusting, retrying;
    private Pull active;
    // Only indices, scroll offsets and expansion bits survive a switch. Never retain a Swing model.
    private static final class View {
        int tab;
        boolean resolved, range;
        final int[] scroll = new int[5];
        ChangedFiles.Position allFiles, rangeFiles;
    }
    private final LinkedHashMap<Revision, View> views = new LinkedHashMap<>(16, .75f, true);
    private View view = new View();
    private final Consumer<Pull> select;
    private final BiConsumer<String, JsonObject> onThread;
    Details selected, full;

    ReviewPanel(Consumer<Pull> select, BiConsumer<String, JsonObject> onThread, Runnable changeComparison) {
        super(new BorderLayout());
        this.select = select;
        this.onThread = onThread;
        search.getEmptyText().setText("Search PRs");
        search.getAccessibleContext().setAccessibleName("Search PRs");
        versions.setPrototypeDisplayValue("All versions");
        versions.setRenderer(new DefaultListCellRenderer() {
            { putClientProperty("html.disable", true); }
        });
        var left = new JPanel(new BorderLayout());
        left.add(line(filter, search, versions), BorderLayout.NORTH);
        left.add(scroll(queue));
        left.add(line(null, count, order), BorderLayout.SOUTH);
        count.setForeground(MUTED);
        queue.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        queue.getEmptyText().setText("No matching reviews");
        queue.setCellRenderer(new Card());
        queue.addListSelectionListener(e -> {
            // Rider can keep a single selection adjusting across focus changes.
            if (!adjusting && active != queue.getSelectedValue()) changeSelection();
        });
        var assignedTab = new JPanel(new BorderLayout());
        assignedTab.add(left);
        queues.addTab("Assigned", assignedTab);
        queues.addTab("My PRs", new JPanel(new BorderLayout()));
        queues.addChangeListener(e -> {
            // Share the list and its visibility/count listeners. Only filters are per queue.
            ((JPanel) queues.getSelectedComponent()).add(left);
            adjusting = true;
            String query = search.getText();
            search.setText(otherSearch);
            otherSearch = query;
            Object version = versions.getSelectedItem();
            boolean mine = mine();
            filter.setVisible(!mine);
            order.setVisible(!mine);
            refreshRows(false, otherVersion);
            otherVersion = version;
            firePropertyChange("myPRs", !mine, mine);
        });
        for (var combo : List.of(filter, versions, order)) combo.addActionListener(e -> { if (!adjusting) render(false); });
        search.getDocument().addDocumentListener(new DocumentListener() {
            public void changedUpdate(DocumentEvent e) { if (!adjusting) render(false); }
            public void insertUpdate(DocumentEvent e) { if (!adjusting) render(false); }
            public void removeUpdate(DocumentEvent e) { if (!adjusting) render(false); }
        });

        var right = new JPanel(new BorderLayout());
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
        header.add(line(number, title, row(pin, review)), BorderLayout.NORTH);
        header.add(line(null, summary, row(build, reviewers, tasks)));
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
        tabs.addTab("Discussion", withBar(scroll(conversation), resolved));
        tabs.addTab("Commits", scroll(commits));
        tabs.addTab("My drafts (0)", drafts);
        tabs.addChangeListener(e -> {
            pendingDiff = null;
            showSelectedTab();
        });
        resolved.addActionListener(e -> {
            updateDiscussionCount();
            showThreads();
        });
        bindThreadLinks(conversation, null);
        empty.setHorizontalAlignment(SwingConstants.CENTER);
        empty.setForeground(MUTED);
        var body = new JPanel(new CardLayout());
        body.add(empty, "empty");
        body.add(tabs, "review");
        right.add(body);
        split.setFirstComponent(queues);
        split.setSecondComponent(right);
        split.setDividerWidth(JBUI.scale(1));
        queues.setMinimumSize(JBUI.size(325, 140));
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

    List<Pull> pulls() { return pulls; }

    boolean mine() { return queues.getSelectedIndex() == 1; }

    void authored(Map<String, Pull> rows, boolean retry) {
        if (authored == rows && !retry) {
            if (mine()) queue.repaint();
            return;
        }
        authored = rows;
        if (mine()) refreshRows(retry, versions.getSelectedItem());
    }

    void openAuthor(String key) {
        queues.setSelectedIndex(1);
        if (!search.getText().isEmpty()) search.setText("");
        if (versions.getSelectedIndex() > 0) versions.setSelectedIndex(0);
        var row = authored.get(key);
        if (row != null) {
            queue.setSelectedValue(row, true);
            tabs.setSelectedIndex(2);
        }
    }

    void display(List<Pull> pulls) { display(pulls, false); }

    void display(List<Pull> pulls, boolean retry) {
        display(pulls, retry, (p, old) -> {});
    }

    void display(List<Pull> pulls, boolean retry, BiConsumer<Pull, Pull> prepare) {
        var previous = HashMap.<String, Pull>newHashMap(this.pulls.size());
        for (var old : this.pulls) previous.put(old.key, old);
        for (var p : pulls) {
            var old = previous.get(p.key);
            if (old == p) continue;
            if (old != null && !old.me.equals(p.me)) old = null;
            if (old != null) {
                if (old.newCommits && old.filesSinceReview != null && old.filesSinceReview >= 0 && p.sameComparison(old))
                    p.filesSinceReview = old.filesSinceReview;
                p.unreadComments = old.unreadComments || p.comments > old.comments;
                p.unreadCommits = old.unreadCommits || !p.head.equals(old.head);
            }
            prepare.accept(p, old);
        }
        this.pulls = pulls;
        if (!mine()) refreshRows(retry, versions.getSelectedItem());
        if (pulls.isEmpty() && authored.isEmpty()) views.clear();
    }

    private void refreshRows(boolean retry, Object old) {
        adjusting = true;
        versions.removeAllItems();
        versions.addItem("All versions");
        (mine() ? authored.values() : pulls).stream().map(Pull::version).distinct().sorted().forEach(versions::addItem);
        versions.setSelectedItem(old);
        // An incremental check keeps the same Pull instance for every unchanged row.
        render(active == null);
        // render reselects by PR key. Its asynchronous load may recover only once.
        retrying = retry;
    }

    void render(boolean reload) {
        adjusting = true;
        String query = search.getText().strip().toLowerCase(Locale.ROOT);
        boolean mine = mine();
        int group = mine ? -1 : filter.getSelectedIndex();
        Object version = versions.getSelectedIndex() <= 0 ? null : versions.getSelectedItem();
        var rows = mine ? authored.values() : pulls;
        var visible = rows.stream().filter(p -> switch (group) {
            case 0 -> p.pinned || p.pending();
            case 2 -> p.draft;
            case 3 -> p.reviewed;
            case 4 -> p.approved;
            case 5 -> p.newCommits;
            default -> true;
        }).filter(p -> version == null || p.version().equals(version))
          .filter(p -> query.isEmpty() || (p.key + " " + p.title + " " + p.source + " " + p.target + " " + p.author)
              .toLowerCase(Locale.ROOT).contains(query))
          .sorted(mine ? java.util.Comparator.comparing(p -> !p.unreadComments) : Pull.order(order.getSelectedIndex() == 1))
          .toArray(Pull[]::new);
        // Every card has three single-line rows. Let Swing measure one at the current UI scale.
        queue.setPrototypeCellValue(visible.length == 0 ? null : visible[0]);
        queue.setListData(visible);
        count.setText(visible.length + " of " + rows.size() + (mine ? " authored" : " assigned"));
        if (active != null) {
            for (int i = 0; i < visible.length; i++) {
                if (active.key.equals(visible[i].key)) {
                    queue.setSelectedIndex(i);
                    queue.ensureIndexIsVisible(i);
                    break;
                }
            }
        }
        adjusting = false;
        if (reload || active != queue.getSelectedValue()) changeSelection();
        else if (active != null) updatePin(active);
    }

    private void updatePin(Pull p) {
        pin.setIcon(p.pinned ? AllIcons.Nodes.Favorite : AllIcons.Nodes.NotFavoriteOnHover);
        pin.setToolTipText(p.pinned ? "Unpin" : "Pin");
        pin.getAccessibleContext().setAccessibleName(pin.getToolTipText());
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
        view.resolved = resolved.isSelected();
        if (pendingOverview == null) view.scroll[0] = description.getVisibleRect().y;
        if (!pendingDiscussion) view.scroll[2] = conversation.getVisibleRect().y;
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

    private void changeSelection() {
        retrying = false;
        remember();
        active = queue.getSelectedValue();
        clear();
        view = active == null ? null : views.get(active.revision);
        if (view == null) {
            view = new View();
            if (mine()) tabs.setSelectedIndex(2);
        } else tabs.setSelectedIndex(view.tab);
        resolved.setSelected(view.resolved);
        var p = active;
        if (p != null) {
            since.setVisible(!p.authored);
            comparisonHint.setVisible(!p.authored);
            inline.setVisible(!p.authored);
            pin.setVisible(!p.authored);
            review.setVisible(!p.authored);
            drafts.add.setVisible(!p.authored);
            drafts.submit.setText(p.authored ? "Submit replies…" : "Submit review…");
            header.setVisible(true);
            empty.setText("");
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
        }
        select.accept(p);
    }

    void loadFailed(Exception error, Runnable refresh) {
        if (full != null) clear();
        if (error instanceof ReviewChanged && !retrying && refresh != null) {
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
        for (var b : List.of(pin, review, mark, copy, open, approve, needs, comment, diff, preview, inline))
            b.setEnabled(false);
        actions.setVisible(false);
        people.setVisible(false);
        people.removeAll();
        header.setVisible(false);
        tabs.setVisible(false);
        empty.setText("Select a pull request to review");
        empty.setVisible(true);
        build.setText("");
        tasks.setText("");
        reviewers.setVisible(false);
        pendingOverview = null;
        pendingDiff = null;
        pendingChecks = null;
        pendingDiscussion = false;
        discussion = null;
        inlineReaders.clear();
        conversation.setToolTipText(null);
        for (var pane : List.of(description, conversation)) {
            if (pane.getDocument().getLength() > 0) pane.setDocument(pane.getEditorKit().createDefaultDocument());
        }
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
        if (this.discussion != discussion) inlineReaders.clear();
        this.discussion = discussion;
        var p = d.pull();
        build.setText(d.build());
        build.setForeground(switch (d.build()) {
            case "Build passed" -> GREEN;
            case "Build failed" -> RED;
            default -> MUTED;
        });
        tasks.setText(openTasks(active.tasks));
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
        pendingOverview = html;
        pendingDiscussion = true;
        updateDiscussionCount();
        if (selected != null && selected.files() == initial.files() && selected.pull().sameComparison(initial.pull())) {
            // Mutable data changed while this tree was visible. Retain its live selection and checks.
            selected = initial;
            updateTabCounts(initial);
            showSelectedTab();
        } else comparison(initial, saved);
        approve.setText(p.approved ? "Unapprove" : "Approve");
        needs.setText("NEEDS_WORK".equals(p.status) ? "Clear needs work" : "Needs work");
        approve.setEnabled(p.assigned() && !p.draft);
        needs.setEnabled(p.assigned() && !p.draft);
        comment.setEnabled(p.assigned());
        mark.setEnabled(p.assigned());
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
        if (d != full && active != null && active.sameComparison(p)) {
            active.filesSinceReview = d.files().size();
            queue.repaint();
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
        if (tab == 2 && active.unreadComments && !active.authored) {
            active.unreadComments = false;
            queue.repaint();
        }
        if ((tab == 1 || tab == 3) && active.unreadCommits) {
            active.unreadCommits = false;
            queue.repaint();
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
            case 2 -> { if (pendingDiscussion) showThreads(); }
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

    private void bindThreadLinks(JEditorPane pane, Details owner) {
        pane.addHyperlinkListener(e -> {
            if (e.getEventType() == HyperlinkEvent.EventType.EXITED) {
                pane.setToolTipText(null);
                return;
            }
            if (selected == null ||
                (owner != null && owner != selected) || e.getSourceElement().getDocument() != pane.getDocument()) return;
            if (e.getDescription().startsWith("toggle/")) {
                var reaction = discussion.reactions.get(Integer.parseInt(e.getDescription(), 7, e.getDescription().length(), 10));
                if (reaction.users().isEmpty()) return;
                if (e.getEventType() == HyperlinkEvent.EventType.ENTERED)
                    pane.setToolTipText(EmojiPicker.tooltip(reaction.users(), selected.pull().me, null));
                else firePropertyChange("toggleReaction", null, reaction);
                return;
            }
            if (e.getEventType() != HyperlinkEvent.EventType.ACTIVATED) return;
            String[] link = e.getDescription().split("/");
            var thread = selected.threads().get(Integer.parseInt(link[1]));
            for (int i = 2; i < link.length; i++)
                thread = thread.getAsJsonArray("comments").get(Integer.parseInt(link[i])).getAsJsonObject();
            if ("diff".equals(link[0]) && selected.files() == null) {
                // While Changes loads, follow the latest click without restarting the request.
                boolean loading = pendingDiff != null;
                pendingDiff = thread;
                if (!loading) firePropertyChange("loadTab", -1, 1);
            } else onThread.accept(link[0], thread);
        });
    }

    void reacted(Reaction reaction, int mine) {
        var old = reaction.html();
        reaction.apply(selected.pull().me, mine);
        int root = reaction.root();
        discussion.messages[root] = discussion.messages[root].replace(old, reaction.html());
        if (!pendingDiscussion) updateReaction(conversation, reaction);
        var ref = inlineReaders.get(root);
        var reader = ref == null ? null : ref.get();
        if (reader != null) updateReaction(reader, reaction);
    }

    private static void updateReaction(JEditorPane pane, Reaction reaction) {
        var doc = (HTMLDocument) pane.getDocument();
        var link = doc.getElement("reaction-" + reaction.index());
        if (link == null) return; // Resolved threads may be hidden.
        pane.setToolTipText(null);
        try {
            int start = link.getStartOffset();
            doc.replace(start, link.getEndOffset() - start, reaction.label(), link.getAttributes());
        } catch (javax.swing.text.BadLocationException e) { throw new IllegalStateException(e); }
    }

    JComponent inlineThread(Details d, int index) {
        var pane = reader();
        pane.setText("<html><body>" + threadHtml(d.threads().get(index), index, discussion.messages[index], true, d.pull().authored) + "</body></html>");
        pane.setCaretPosition(0);
        bindThreadLinks(pane, d);
        inlineReaders.put(index, new WeakReference<>(pane));
        var scroll = new JBScrollPane(pane);
        scroll.setBorder(BorderFactory.createCompoundBorder(JBUI.Borders.empty(4, 8),
            BorderFactory.createMatteBorder(0, JBUI.scale(3), 0, 0, ACCENT)));
        pane.setSize(JBUI.scale(480), Short.MAX_VALUE);
        scroll.setPreferredSize(new Dimension(JBUI.scale(500), Math.min(JBUI.scale(200), pane.getPreferredSize().height + JBUI.scale(14))));
        return scroll;
    }

    private void updateDiscussionCount() {
        int shown = discussion.messages.length - (resolved.isSelected() ? 0 : discussion.closed);
        tabs.setTitleAt(2, "Discussion (" + shown + ")");
        resolved.setText("Show resolved (" + discussion.closed + ")");
    }

    private void showThreads() {
        if (selected == null) return;
        var body = new StringJoiner("<hr>", "<html><body>", "</body></html>");
        pendingDiscussion = false;
        for (int i = 0; i < discussion.messages.length; i++) {
            if (!resolved.isSelected() && settled(selected.threads().get(i))) continue;
            body.add(threadHtml(selected.threads().get(i), i, discussion.messages[i], false, selected.pull().authored));
        }
        int shown = discussion.messages.length - (resolved.isSelected() ? 0 : discussion.closed);
        if (shown == 0) body.add(discussion.messages.length == 0 ? "No discussion yet" : "All threads resolved");
        conversation.setToolTipText(null);
        conversation.setDocument(conversation.getEditorKit().createDefaultDocument());
        conversation.setText(body.toString());
        conversation.setCaretPosition(0);
        restoreScroll(conversation, 2);
    }

    private static final class Card extends JPanel implements ListCellRenderer<Pull> {
        final JLabel first = label(""), second = label(""), third = label("");
        final JLabel id = label(""), deadline = label(""), approvals = label("");

        Card() {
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

    static JLabel label(String value) {
        var label = new JLabel();
        label.putClientProperty("html.disable", true);
        label.setText(value);
        return label;
    }

    static JEditorPane reader() {
        var pane = new JEditorPane();
        var kit = new HTMLEditorKit();
        var style = new StyleSheet();
        style.addStyleSheet(kit.getStyleSheet());
        style.addRule("body {margin: 0} p, ul, ol, pre {margin: 3px 0 7px} " +
            "h1, h2, h3, h4 {font-size: 110%; margin: 6px 0 3px} " +
            "blockquote {margin: 4px 0 4px 16px; padding-left: 8px; border-left: 2px solid #808080} " +
            "ul, ol {margin-left: 20px} a {color: #" + String.format("%06x", ACCENT.getRGB() & 0xffffff) + "}");
        kit.setStyleSheet(style);
        pane.setEditorKit(kit);
        pane.setEditable(false);
        pane.setFont(UIManager.getFont("Label.font"));
        pane.setBorder(JBUI.Borders.empty(6, 12));
        pane.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true);
        return pane;
    }

    private static JPanel withBar(Component center, Component actions) {
        var panel = new JPanel(new BorderLayout());
        panel.add(center);
        panel.add(actions, BorderLayout.SOUTH);
        return panel;
    }

    private static JPanel row(Component... items) {
        var row = new JPanel(new FlowLayout(FlowLayout.LEADING, JBUI.scale(6), JBUI.scale(2)));
        for (var item : items) row.add(item);
        return row;
    }

    private static JPanel line(Component left, Component center, Component right) {
        var panel = new JPanel(new BorderLayout(JBUI.scale(6), 0));
        panel.setBorder(JBUI.Borders.empty(3, 9));
        if (left != null) panel.add(left, BorderLayout.WEST);
        panel.add(center);
        panel.add(right, BorderLayout.EAST);
        return panel;
    }

    private static JScrollPane scroll(Component component) {
        var pane = new JBScrollPane(component);
        pane.setBorder(null);
        return pane;
    }
}
