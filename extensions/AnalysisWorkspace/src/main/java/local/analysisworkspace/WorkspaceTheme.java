// 用途：为独立工作区提供默认明亮主题、深色选项和随主题更新的操作图标。
package local.analysisworkspace;

import java.awt.*;
import javax.swing.*;

import generic.theme.GTheme;
import generic.theme.GColor;
import generic.theme.LafType;
import generic.theme.ThemeManager;
import ghidra.framework.preferences.Preferences;

final class WorkspaceTheme {
    static final String PREFERENCE = "AnalysisWorkspace.Theme";
    static final Color HEADER = new GColor("color.bg.header.inactive");
    static final Color ACCENT = new GColor("color.fg.messages.normal");
    static final Color TEXT = new GColor("color.fg");
    private static final Color DISABLED = new GColor("color.fg.disabled");

    enum Mode {
        LIGHT("Light"), DARK("Dark");
        final String label;
        Mode(String label) { this.label = label; }
    }

    static Mode preferredMode() {
        try { return Mode.valueOf(Preferences.getProperty(PREFERENCE, "LIGHT")); }
        catch (IllegalArgumentException error) { return Mode.LIGHT; }
    }

    static void install() {
        apply(preferredMode());
    }

    static void select(Mode mode) {
        apply(mode);
        Preferences.setProperty(PREFERENCE, mode.name());
        Preferences.store();
    }

    private static void apply(Mode mode) {
        boolean dark = mode == Mode.DARK;
        Color background = new Color(dark ? 0x2b2d30 : 0xffffff);
        Color foreground = new Color(dark ? 0xdfe1e5 : 0x25272b);
        GTheme theme = new GTheme("Analysis Workspace " + mode.label, dark ? LafType.FLAT_DARK : LafType.FLAT_LIGHT);
        theme.setColor("color.bg", background);
        theme.setColor("color.fg", foreground);
        theme.setColor("color.bg.view", new Color(dark ? 0x1e1f22 : 0xffffff));
        theme.setColor("color.bg.selected", new Color(dark ? 0x29466e : 0xcddfff));
        theme.setColor("color.fg.selected", dark ? Color.WHITE : foreground);
        theme.setColor("color.fg.disabled", new Color(dark ? 0x73767d : 0x81858d));
        theme.setColor("color.fg.messages.normal", new Color(dark ? 0x6c9fff : 0x245ac2));
        theme.setColor("color.bg.header.inactive", new Color(dark ? 0x2b2d30 : 0xedf0f3));
        theme.setColor("color.bg.header.active", new Color(dark ? 0x263855 : 0xdbe7fb));
        theme.setColor("color.fg.header.inactive", foreground);
        theme.setColor("color.fg.header.active", dark ? Color.WHITE : foreground);
        theme.setFont("font.default", new Font(Font.DIALOG, Font.PLAIN, 13));
        theme.setFont("font.monospaced", new Font(Font.MONOSPACED, Font.PLAIN, 14));
        theme.setFont("font.decompiler", new Font(Font.MONOSPACED, Font.PLAIN, 14));
        ThemeManager.getInstance().setTheme(theme);
        UIManager.put("Component.arc", 6);
        UIManager.put("Button.arc", 6);
        UIManager.put("TextComponent.arc", 6);
        UIManager.put("TabbedPane.showTabSeparators", false);
        UIManager.put("TabbedPane.selectedBackground", HEADER);
        UIManager.put("TabbedPane.underlineColor", ACCENT);
        UIManager.put("Table.rowHeight", 24);
        UIManager.put("Tree.rowHeight", 24);
        UIManager.put("SplitPane.dividerSize", 4);
        UIManager.put("Button.margin", new Insets(5, 10, 5, 10));
        for (Window window : Window.getWindows()) {
            if (window.isDisplayable()) { SwingUtilities.updateComponentTreeUI(window); }
        }
    }

    static Icon icon(String name) {
        return new Icon() {
            @Override public int getIconWidth() { return 16; }
            @Override public int getIconHeight() { return 16; }
            @Override public void paintIcon(Component c, Graphics graphics, int x, int y) {
                Graphics2D g = (Graphics2D) graphics.create();
                try {
                    g.translate(x, y);
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setColor(c.isEnabled() ? TEXT : DISABLED);
                    g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    switch (name) {
                        case "back", "forward" -> {
                            if (name.equals("forward")) { g.translate(16, 0); g.scale(-1, 1); }
                            g.drawLine(3, 8, 13, 8); g.drawLine(3, 8, 8, 3); g.drawLine(3, 8, 8, 13);
                        }
                        case "search" -> { g.drawOval(2, 2, 8, 8); g.drawLine(10, 10, 14, 14); }
                        case "pin" -> {
                            g.drawLine(5, 2, 12, 2); g.drawLine(6, 2, 6, 7); g.drawLine(11, 2, 11, 7);
                            g.drawLine(6, 7, 3, 10); g.drawLine(11, 7, 14, 10); g.drawLine(3, 10, 14, 10);
                            g.drawLine(8, 10, 8, 15);
                        }
                        case "save" -> {
                            g.drawRoundRect(2, 2, 12, 12, 2, 2); g.drawRect(5, 2, 6, 4); g.drawRect(5, 9, 6, 5);
                        }
                        case "folder" -> {
                            g.drawPolyline(new int[]{2,2,6,8,14,14,2}, new int[]{13,3,3,5,5,13,13}, 7);
                        }
                        case "import" -> {
                            g.drawLine(8, 1, 8, 10); g.drawLine(4, 6, 8, 10); g.drawLine(12, 6, 8, 10);
                            g.drawPolyline(new int[]{2,2,14,14}, new int[]{10,14,14,10}, 4);
                        }
                        default -> { g.drawOval(2, 2, 12, 12); g.drawLine(8, 4, 8, 12); g.drawLine(4, 8, 12, 8); }
                    }
                }
                finally { g.dispose(); }
            }
        };
    }
}
