package reviews;

import javax.swing.event.HyperlinkEvent;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLDocument;

final class SwingFixture {
    static HyperlinkEvent link(javax.swing.JEditorPane pane, String href) {
        var doc = (HTMLDocument) pane.getDocument();
        for (var link = doc.getIterator(HTML.Tag.A); link.isValid(); link.next()) {
            if (href.equals(link.getAttributes().getAttribute(HTML.Attribute.HREF)))
                return new HyperlinkEvent(pane, HyperlinkEvent.EventType.ACTIVATED, null, href,
                    doc.getCharacterElement(link.getStartOffset()));
        }
        throw new AssertionError("Missing discussion link " + href);
    }

    static String hover(javax.swing.JEditorPane pane, String href) {
        pane.setSize(520, 800);
        var element = link(pane, href).getSourceElement();
        try {
            var box = pane.modelToView2D(element.getStartOffset());
            var move = new java.awt.event.MouseEvent(pane, java.awt.event.MouseEvent.MOUSE_MOVED,
                System.currentTimeMillis(), 0, (int) box.getX() + 2, (int) box.getCenterY(), 0, false);
            pane.dispatchEvent(move);
            return pane.getToolTipText(move);
        } catch (javax.swing.text.BadLocationException e) { throw new AssertionError(e); }
    }

    static void layout(java.awt.Container view) {
        view.doLayout();
        for (var c : view.getComponents()) if (c instanceof java.awt.Container child) layout(child);
    }
}
