package com.evi.live;

import static com.evi.live.Ui.*;

import java.awt.*;
import java.awt.geom.*;
import javax.swing.*;
import javax.swing.border.MatteBorder;

/**
 * The edge of a sidebar card: the coloured stripe on its left (none when the colour is null), rounded corners, and, on a card a
 * click opens, a small arrow at its right.
 *
 * <p>The corners are painted in the colour BEHIND the card, over the card's own square ones, so a card stays an ordinary opaque
 * panel. The arrow sits on the card's FIRST line, whose label keeps {@link #ARROW_ROOM} free, so the figures under it keep the
 * whole width of a narrow sidebar.
 */
final class CardBorder extends MatteBorder {
  static final int STRIPE = 3, ARC = 10, ARROW_ROOM = 12;

  private final boolean arrow;
  private boolean lit;

  CardBorder(Color stripe) { this(stripe, false); }

  CardBorder(Color stripe, boolean arrow) {
    super(0, stripe == null ? 0 : STRIPE, 0, 0, stripe);
    this.arrow = arrow;
  }

  /** Whether the card says that a click opens something. */
  boolean hasArrow() { return arrow; }

  /** The mouse is over the card: the arrow brightens (the card's own background is the caller's). */
  void lit(boolean on) { lit = on; }

  boolean isLit() { return lit; }

  @Override public void paintBorder(Component c, Graphics g, int x, int y, int width, int height) {
    super.paintBorder(c, g, x, y, width, height);
    var g2 = (Graphics2D) g.create();
    try {
      smooth(g2);
      g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
      Color behind = behind(c);
      if (behind != null) {
        Area corners = new Area(new Rectangle2D.Double(x, y, width, height));
        corners.subtract(new Area(new RoundRectangle2D.Double(x, y, width, height, ARC, ARC)));
        g2.setColor(behind);
        g2.fill(corners);
      }
      if (arrow) {
        Insets in = c instanceof JComponent ? ((JComponent) c).getInsets() : new Insets(0, 0, 0, 0);
        drawArrow(g2, x + width - 8, y + in.top + 6.5, lit);
      }
    } finally { g2.dispose(); }
  }

  /** The arrow, its point at {@code right}; brighter while the mouse is over what it belongs to. */
  private static void drawArrow(Graphics2D g2, double right, double middle, boolean lit) {
    var p = EviTheme.palette();
    g2.setColor(lit ? p.buttonText : p.muted);
    g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
    var tip = new Path2D.Double();
    tip.moveTo(right - 4, middle - 4);
    tip.lineTo(right, middle);
    tip.lineTo(right - 4, middle + 4);
    g2.draw(tip);
  }

  /** The same arrow behind a word that a click opens: the suggested item's name, whose card has other things to press. */
  static final class Arrow implements Icon {
    private boolean lit;

    void lit(boolean on) { lit = on; }

    boolean isLit() { return lit; }

    @Override public int getIconWidth() { return 7; }

    @Override public int getIconHeight() { return 10; }

    @Override public void paintIcon(Component c, Graphics g, int x, int y) {
      var g2 = (Graphics2D) g.create();
      try {
        smooth(g2);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        drawArrow(g2, x + 6, y + 5, lit);
      } finally { g2.dispose(); }
    }
  }

  /** The background the card lies on: the nearest ancestor that paints one. */
  private static Color behind(Component c) {
    for (Container up = c.getParent(); up != null; up = up.getParent())
      if (!(up instanceof JComponent) || up.isOpaque()) return up.getBackground();
    return null;
  }
}
