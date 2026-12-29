package reviews;

import com.google.gson.JsonObject;
import com.intellij.diff.*;
import com.intellij.diff.requests.DiffRequest;
import com.intellij.diff.tools.fragmented.UnifiedDiffViewer;
import com.intellij.diff.tools.simple.SimpleDiffViewer;
import com.intellij.diff.tools.util.DiffDataKeys;
import com.intellij.diff.tools.util.base.DiffViewerBase;
import com.intellij.diff.tools.util.base.DiffViewerListener;
import com.intellij.diff.util.*;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.editor.event.*;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.editor.impl.EditorEmbeddedComponentManager;
import com.intellij.openapi.editor.markup.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.util.*;
import org.jetbrains.annotations.NotNull;
import javax.swing.*;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.*;
import reviews.ReviewChanges.Change;
import static reviews.Pull.*;

public final class ReviewDiff extends DiffExtension {
    private static final Key<Consumer<DiffViewerBase>> INSTALL = Key.create("reviews.diff.install");

    @Override public void onViewerCreated(@NotNull FrameDiffTool.DiffViewer viewer, @NotNull DiffContext context,
                                           @NotNull DiffRequest request) {
        var install = request.getUserData(INSTALL);
        if (install != null && viewer instanceof DiffViewerBase base) install.accept(base);
    }

    static Predicate<JsonObject> attach(DiffRequest request, Change file, Presentation.Discussion discussion,
                                       boolean resolved, IntFunction<JComponent> render, BiConsumer<Integer, String> compose) {
        // Distinct threads can have identical anchors. Only retain inlays for the current rendering.
        var inlays = new IdentityHashMap<JsonObject, Inlay<?>>(4);
        request.putUserData(DiffUserDataKeys.FORCE_READ_ONLY, true);
        if (compose != null) request.putUserData(DiffUserDataKeys.CONTEXT_ACTIONS, List.of(new DumbAwareAction("Comment on line…") {
            @Override public void actionPerformed(@NotNull AnActionEvent event) {
                var viewer = event.getData(DiffDataKeys.DIFF_VIEWER);
                var editor = event.getData(DiffDataKeys.CURRENT_EDITOR);
                if (editor == null) editor = event.getData(CommonDataKeys.EDITOR);
                if (editor == null || !(viewer instanceof DiffViewerBase base) ||
                    !comment(base, editor, editor.getCaretModel().getLogicalPosition().line, compose)) {
                    compose.accept(0, "");
                }
            }
        }));
        request.putUserData(INSTALL, viewer -> viewer.addListener(new DiffViewerListener() {
            private Disposable decorations;

            @Override protected void onBeforeRediff() { clear(); }
            @Override protected void onDispose() { clear(); }

            private void clear() {
                inlays.clear();
                if (decorations != null) Disposer.dispose(decorations);
                decorations = null;
            }

            @Override protected void onAfterRediff() {
                clear();
                decorations = Disposer.newDisposable();
                if (viewer instanceof SimpleDiffViewer split) {
                    if (compose != null && !file.type().equals("ADD")) gutter(split, split.getEditor1(), compose, decorations);
                    if (compose != null && !file.type().equals("DELETE")) gutter(split, split.getEditor2(), compose, decorations);
                } else if (viewer instanceof UnifiedDiffViewer unified && unified.isContentGood()) {
                    if (compose != null) gutter(unified, unified.getEditor(), compose, decorations);
                } else return;
                discussion.forFile(file, resolved, (anchor, i) -> {
                    Side side = side(file, anchor);
                    int line = editorLine(anchor);
                    EditorEx editor;
                    if (viewer instanceof SimpleDiffViewer split) editor = split.getEditor(side);
                    else {
                        var unified = (UnifiedDiffViewer) viewer;
                        editor = unified.getEditor();
                        line = unified.transferLineToOnesideStrict(side, line);
                    }
                    var doc = editor.getDocument();
                    if (line < 0 || line >= doc.getLineCount()) return;
                    var properties = new EditorEmbeddedComponentManager.Properties(
                        EditorEmbeddedComponentManager.ResizePolicy.none(), null, true, false, true, true,
                        discussion.messages.length - i, doc.getLineEndOffset(line));
                    var inlay = EditorEmbeddedComponentManager.getInstance().addComponent(editor, render.apply(i), properties);
                    if (inlay != null) {
                        inlays.put(anchor, inlay);
                        Disposer.register(decorations, inlay);
                    }
                });
            }
        }));
        return anchor -> {
            var inlay = inlays.get(anchor);
            if (inlay == null || !inlay.isValid()) return false;
            var editor = inlay.getEditor();
            editor.getCaretModel().moveToOffset(inlay.getOffset());
            var scrolling = editor.getScrollingModel();
            var bounds = inlay.getBounds();
            if (bounds == null) scrolling.scrollToCaret(ScrollType.CENTER);
            else {
                int padding = Math.max(0, (scrolling.getVisibleArea().height - bounds.height) / 2);
                scrolling.scrollVertically(Math.max(0, bounds.y - padding));
            }
            return true;
        };
    }

    static int editorLine(JsonObject anchor) { return Math.max(0, number(anchor, "line") - 1); }

    static Side side(Change file, JsonObject anchor) {
        return "FROM".equals(str(anchor, "fileType")) || "REMOVED".equals(str(anchor, "lineType")) ||
            "DELETE".equals(file.type()) ? Side.LEFT : Side.RIGHT;
    }

    static boolean matches(Change file, JsonObject anchor) {
        if ("true".equals(str(anchor, "orphaned"))) return false;
        if ("RANGE".equals(str(anchor, "diffType"))) {
            if (file.since().isEmpty() || !file.since().equals(str(anchor, "fromHash")) ||
                !file.until().equals(str(anchor, "toHash"))) return false;
        } else if (!file.since().isEmpty() && side(file, anchor) == Side.LEFT) return false;
        String path = str(anchor, "path");
        return path.equals(file.path()) || side(file, anchor) == Side.LEFT && path.equals(file.oldPath());
    }

    // Rider uses zero-based display lines. Bitbucket context is anchored to the new file.
    private static boolean comment(DiffViewerBase viewer, Editor editor, int line, BiConsumer<Integer, String> compose) {
        if (viewer instanceof UnifiedDiffViewer unified) {
            if (!unified.isContentGood()) return false;
            int left = unified.transferLineFromOnesideStrict(Side.LEFT, line);
            int right = unified.transferLineFromOnesideStrict(Side.RIGHT, line);
            return sourceLine(left, right, compose);
        }
        if (viewer instanceof SimpleDiffViewer split && split.getDiffChanges() != null) {
            Side side = editor == split.getEditor1() ? Side.LEFT : Side.RIGHT;
            for (var change : split.getDiffChanges()) {
                if (change.getStartLine(side) > line) break;
                if (change.getEndLine(side) > line)
                    return sourceLine(side.select(line, -1), side.select(-1, line), compose);
            }
            int right = side == Side.LEFT ? split.transferPosition(side, new LineCol(line, 0)).line : line;
            return sourceLine(line, right, compose);
        }
        return false;
    }

    static boolean sourceLine(int left, int right, BiConsumer<Integer, String> compose) {
        if (right >= 0) compose.accept(right + 1, left < 0 ? "ADDED" : "CONTEXT");
        else if (left >= 0) compose.accept(left + 1, "REMOVED");
        else return false;
        return true;
    }

    private static void gutter(DiffViewerBase viewer, EditorEx editor, BiConsumer<Integer, String> compose,
                               Disposable parent) {
        class Marker implements EditorMouseMotionListener, CaretListener, Disposable {
            private RangeHighlighter highlighter;
            private int current = -1;

            void show(int line) {
                var doc = editor.getDocument();
                if (line == current) return;
                dispose();
                if (line < 0 || line >= doc.getLineCount() || doc.getLineStartOffset(line) == doc.getTextLength()) return;
                current = line;
                highlighter = editor.getMarkupModel().addLineHighlighter(line, HighlighterLayer.ADDITIONAL_SYNTAX, null);
                highlighter.setGutterIconRenderer(new AddComment(() -> comment(viewer, editor, line, compose)));
            }

            @Override public void mouseMoved(@NotNull EditorMouseEvent e) {
                if (e.getArea() == EditorMouseEventArea.LINE_NUMBERS_AREA || e.getArea() == EditorMouseEventArea.LINE_MARKERS_AREA) {
                    if (e.getInlay() == null && e.getCollapsedFoldRegion() == null) show(e.getLogicalPosition().line);
                }
            }

            @Override public void caretPositionChanged(@NotNull CaretEvent e) { show(e.getNewPosition().line); }

            @Override public void dispose() {
                if (highlighter != null) highlighter.dispose();
                highlighter = null;
                current = -1;
            }
        }
        var marker = new Marker();
        Disposer.register(parent, marker);
        editor.addEditorMouseMotionListener(marker, parent);
        editor.getCaretModel().addCaretListener(marker, parent);
        marker.show(editor.getCaretModel().getLogicalPosition().line);
    }

    private static final class AddComment extends GutterIconRenderer implements DumbAware {
        private final Runnable open;
        AddComment(Runnable open) { this.open = open; }
        @Override public @NotNull Icon getIcon() { return AllIcons.General.Add; }
        @Override public String getTooltipText() { return "Comment on this line"; }
        @Override public boolean isNavigateAction() { return true; }
        @Override public boolean equals(Object other) { return this == other; }
        @Override public int hashCode() { return System.identityHashCode(this); }
        @Override public AnAction getClickAction() {
            return new DumbAwareAction(getTooltipText()) {
                @Override public void actionPerformed(@NotNull AnActionEvent event) { open.run(); }
            };
        }
    }
}
