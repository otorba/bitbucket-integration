package reviews;

import com.google.gson.*;
import java.util.*;
import reviews.bitbucket.Bitbucket;
import reviews.diff.ChangedFiles;
import reviews.diff.CommentNavigation;
import reviews.model.Change;
import reviews.model.Details;
import reviews.model.Json;

final class NavigationChecks {
    private static final boolean MAC = com.intellij.openapi.util.SystemInfo.isMac;
    private static final String NEXT = MAC ? "ctrl alt meta DOWN" : "ctrl alt shift 4";
    private static final String PREVIOUS = MAC ? "ctrl alt meta UP" : "ctrl alt shift 3";
    private static final String NEXT_FILE = MAC ? "ctrl alt meta RIGHT" : "ctrl alt shift 5";

    static void run() throws Exception {
        var d = Loopback.details();
        var shortcuts = riderShortcuts();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            whenOpeningFile_nextStartsWithFileComment(d);
            whenJumpIsPending_ignoresRepeatedClick(d);
            whenPendingJumpIsCancelled_retriesSameThread(d);
            whenCyclingUnresolvedComments_followsFileLineAndThreadOrder(d);
            whenStartingOnResolvedThread_previousFindsNearestUnresolved(d);
            whenNoUnresolvedAnchorsRemain_disablesNavigation(d);
            whenOnlyOneThreadRemains_previousCrossesToRenamedFile(d);
            whenBindingShortcuts_avoidsRiderModuleKeys(d, shortcuts);
            whenBindingShortcuts_displaysPlatformKeys(d);
            whenNextShortcutAtEnd_wrapsAcrossFiles(d);
            whenShortcutIsPending_ignoresRepeatedKey(d);
            whenPreviousShortcutAtStart_wrapsAcrossFiles(d);
            whenNextFileShortcut_skipsReviewedWithoutMarkingCurrent(d);
            whenNoOtherFileRemains_ignoresFileShortcut(d);
            whenNavigationDisabled_shortcutsDoNotJump(d);
            whenKeyIsUnbound_leavesEventUnhandled(d);
        });
    }

    private static final class DiffBody extends javax.swing.JPanel {
        boolean press(String shortcut) {
            var key = javax.swing.KeyStroke.getKeyStroke(shortcut);
            var event = new java.awt.event.KeyEvent(this, java.awt.event.KeyEvent.KEY_PRESSED, 0,
                key.getModifiers(), key.getKeyCode(), java.awt.event.KeyEvent.CHAR_UNDEFINED);
            return processKeyBinding(key, event, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, true);
        }
    }

    // Rider can intercept a key before Swing sees it, even if its keymap XML omits it.
    private static Map<String, List<javax.swing.KeyStroke>> riderShortcuts() throws Exception {
        var keys = new LinkedHashMap<String, List<javax.swing.KeyStroke>>();
        var xml = javax.xml.parsers.DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder();
        for (var module : List.of("RiderNuGet", "RiderUnitTesting")) {
            try (var source = ReviewsWindow.class.getResourceAsStream("/META-INF/" + module + ".xml")) {
                var shortcuts = xml.parse(source).getElementsByTagName("keyboard-shortcut");
                var strokes = new ArrayList<javax.swing.KeyStroke>();
                for (int i = 0; i < shortcuts.getLength(); i++) {
                    var shortcut = (org.w3c.dom.Element) shortcuts.item(i);
                    var key = javax.swing.KeyStroke.getKeyStroke(shortcut.getAttribute("first-keystroke"));
                    if (key != null) strokes.add(key);
                }
                keys.put(module, strokes);
            }
        }
        return keys;
    }

    private static List<JsonObject> threads(Details d) {
        var moved = d.files().getFirst();
        var added = d.files().get(1);
        var threads = new ArrayList<JsonObject>();
        for (int i = 0; i < 10; i++) {
            var file = switch (i) {
                case 0, 3, 5, 6, 7, 8 -> added;
                default -> moved;
            };
            int line = switch (i) { case 3 -> 0; case 5, 8 -> 2; default -> 10; };
            var thread = Bitbucket.commentBody("Comment", false, null, file, line, file == added ? "ADDED" : "REMOVED");
            thread.addProperty("id", i);
            threads.add(thread);
        }
        threads.get(0).addProperty("threadResolved", true);
        threads.get(1).addProperty("state", "RESOLVED");
        threads.get(2).remove("anchor");
        Json.object(threads.get(4), "anchor").addProperty("orphaned", true);
        Json.object(threads.get(6), "anchor").addProperty("path", "elsewhere.md");
        Json.object(threads.get(9), "anchor").addProperty("path", moved.oldPath());
        var stale = threads.get(3).deepCopy();
        stale.addProperty("id", 10);
        Json.object(stale, "anchor").addProperty("diffType", "RANGE");
        Json.object(stale, "anchor").addProperty("fromHash", "previous");
        Json.object(stale, "anchor").addProperty("toHash", "other");
        threads.add(stale);
        return threads;
    }

    private static final class Diff {
        final AssignedReview review = new AssignedReview();
        final ChangedFiles tree = review.panel.files;
        final List<JsonObject> threads;
        final List<Integer> jumps = new ArrayList<>();
        final List<Change> targets = new ArrayList<>();
        final CommentNavigation nav;
        final DiffBody body = new DiffBody();

        Diff(Details d) {
            review.changes(d);
            threads = threads(d);
            nav = new CommentNavigation(tree, threads, (file, thread) -> {
                targets.add(file);
                jumps.add(Json.number(thread, "id"));
            });
        }

        void open(int index) {
            var current = threads.get(index);
            nav.opened(tree.fileForAnchor(Json.object(current, "anchor")), current);
        }

        void bind() {
            nav.bindShortcuts(body, tree.next);
        }
    }

    private static void whenOpeningFile_nextStartsWithFileComment(Details d) {
        // Arrange
        var diff = new Diff(d);
        diff.nav.opened(d.files().get(1), null);

        // Act
        diff.nav.next.doClick(0);

        // Assert
        assert diff.jumps.equals(List.of(3)) : diff.jumps;
        assert diff.targets.equals(List.of(d.files().get(1)));
    }

    private static void whenJumpIsPending_ignoresRepeatedClick(Details d) {
        // Arrange
        var diff = new Diff(d);
        diff.nav.opened(d.files().get(1), null);
        diff.nav.next.doClick(0);

        // Act
        diff.nav.next.doClick(0);

        // Assert
        assert diff.jumps.equals(List.of(3)) : diff.jumps;
    }

    private static void whenPendingJumpIsCancelled_retriesSameThread(Details d) {
        // Arrange
        var diff = new Diff(d);
        diff.nav.opened(d.files().get(1), null);
        diff.nav.next.doClick(0);
        diff.nav.next.doClick(0);
        diff.nav.cancelled();

        // Act
        diff.nav.next.doClick(0);

        // Assert
        assert diff.jumps.equals(List.of(3, 3)) : diff.jumps;
    }

    private static void whenCyclingUnresolvedComments_followsFileLineAndThreadOrder(Details d) {
        record Case(boolean forward, List<Integer> expected) {}
        for (var row : List.of(new Case(true, List.of(5, 8, 7, 9, 3)), new Case(false, List.of(9, 7, 8, 5, 3)))) {
            // Arrange
            var diff = new Diff(d);
            diff.open(3);
            var button = row.forward ? diff.nav.next : diff.nav.previous;

            // Act
            for (int step = 0; step < row.expected.size(); step++) {
                button.doClick(0);
                diff.open(diff.jumps.getLast());
            }

            // Assert
            assert diff.jumps.equals(row.expected) : row + " got " + diff.jumps;
            for (int i = 0; i < row.expected.size(); i++) {
                var thread = diff.threads.get(row.expected.get(i));
                assert diff.targets.get(i) == diff.tree.fileForAnchor(Json.object(thread, "anchor")) : row;
            }
        }
    }

    private static void whenStartingOnResolvedThread_previousFindsNearestUnresolved(Details d) {
        // Arrange
        var diff = new Diff(d);
        diff.open(0);

        // Act
        diff.nav.previous.doClick(0);

        // Assert
        assert diff.jumps.equals(List.of(8)) : diff.jumps;
    }

    private static void whenNoUnresolvedAnchorsRemain_disablesNavigation(Details d) {
        // Arrange
        var diff = new Diff(d);
        var empty = new CommentNavigation(diff.tree, diff.threads.subList(0, 3), (file, thread) -> diff.jumps.add(1));

        // Act
        empty.opened(d.files().get(1), null);

        // Assert
        assert !empty.next.isEnabled() && !empty.previous.isEnabled();
    }

    private static void whenOnlyOneThreadRemains_previousCrossesToRenamedFile(Details d) {
        // Arrange
        var diff = new Diff(d);
        var opened = new ArrayList<JsonObject>();
        var single = new CommentNavigation(diff.tree, List.of(diff.threads.get(9)), (file, thread) -> {
            diff.targets.add(file);
            opened.add(thread);
        });
        single.opened(d.files().get(1), null);

        // Act
        single.previous.doClick(0);

        // Assert
        assert diff.targets.equals(List.of(d.files().getFirst()));
        assert opened.size() == 1 && opened.getFirst() == diff.threads.get(9);
    }

    private static void whenBindingShortcuts_avoidsRiderModuleKeys(Details d, Map<String, List<javax.swing.KeyStroke>> shortcuts) {
        // Arrange
        var diff = new Diff(d);

        // Act
        diff.bind();

        // Assert
        var bindings = diff.body.getInputMap(javax.swing.JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        for (var module : shortcuts.entrySet()) {
            assert !module.getValue().isEmpty() : module.getKey();
            for (var key : module.getValue())
                assert bindings.get(key) == null : module.getKey() + " intercepts " + key;
        }
    }

    private static void whenBindingShortcuts_displaysPlatformKeys(Details d) {
        // Arrange
        var diff = new Diff(d);

        // Act
        diff.bind();

        // Assert
        assert diff.nav.next.getToolTipText().contains(MAC ? "↓" : "4");
        assert diff.nav.previous.getToolTipText().contains(MAC ? "↑" : "3");
        assert diff.tree.next.getToolTipText().contains(MAC ? "→" : "5");
    }

    private static void whenNextShortcutAtEnd_wrapsAcrossFiles(Details d) {
        // Arrange
        var diff = new Diff(d);
        diff.bind();
        diff.open(9);

        // Act
        diff.body.press(NEXT);

        // Assert
        assert diff.jumps.equals(List.of(3)) : diff.jumps;
        assert diff.targets.equals(List.of(d.files().get(1)));
    }

    private static void whenShortcutIsPending_ignoresRepeatedKey(Details d) {
        // Arrange
        var diff = new Diff(d);
        diff.bind();
        diff.open(9);
        diff.body.press(NEXT);

        // Act
        diff.body.press(NEXT);

        // Assert
        assert diff.jumps.equals(List.of(3)) : diff.jumps;
    }

    private static void whenPreviousShortcutAtStart_wrapsAcrossFiles(Details d) {
        // Arrange
        var diff = new Diff(d);
        diff.bind();
        diff.open(9);
        diff.body.press(NEXT);
        diff.open(3);

        // Act
        diff.body.press(PREVIOUS);

        // Assert
        assert diff.jumps.equals(List.of(3, 9)) : diff.jumps;
        assert diff.targets.getLast() == d.files().getFirst();
    }

    private static void whenNextFileShortcut_skipsReviewedWithoutMarkingCurrent(Details d) {
        // Arrange
        var diff = new Diff(d);
        diff.bind();
        diff.open(9);
        diff.tree.setReviewed(d.files().get(1), true);

        // Act
        diff.body.press(NEXT_FILE);

        // Assert
        assert diff.review.clicks.equals(List.of(d.files().getLast().path())) : diff.review.clicks;
        assert !diff.tree.reviewed(d.files().getFirst()) && !diff.tree.reviewed(diff.tree.selectedFile());
    }

    private static void whenNoOtherFileRemains_ignoresFileShortcut(Details d) {
        // Arrange
        var diff = new Diff(d);
        diff.bind();
        diff.open(9);
        diff.tree.setReviewed(d.files().get(1), true);
        diff.body.press(NEXT_FILE);
        diff.review.clicks.clear();
        diff.tree.setReviewed(d.files().getFirst(), true);

        // Act
        diff.body.press(NEXT_FILE);

        // Assert
        assert diff.review.clicks.isEmpty() : "Disabled file button still fired";
    }

    private static void whenNavigationDisabled_shortcutsDoNotJump(Details d) {
        for (String key : List.of(NEXT, PREVIOUS)) {
            // Arrange
            var diff = new Diff(d);
            var empty = new CommentNavigation(diff.tree, diff.threads.subList(0, 3), (file, thread) -> diff.jumps.add(1));
            empty.opened(d.files().get(1), null);
            empty.bindShortcuts(diff.body, diff.tree.next);

            // Act
            diff.body.press(key);

            // Assert
            assert diff.jumps.isEmpty() : key;
        }
    }

    private static void whenKeyIsUnbound_leavesEventUnhandled(Details d) {
        record Case(boolean bound, String key) {}
        for (var row : List.of(new Case(true, "N"), new Case(true, "shift F7"), new Case(false, NEXT))) {
            // Arrange
            var diff = new Diff(d);
            if (row.bound) diff.bind();

            // Act
            boolean handled = diff.body.press(row.key);

            // Assert
            assert !handled : row;
        }
    }
}
