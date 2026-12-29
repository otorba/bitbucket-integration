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

    // Stands in for Rider's row expansion, which is on unless a list turns it off.
    static final class RowExpansion implements com.intellij.ui.ExpandableItemsHandler<Integer> {
        private boolean enabled = true;
        @Override public void setEnabled(boolean value) { enabled = value; }
        @Override public boolean isEnabled() { return enabled; }
        @Override public java.util.Collection<Integer> getExpandedItems() { return java.util.List.of(); }
    }

    // Lists created here get a row expansion as in Rider, where an application service installs it.
    static <T> T withRowExpansion(java.util.function.Supplier<T> create) {
        var factory = new com.intellij.ui.ExpandableItemsHandlerFactory() {
            @Override protected com.intellij.ui.ExpandableItemsHandler<?> doInstall(javax.swing.JComponent component) {
                return new RowExpansion();
            }
        };
        var application = (com.intellij.openapi.application.Application) java.lang.reflect.Proxy.newProxyInstance(
            SwingFixture.class.getClassLoader(), new Class<?>[]{com.intellij.openapi.application.Application.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getService" -> args[0] == com.intellij.ui.ExpandableItemsHandlerFactory.class ? factory : null;
                case "isUnitTestMode", "isHeadlessEnvironment", "isDispatchThread" -> true;
                case "getDefaultModalityState", "getCurrentModalityState" -> com.intellij.openapi.application.ModalityState.nonModal();
                default -> method.getReturnType() == boolean.class ? (Object) false : null;
            });
        var previous = com.intellij.openapi.application.ApplicationManager.getApplication();
        com.intellij.openapi.application.ApplicationManager.setApplication(application);
        com.intellij.diagnostic.LoadingState.setCurrentState(com.intellij.diagnostic.LoadingState.COMPONENTS_REGISTERED);
        try {
            return create.get();
        } finally {
            com.intellij.diagnostic.LoadingState.setCurrentState(com.intellij.diagnostic.LoadingState.values()[0]);
            com.intellij.openapi.application.ApplicationManager.setApplication(previous);
        }
    }
}
