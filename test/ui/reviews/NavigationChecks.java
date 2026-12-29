package reviews;

import com.google.gson.*;
import java.util.*;

final class NavigationChecks {
    static void run() throws Exception {
        var d = Loopback.details();
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var review = new AssignedReview();
            review.changes(d);
            commentNavigation(review.panel.files, d, review.clicks);
        });
    }

    private static final class DiffBody extends javax.swing.JPanel {
        void checkRiderShortcuts() {
            // Rider can intercept a key before Swing sees it, even if its keymap XML omits it.
            try {
                var xml = javax.xml.parsers.DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder();
                for (var module : List.of("RiderNuGet", "RiderUnitTesting")) {
                    try (var source = ReviewsWindow.class.getResourceAsStream("/META-INF/" + module + ".xml")) {
                        var shortcuts = xml.parse(source).getElementsByTagName("keyboard-shortcut");
                        assert shortcuts.getLength() > 0 : module;
                        for (int i = 0; i < shortcuts.getLength(); i++) {
                            var shortcut = (org.w3c.dom.Element) shortcuts.item(i);
                            var key = javax.swing.KeyStroke.getKeyStroke(shortcut.getAttribute("first-keystroke"));
                            assert key == null || getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(key) == null
                                : module + " intercepts " + key;
                        }
                    }
                }
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }

        boolean press(String shortcut) {
            var key = javax.swing.KeyStroke.getKeyStroke(shortcut);
            var event = new java.awt.event.KeyEvent(this, java.awt.event.KeyEvent.KEY_PRESSED, 0,
                key.getModifiers(), key.getKeyCode(), java.awt.event.KeyEvent.CHAR_UNDEFINED);
            return processKeyBinding(key, event, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, true);
        }
    }

    private static void commentNavigation(ChangedFiles tree, Bitbucket.Details d, List<String> clicks) {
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
        Pull.object(threads.get(4), "anchor").addProperty("orphaned", true);
        Pull.object(threads.get(6), "anchor").addProperty("path", "elsewhere.md");
        Pull.object(threads.get(9), "anchor").addProperty("path", moved.oldPath());
        var stale = threads.get(3).deepCopy();
        stale.addProperty("id", 10);
        Pull.object(stale, "anchor").addProperty("diffType", "RANGE");
        Pull.object(stale, "anchor").addProperty("fromHash", "previous");
        Pull.object(stale, "anchor").addProperty("toHash", "other");
        threads.add(stale);
        var jumps = new ArrayList<Integer>();
        var nav = new CommentNavigation(tree, threads, (file, thread) -> {
            assert file == tree.fileForAnchor(Pull.object(thread, "anchor"));
            jumps.add(Pull.number(thread, "id"));
        });
        nav.opened(added, null);
        nav.next.doClick(0);
        assert jumps.equals(List.of(3)) : "Next should open the file comment first, got " + jumps;
        nav.next.doClick(0);
        assert jumps.size() == 1 : "Repeated click restarted the pending file request";
        nav.cancelled();
        nav.next.doClick(0);
        assert jumps.equals(List.of(3, 3)) : "A failed load should retry the same thread";
        for (int id : new int[]{5, 8, 7, 9, 3}) {
            var current = threads.get(jumps.getLast());
            nav.opened(tree.fileForAnchor(Pull.object(current, "anchor")), current);
            nav.next.doClick(0);
            assert jumps.getLast() == id : jumps;
        }
        for (int id : new int[]{9, 7, 8, 5, 3}) {
            var current = threads.get(jumps.getLast());
            nav.opened(tree.fileForAnchor(Pull.object(current, "anchor")), current);
            nav.previous.doClick(0);
            assert jumps.getLast() == id : jumps;
        }
        nav.opened(added, threads.get(0));
        nav.previous.doClick(0);
        assert jumps.getLast() == 8 : jumps;
        var empty = new CommentNavigation(tree, threads.subList(0, 3), (file, thread) -> { throw new AssertionError(); });
        empty.opened(added, null);
        assert !empty.next.isEnabled() && !empty.previous.isEnabled();
        var single = new CommentNavigation(tree, List.of(threads.get(9)), (file, thread) -> {
            assert file == moved && thread == threads.get(9);
            jumps.add(9);
        });
        single.opened(added, null);
        single.previous.doClick(0);
        assert jumps.getLast() == 9;

        var body = new DiffBody();
        nav.bindShortcuts(body, tree.next);
        body.checkRiderShortcuts();
        boolean mac = com.intellij.openapi.util.SystemInfo.isMac;
        String next = mac ? "ctrl alt meta DOWN" : "ctrl alt shift 4";
        String previous = mac ? "ctrl alt meta UP" : "ctrl alt shift 3";
        String nextFile = mac ? "ctrl alt meta RIGHT" : "ctrl alt shift 5";
        assert nav.next.getToolTipText().contains(mac ? "↓" : "4");
        assert nav.previous.getToolTipText().contains(mac ? "↑" : "3");
        assert tree.next.getToolTipText().contains(mac ? "→" : "5");
        nav.opened(moved, threads.get(9));
        jumps.clear();
        body.press(next);
        assert jumps.equals(List.of(3)) : "Next shortcut failed to cross files: " + jumps;
        body.press(next);
        assert jumps.size() == 1 : "Shortcut restarted a pending load";
        nav.opened(added, threads.get(3));
        body.press(previous);
        assert jumps.equals(List.of(3, 9)) : "Previous shortcut failed to wrap: " + jumps;
        tree.setReviewed(added, true);
        body.press(nextFile);
        assert clicks.equals(List.of(d.files().getLast().path())) : "File shortcut failed to skip reviewed files: " + clicks;
        clicks.clear();
        assert !tree.reviewed(moved) && !tree.reviewed(tree.selectedFile());
        tree.setReviewed(moved, true);
        body.press(nextFile);
        assert clicks.isEmpty() : "Disabled file button still fired";
        var noThreads = new DiffBody();
        empty.bindShortcuts(noThreads, tree.next);
        noThreads.press(next);
        noThreads.press(previous);
        assert !body.press("N") && !body.press("shift F7") && !new DiffBody().press(next);
    }
}
