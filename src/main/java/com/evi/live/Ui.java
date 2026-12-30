package com.evi.live;

import java.awt.*;
import javax.swing.*;
import javax.swing.border.Border;
import net.runelite.client.ui.FontManager;

/** The few settings every part of the sidebar makes, each under one short name. */
final class Ui {
  private Ui() {}

  static void left(JComponent c) { c.setAlignmentX(Component.LEFT_ALIGNMENT); }

  /** See-through and left-aligned: a plain holder in a column. */
  static void holder(JComponent c) {
    c.setOpaque(false);
    left(c);
  }

  static void smallFont(JComponent c) { c.setFont(FontManager.getRunescapeSmallFont()); }

  static void pad(JComponent c, int top, int left, int bottom, int right) { c.setBorder(BorderFactory.createEmptyBorder(top, left, bottom, right)); }

  static void hand(JComponent c) { c.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)); }

  static void stack(JComponent c) { c.setLayout(new BoxLayout(c, BoxLayout.Y_AXIS)); }

  /** As wide as the column, and no taller than it needs to be now. */
  static void fullWidth(JComponent c) { c.setMaximumSize(new Dimension(Integer.MAX_VALUE, c.getPreferredSize().height)); }

  static void named(JComponent c, String name) { c.getAccessibleContext().setAccessibleName(name); }

  static void smooth(Graphics2D g) { g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); }

  static void plainFont(JComponent c) { c.setFont(FontManager.getRunescapeFont()); }

  static void boldFont(JComponent c) { c.setFont(FontManager.getRunescapeBoldFont()); }

  /** May be cut short when the column is narrow, instead of widening it. */
  static void mayShrink(JComponent c) { c.setMinimumSize(new Dimension(0, c.getPreferredSize().height)); }

  static JPanel column() {
    JPanel p = new JPanel();
    stack(p);
    holder(p);
    return p;
  }

  static JPanel row(int gapX, int gapY) {
    JPanel p = new JPanel(new BorderLayout(gapX, gapY));
    holder(p);
    return p;
  }

  static void gap(JComponent to, int height) { to.add(Box.createVerticalStrut(height)); }

  static JLabel small(JLabel l, String role) {
    smallFont(l);
    return EviLivePanel.role(l, role);
  }

  /** A line along one or more edges, with room inside it. */
  static Border ruled(int top, int left, int bottom, int right, Color line, int inTop, int inLeft, int inBottom, int inRight) {
    return BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(top, left, bottom, right, line),
      BorderFactory.createEmptyBorder(inTop, inLeft, inBottom, inRight));
  }

  static BasicStroke dashes(float width, float on, float off) {
    return new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {on, off}, 0f);
  }

  /** The text, or nothing at all when there is none. */
  static void showText(JTextArea a, String text) {
    a.setText(text == null ? "" : text);
    a.setVisible(text != null);
  }

  static void tips(String tip, JComponent... on) { if (tip != null) for (JComponent c : on) EviLivePanel.tip(c, tip); }

  static JButton tabButton(String name, String tip, Runnable open) {
    JButton b = new JButton(name);
    b.setFocusPainted(false);
    b.setContentAreaFilled(false);
    b.setOpaque(false);
    EviLivePanel.tip(b, tip);
    named(b, name + " tab");
    b.addActionListener(e -> open.run());
    return b;
  }

  static JButton rangeButton(PriceGraph.Range r, Runnable choose) {
    JButton b = new JButton(r.label);
    b.setFocusPainted(false);
    named(b, "Show the last " + r.label);
    b.addActionListener(e -> choose.run());
    return b;
  }

  static void paintRanges(JButton[] buttons, PriceGraph.Range chosen, EviTheme.Palette p) {
    for (PriceGraph.Range r : PriceGraph.Range.values()) {
      buttons[r.ordinal()].setBackground(r == chosen ? p.accent : p.buttonFace);
      buttons[r.ordinal()].setForeground(r == chosen ? EviTheme.BRAND_DARK : p.buttonText);
    }
  }
}
