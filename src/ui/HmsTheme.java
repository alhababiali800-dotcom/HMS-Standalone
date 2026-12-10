package ui;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.plaf.FontUIResource;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.*;

import static ui.UiText.t;

final class HmsTheme {
    static final Color CANVAS = new Color(0xF2F6FA);
    static final Color SURFACE = Color.WHITE;
    static final Color TEXT = new Color(0x122637);
    static final Color MUTED = new Color(0x516678);
    static final Color BORDER = new Color(0xE0E8EE);
    static final Color NAVY = new Color(0x112B3C);
    static final Color NAV_SELECTED = new Color(0x22525C);
    static final Color NAV_TEXT = new Color(0xDAE9EE);
    static final Color ACCENT = new Color(0x007D72);
    static final Color MINT = new Color(0x81F4D8);
    static final Color SELECTED = new Color(0xDBF3ED);
    static final Color DANGER = new Color(0xA43F47);
    private static final Color HOVER = new Color(0xE6F3F0);
    private static final Color ROW_ALT = new Color(0xF7FAFC);
    private static final String FONT = chooseFont();

    private HmsTheme() { }

    private static String chooseFont() {
        var names = java.util.Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        for (String candidate : new String[]{"Segoe UI", "Noto Sans Arabic", "DejaVu Sans"})
            if (names.contains(candidate)) return candidate;
        return Font.DIALOG;
    }

    static Font font(int size, int style) { return new Font(FONT, style, size); }

    static void install() throws UnsupportedLookAndFeelException, ClassNotFoundException, InstantiationException, IllegalAccessException {
        UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
        Object[] keys = UIManager.getDefaults().keySet().toArray();
        for (Object key : keys) if (UIManager.get(key) instanceof FontUIResource) UIManager.put(key, new FontUIResource(font(14, Font.PLAIN)));
        UIManager.put("Panel.background", CANVAS);
        UIManager.put("OptionPane.background", CANVAS);
        UIManager.put("Label.foreground", TEXT);
        UIManager.put("TextField.foreground", TEXT);
        UIManager.put("TextField.background", SURFACE);
        UIManager.put("PasswordField.background", SURFACE);
        UIManager.put("ComboBox.background", SURFACE);
        UIManager.put("ComboBox.foreground", TEXT);
    }

    static JPanel panel(LayoutManager layout, Color color) {
        JPanel panel = new JPanel(layout);
        panel.setBackground(color);
        return panel;
    }

    static Border padding(int top, int horizontal, int bottom) {
        return BorderFactory.createEmptyBorder(top, horizontal, bottom, horizontal);
    }

    static JLabel label(String value, int size, int style, Color color) {
        JLabel label = new JLabel(value, SwingConstants.LEADING);
        label.setFont(font(size, style));
        label.setForeground(color);
        return label;
    }

    static JLabel brandMark() {
        return new JLabel(new Icon() {
            @Override public int getIconWidth() { return 42; }
            @Override public int getIconHeight() { return 42; }
            @Override public void paintIcon(Component child, Graphics graphics, int x, int y) {
                Graphics2D g = (Graphics2D) graphics.create();
                smooth(g);
                g.setColor(MINT);
                g.fillRoundRect(x, y, 42, 42, 13, 13);
                g.setColor(NAVY);
                g.setStroke(new BasicStroke(3.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(x + 21, y + 12, x + 21, y + 30);
                g.drawLine(x + 12, y + 21, x + 30, y + 21);
                g.dispose();
            }
        });
    }

    static JPanel card(LayoutManager layout) {
        return new Surface(layout, SURFACE, BORDER);
    }

    static JPanel hero(LayoutManager layout) {
        return new Surface(layout, NAVY, NAVY);
    }

    private static final class Surface extends JPanel {
        private final Color color;
        private final Color outline;

        private Surface(LayoutManager layout, Color color, Color outline) {
            super(layout);
            setOpaque(false);
            this.color = color;
            this.outline = outline;
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            smooth(g);
            g.setColor(color);
            g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 20, 20);
            g.setColor(outline);
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 20, 20);
            g.dispose();
            super.paintComponent(graphics);
        }
    }

    private static void smooth(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    }

    static JButton button(String key, Runnable action) { return styledButton(t(key), false, action); }
    static JButton primary(String key, Runnable action) { return styledButton(t(key), true, action); }

    static JButton styledButton(String text, boolean primary, Runnable action) {
        JButton button = new PaintedButton(text, primary);
        button.addActionListener(event -> action.run());
        return button;
    }

    private static final class PaintedButton extends JButton {
        private final boolean primary;

        private PaintedButton(String text, boolean primary) {
            super(text);
            this.primary = primary;
            setFont(font(14, Font.BOLD));
            setOpaque(false);
            setContentAreaFilled(false);
            setBorder(padding(9, 14, 9));
            setForeground(primary ? SURFACE : TEXT);
            setFocusPainted(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            smooth(g);
            g.setColor(!isEnabled() ? CANVAS : primary ? (getModel().isRollover() ? new Color(0x00695D) : ACCENT)
                    : getModel().isRollover() ? HOVER : SURFACE);
            g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
            g.setColor(isFocusOwner() ? ACCENT : primary && isEnabled() ? ACCENT : BORDER);
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
            g.dispose();
            super.paintComponent(graphics);
        }
    }

    static void field(JComponent component, String label) {
        if (component instanceof JTextField text) {
            text.setFont(font(15, Font.PLAIN));
            text.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(BORDER), padding(8, 10, 8)));
            if (label.contains("YYYY") || label.contains("Email") || label.contains("Phone") || label.contains("ID")
                    || label.contains("Username") || text instanceof JPasswordField) {
                text.setComponentOrientation(ComponentOrientation.LEFT_TO_RIGHT);
                text.setHorizontalAlignment(SwingConstants.LEFT);
                text.putClientProperty("hms.ltr", Boolean.TRUE);
            } else text.setHorizontalAlignment(SwingConstants.LEADING);
        } else if (component instanceof JComboBox<?> combo) {
            combo.setFont(font(14, Font.PLAIN));
        }
    }

    static void orient(Component component) {
        component.applyComponentOrientation(UiText.orientation());
        restoreFieldOrientation(component);
    }

    private static void restoreFieldOrientation(Component component) {
        if (component instanceof JTextField field && Boolean.TRUE.equals(field.getClientProperty("hms.ltr")))
            field.setComponentOrientation(ComponentOrientation.LEFT_TO_RIGHT);
        if (component instanceof Container container)
            for (Component child : container.getComponents()) restoreFieldOrientation(child);
    }

    static void localizeChoices(JComboBox<String> combo) {
        combo.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focused) {
                var label = super.getListCellRendererComponent(list, value == null ? "" : t(value.toString()), index, selected, focused);
                label.setComponentOrientation(UiText.orientation());
                return label;
            }
        });
    }

    static void styleNavigationScroll(JScrollBar bar) {
        bar.setPreferredSize(new Dimension(7, 0));
        bar.setUI(new javax.swing.plaf.basic.BasicScrollBarUI() {
            @Override protected JButton createDecreaseButton(int direction) { return emptyArrow(); }
            @Override protected JButton createIncreaseButton(int direction) { return emptyArrow(); }
            private JButton emptyArrow() {
                JButton button = new JButton();
                button.setPreferredSize(new Dimension(0, 0));
                return button;
            }
            @Override protected void paintTrack(Graphics graphics, JComponent child, Rectangle track) {
                graphics.setColor(NAVY);
                graphics.fillRect(track.x, track.y, track.width, track.height);
            }
            @Override protected void paintThumb(Graphics graphics, JComponent child, Rectangle thumb) {
                if (thumb.isEmpty()) return;
                Graphics2D g = (Graphics2D) graphics.create();
                smooth(g);
                g.setColor(isThumbRollover() ? MINT : NAV_SELECTED);
                g.fillRoundRect(thumb.x + 1, thumb.y, Math.max(1, thumb.width - 2), thumb.height, 5, 5);
                g.dispose();
            }
        });
    }

    static void styleTable(JTable table) {
        table.setRowHeight(38);
        table.setFont(font(14, Font.PLAIN));
        table.setForeground(TEXT);
        table.setBackground(SURFACE);
        table.setSelectionBackground(SELECTED);
        table.setSelectionForeground(TEXT);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setPreferredSize(new Dimension(0, 42));
        table.getTableHeader().setDefaultRenderer(new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable owner, Object value, boolean selected, boolean focused, int row, int column) {
                var label = (JLabel) super.getTableCellRendererComponent(owner, value, selected, focused, row, column);
                label.setFont(font(13, Font.BOLD));
                label.setForeground(MUTED);
                label.setBackground(CANVAS);
                label.setHorizontalAlignment(SwingConstants.LEADING);
                label.setComponentOrientation(owner.getComponentOrientation());
                label.setBorder(padding(4, 12, 4));
                return label;
            }
        });
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable owner, Object value, boolean selected, boolean focused, int row, int column) {
                var label = (JLabel) super.getTableCellRendererComponent(owner, value, selected, focused, row, column);
                label.setHorizontalAlignment(SwingConstants.LEADING);
                label.setComponentOrientation(owner.getComponentOrientation());
                label.setBorder(padding(4, 12, 4));
                label.setForeground(TEXT);
                label.setBackground(selected ? SELECTED : row % 2 == 0 ? SURFACE : ROW_ALT);
                if ((t("Status").equals(owner.getColumnName(column)) || t("Grade").equals(owner.getColumnName(column))) && value != null) {
                    String status = value.toString();
                    if (status.equals(t("Completed")) || status.equals(t("Paid")) || status.equals(t("Available"))) label.setForeground(ACCENT);
                    if (status.equals(t("Cancelled")) || status.equals(t("Unavailable"))) label.setForeground(DANGER);
                    label.setFont(font(14, Font.BOLD));
                } else label.setFont(font(14, Font.PLAIN));
                return label;
            }
        });
    }

    static boolean confirm(Component parent, Object message, String title, String accept, String cancel) {
        return show(parent, message, title, JOptionPane.PLAIN_MESSAGE, new Object[]{t(accept), t(cancel)}) == 0;
    }

    static void message(Component parent, String content, String title, int type) {
        show(parent, content, title, type, new Object[]{t("OK")});
    }

    private static int show(Component parent, Object content, String title, int type, Object[] options) {
        if (content instanceof Component component) orient(component);
        JOptionPane pane = new JOptionPane(content, type, JOptionPane.DEFAULT_OPTION, null, options, options[0]);
        orient(pane);
        JDialog dialog = pane.createDialog(parent, t(title));
        orient(dialog);
        dialog.setVisible(true);
        dialog.dispose();
        return options[0].equals(pane.getValue()) ? 0 : -1;
    }
}
