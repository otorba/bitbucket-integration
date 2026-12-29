package reviews.ui;

import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import javax.swing.text.html.*;
import java.awt.*;

// Colors and plain controls shared by the tool window, diff and discussion.
public final class Controls {
    public static final Color GREEN = new JBColor(0x20733D, 0x89C990), RED = new JBColor(0xAD302D, 0xFF998B);
    public static final Color AMBER = new JBColor(0x8B5700, 0xEAC07D);
    public static final Color MUTED = JBColor.namedColor("Label.infoForeground", new JBColor(0x646A73, 0xADB3BD));
    public static final Color ACCENT = new JBColor(0x255FCC, 0x88B4FF);

    public static JLabel label(String value) {
        var label = new JLabel();
        label.putClientProperty("html.disable", true);
        label.setText(value);
        return label;
    }

    public static JEditorPane reader() {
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

    public static JPanel row(Component... items) {
        var row = new JPanel(new FlowLayout(FlowLayout.LEADING, JBUI.scale(6), JBUI.scale(2)));
        for (var item : items) row.add(item);
        return row;
    }

    public static JPanel line(Component left, Component center, Component right) {
        var panel = new JPanel(new BorderLayout(JBUI.scale(6), 0));
        panel.setBorder(JBUI.Borders.empty(3, 9));
        if (left != null) panel.add(left, BorderLayout.WEST);
        panel.add(center);
        panel.add(right, BorderLayout.EAST);
        return panel;
    }

    public static JScrollPane scroll(Component component) {
        var pane = new JBScrollPane(component);
        pane.setBorder(null);
        return pane;
    }
}
