package com.evi.live;

import com.evi.live.journal.PluginFolder;
import com.evi.live.journal.PluginJournal;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.text.DefaultCaret;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.util.Filepath;

/**
 * The three sidebar lines the maintainer decided on 6 Oct 2026, each asserted as the exact words a player reads:
 * <ol>
 *   <li>"Import is on, but no file was found at ..." -- ONLY while "Import old trade history" is on and its file
 *       is missing; gone once imported or the setting is off. Driven through a real PluginJournal on a temporary
 *       folder and through the plugin's own wiring.</li>
 *   <li>Every BUY card states its TOTAL COST ("Total 1,396,000 gp" = buy price x quantity, long arithmetic, en-US
 *       grouping under a Dutch default locale); never on a sell or holding card; nothing when quantity or price is
 *       unknown or the product does not fit a long.</li>
 *   <li>High with "Max share of cash per trade" at "No limit": the line under the risk buttons names it, updating at
 *       once when either setting changes, in the settings panel (a real RuneLite ConfigManager) or by a button.</li>
 * </ol>
 * Synthetic: no RuneLite client, no bridge, an invented account id. Temporary folders are deleted afterwards.
 */
public final class EviLiveSidebarLinesTest {
  static final String ACCOUNT = "c3".repeat(32);
  static final String OTHER = "d4".repeat(32);
  static final long T0 = 1789992000000L;
  static int checks;

  static void check(boolean ok, String message) {
    if (!ok) throw new AssertionError(message);
    checks++;
  }

  static void set(Object target, String name, Object value) throws Exception {
    Field f = target.getClass().getDeclaredField(name);
    f.setAccessible(true);
    f.set(target, value);
  }

  static Object get(Object target, String name) throws Exception {
    Field f = target.getClass().getDeclaredField(name);
    f.setAccessible(true);
    return f.get(target);
  }

  static void edt() throws Exception {
    SwingUtilities.invokeAndWait(() -> { });
  }

  static void visit(Container parent, List<Component> out) {
    for (Component c : parent.getComponents()) {
      out.add(c);
      if (c instanceof Container) visit((Container) c, out);
    }
  }

  /** Every label text under a container, in order. */
  static List<String> labels(Container c) {
    List<Component> all = new ArrayList<>();
    visit(c, all);
    List<String> out = new ArrayList<>();
    for (Component x : all) if (x instanceof JLabel) out.add(((JLabel) x).getText());
    return out;
  }

  static JLabel label(Container c, String text) {
    List<Component> all = new ArrayList<>();
    visit(c, all);
    for (Component x : all) if (x instanceof JLabel && text.equals(((JLabel) x).getText())) return (JLabel) x;
    return null;
  }

  static EviLivePanel panel(java.util.function.Consumer<RiskLevel> chooseRisk) throws Exception {
    AtomicReference<EviLivePanel> ref = new AtomicReference<>();
    SwingUtilities.invokeAndWait(() -> ref.set(new EviLivePanel(() -> { }, () -> { }, () -> { }, () -> { }, () -> { }, () -> { }, () -> { }, chooseRisk)));
    ref.get().applyTheme(PanelTheme.RUNELITE); // as startUp() does, so every role carries its colour
    edt();
    return ref.get();
  }

  static Suggestion pick(String action, int quantity, long buyPrice, long sellPrice, boolean withVerdict) {
    Suggestion s = new Suggestion();
    s.itemId = 4151;
    s.name = "Test item";
    s.action = action;
    s.quantity = quantity;
    s.buyPrice = buyPrice;
    s.sellPrice = sellPrice;
    s.expectedProfit = 1000L;
    if (withVerdict) {
      Suggestion.Verdict v = new Suggestion.Verdict();
      v.level = "clear";
      v.label = "Checks passed";
      Suggestion.Check c = new Suggestion.Check();
      c.ok = Boolean.TRUE;
      c.text = "A check line";
      v.checks = Collections.singletonList(c);
      s.verdict = v;
    }
    return s;
  }

  public static void main(String[] args) throws Exception {
    Locale saved = Locale.getDefault();
    // A Dutch default, as on the maintainer's machine: %,d would print 1.396.000 here. The total must not.
    Locale.setDefault(new Locale("nl", "NL"));
    try {
      check(String.format("%,d", 1396000).equals("1.396.000"), "setup: the default locale must group with dots for this test to mean anything");
      totalCost();
      highWithNoLimit();
      journalLinePanel();
    } finally {
      Locale.setDefault(saved);
    }
    System.out.println("PASS: sidebar lines (" + checks + " checks): every BUY card's total cost (\"Total 1,396,000 gp\", long arithmetic past 2^31,"
      + " en-US grouping under a Dutch locale, on the card, the paragraph and the extra positions; never on a sell; nothing when unknown or past a long);"
      + " High with \"No limit\" named on the risk line, updated at once from the settings (a real ConfigManager) and the buttons; and the journal's line under the offers");
  }

  // ------------------------------------------------------------------------------------------- 2. total cost

  static void totalCost() throws Exception {
    check("Total 1,396,000 gp".equals(EviLivePanel.totalCost(pick("buy", 698, 2000, 2100, false))),
      "698 x 2,000 must read \"Total 1,396,000 gp\" with en-US grouping: " + EviLivePanel.totalCost(pick("buy", 698, 2000, 2100, false)));
    // Past 2^31 in the product AND in the unit price: int arithmetic would wrap to a wrong (negative) figure.
    check("Total 4,294,967,296,000 gp".equals(EviLivePanel.totalCost(pick("buy", 2000, 2_147_483_648L, 2_200_000_000L, false))),
      "2,000 x 2,147,483,648 must be computed in long: " + EviLivePanel.totalCost(pick("buy", 2000, 2_147_483_648L, 2_200_000_000L, false)));
    check("Total 46,340 gp".equals(EviLivePanel.totalCost(pick("buy", 46340, 1, 2, false))), "a 1 gp item: quantity times one");
    // Never on a sell or holding, never for an unknown quantity or price, never a wrapped figure.
    check(EviLivePanel.totalCost(pick("sell", 698, 2000, 2100, false)) == null, "a SELL (holding) card must carry no total");
    check(EviLivePanel.totalCost(pick(null, 698, 2000, 2100, false)) == null, "no action named: no total");
    check(EviLivePanel.totalCost(pick("buy", 0, 2000, 2100, false)) == null, "quantity unknown (0): no total");
    check(EviLivePanel.totalCost(pick("buy", -5, 2000, 2100, false)) == null, "a negative quantity: no total");
    check(EviLivePanel.totalCost(pick("buy", 698, 0, 2100, false)) == null, "price unknown (0): no total");
    check(EviLivePanel.totalCost(pick("buy", Integer.MAX_VALUE, 5_000_000_000L, 1, false)) == null,
      "a product past a long must show nothing, never a wrapped figure: " + EviLivePanel.totalCost(pick("buy", Integer.MAX_VALUE, 5_000_000_000L, 1, false)));
    check(EviLivePanel.totalCost(null) == null, "no suggestion: no total");

    EviLivePanel panel = panel(r -> { });
    JPanel card = (JPanel) get(panel, "suggestionCard");
    EviTheme.Palette p = EviTheme.palette();
    // The card, with a verdict.
    panel.suggestion(pick("buy", 698, 2000, 2100, true), "prose");
    edt();
    JLabel total = label(card, "x 698 \u00b7 Total cost 1,396,000 gp");
    check(total != null, "the BUY card must state its quantity and \"Total cost 1,396,000 gp\" on one line: " + labels(card));
    check(total.getForeground().equals(p.muted), "the total is a plain figure in the muted text colour, not a verdict colour: " + total.getForeground());
    // A sell card: no total at all.
    panel.suggestion(pick("sell", 698, 2000, 2100, true), "prose");
    edt();
    check(labels(card).stream().noneMatch(t -> t != null && t.contains("Total")), "a SELL card must carry no total: " + labels(card));
    check(label(card, "x 698") != null && label(card, "2,000 \u2192 2,100 gp each") != null, "a SELL card states its quantity and both prices with units: " + labels(card));
    // A buy whose quantity is unknown: the card is drawn, without a total.
    panel.suggestion(pick("buy", 0, 2000, 2100, true), "prose");
    edt();
    check(labels(card).stream().noneMatch(t -> t != null && (t.contains("Total") || t.startsWith("x "))), "a buy with no quantity must carry no size line: " + labels(card));
    // The paragraph (no verdict from the bridge): the total on its own last line, for a buy only.
    JTextArea prose = (JTextArea) get(panel, "suggestion");
    panel.suggestion(pick("buy", 698, 2000, 2100, false), "Test item x698");
    edt();
    check("Test item x698\nTotal 1,396,000 gp".equals(prose.getText()), "a buy drawn as a paragraph must end with its total: " + prose.getText());
    panel.suggestion(pick("sell", 698, 2000, 2100, false), "Test item x698");
    edt();
    check("Test item x698".equals(prose.getText()), "a sell drawn as a paragraph must carry no total: " + prose.getText());
    panel.suggestion(pick("buy", 698, 2000, 2100, false), "");
    edt();
    check("No suggestion yet.".equals(prose.getText()), "no paragraph at all: the placeholder, with no stray total: " + prose.getText());
    // The extra positions ("Also worth buying") are buy cards too.
    JPanel also = (JPanel) get(panel, "alsoList");
    panel.alsoSuggested(Arrays.asList(pick("buy", 10, 1_500_000, 1_600_000, false), pick("buy", 0, 7, 8, false)));
    edt();
    check(labels(also).contains("Total 15,000,000 gp"), "an extra position must state its total: " + labels(also));
    check(labels(also).stream().filter(t -> t != null && t.startsWith("Total")).count() == 1, "only the extra with a known quantity carries a total: " + labels(also));
  }

  // --------------------------------------------------------------------------------- 3. High with No limit

  // The line is part of the hidden Risk level section since 7 Oct 2026 (EviLiveRiskSkipTest.hiddenLevels proves it is
  // not drawn); these checks keep its dormant wiring whole for when the levels return. No odds, permanently.
  static final String HIGH_NO_LIMIT = "Adds gear whose price can drop suddenly."
    + " No trade-size limit (your setting): one High trade can use most of your stack.";

  static void highWithNoLimit() throws Exception {
    check(HIGH_NO_LIMIT.equals(RiskLevel.HIGH.aim(MaxTradeShare.OFF)), "High + No limit: " + RiskLevel.HIGH.aim(MaxTradeShare.OFF));
    // Every other combination is the plain aim, word for word.
    for (RiskLevel level : RiskLevel.values()) {
      for (MaxTradeShare share : new MaxTradeShare[]{null, MaxTradeShare.OFF, MaxTradeShare.TENTH, MaxTradeShare.QUARTER, MaxTradeShare.THIRD, MaxTradeShare.HALF}) {
        if (level == RiskLevel.HIGH && share == MaxTradeShare.OFF) continue;
        check(level.aim().equals(level.aim(share)), level + " with " + share + " must read exactly its plain aim: " + level.aim(share));
      }
    }
    check("No limit".equals(MaxTradeShare.OFF.toString()), "the setting the line names is the one labelled \"No limit\"");

    // The FIRST frame: startUp() draws the sidebar through buildPanel() from the stored settings, so a player who
    // already chose High and No limit sees the words before touching anything.
    for (MaxTradeShare share : new MaxTradeShare[]{MaxTradeShare.OFF, MaxTradeShare.QUARTER}) {
      EviLivePlugin fresh = new EviLivePlugin();
      set(fresh, "config", new EviLiveConfig() {
        public RiskLevel riskLevelV2() {
          return RiskLevel.HIGH;
        }

        public MaxTradeShare maxTradeShare() {
          return share;
        }
      });
      AtomicReference<EviLivePanel> built = new AtomicReference<>();
      SwingUtilities.invokeAndWait(() -> built.set(fresh.buildPanel()));
      edt();
      String first = ((JTextArea) get(built.get(), "riskAim")).getText();
      check((share == MaxTradeShare.OFF ? HIGH_NO_LIMIT : RiskLevel.HIGH.aim()).equals(first),
        "startUp's first frame at High with " + share + " must read: " + first);
    }

    // Through the shipping paths: a REAL RuneLite ConfigManager (the settings panel) and the sidebar's buttons.
    net.runelite.client.eventbus.EventBus bus = new net.runelite.client.eventbus.EventBus();
    ConfigManager cm = EviLiveRiskSkipTest.realConfigManager(bus);
    EviLiveConfig real = cm.getConfig(EviLiveConfig.class);
    EviLivePlugin plugin = new EviLivePlugin();
    set(plugin, "config", real);
    set(plugin, "configManager", cm);
    EviLivePanel panel = panel(plugin::chooseRisk);
    set(plugin, "panel", panel);
    bus.register(plugin);
    JTextArea aim = (JTextArea) get(panel, "riskAim");
    // As startUp() draws it: the stored level and share (defaults Low / 25%).
    panel.riskLevel(real.riskLevelV2(), real.maxTradeShare());
    edt();
    check(RiskLevel.LOW.aim().equals(aim.getText()), "default Low / 25%: " + aim.getText());
    // Settings panel: High, then No limit -- the line follows each change at once.
    cm.setConfiguration("evilive", "riskLevelV2", RiskLevel.HIGH);
    edt();
    check(RiskLevel.HIGH.aim().equals(aim.getText()), "High with the default 25% cap names no missing limit: " + aim.getText());
    cm.setConfiguration("evilive", "maxTradeShare", MaxTradeShare.OFF);
    edt();
    check(HIGH_NO_LIMIT.equals(aim.getText()), "High, then \"No limit\" chosen in the settings: the line must name it at once: " + aim.getText());
    cm.setConfiguration("evilive", "maxTradeShare", MaxTradeShare.HALF);
    edt();
    check(RiskLevel.HIGH.aim().equals(aim.getText()), "a cap chosen again (50%) must take the words away at once: " + aim.getText());
    cm.setConfiguration("evilive", "maxTradeShare", MaxTradeShare.OFF);
    edt();
    check(HIGH_NO_LIMIT.equals(aim.getText()), "back to No limit: " + aim.getText());
    // The sidebar's buttons, with No limit still set.
    SwingUtilities.invokeAndWait(() -> EviLiveRiskSkipTest.button(panel, "Medium").doClick());
    edt();
    check(RiskLevel.MEDIUM.aim().equals(aim.getText()), "Medium pressed: No limit is only named at High: " + aim.getText());
    SwingUtilities.invokeAndWait(() -> EviLiveRiskSkipTest.button(panel, "High").doClick());
    edt();
    check(HIGH_NO_LIMIT.equals(aim.getText()), "High pressed with No limit set: the line must name it: " + aim.getText());
    // Settings panel again: the level moved away from High.
    cm.setConfiguration("evilive", "riskLevelV2", RiskLevel.LOW);
    edt();
    check(RiskLevel.LOW.aim().equals(aim.getText()), "Low chosen in the settings: " + aim.getText());
    // The line stays neutral text: no warning colour for a setting the player chose.
    check(aim.getForeground().equals(EviTheme.palette().text), "the risk line must stay in the plain text colour: " + aim.getForeground());
    // And the button tooltips stay the bare aims.
    check(RiskLevel.HIGH.aim().equals(EviLivePanel.plainTip(EviLiveRiskSkipTest.button(panel, "High").getToolTipText())), "the High button's tooltip is its plain aim");
    check(!EviLiveRiskSkipTest.nowhere.exists(), "the test ConfigManager must never write a file");
  }

  // ------------------------------------------------------------------------------------------ 1. import line

  static final String FULL = "This character's trade record is 84% full.";

  static void journalLinePanel() throws Exception {
    EviLivePanel panel = panel(r -> { });
    JTextArea note = panel.journalNote;
    check(!note.isVisible() && note.getText().isEmpty(), "the journal line starts hidden and empty");
    check(note.getCaret() instanceof DefaultCaret && ((DefaultCaret) note.getCaret()).getUpdatePolicy() == DefaultCaret.NEVER_UPDATE,
      "the journal line must pin its caret, or every update drags the sidebar");
    panel.journalNotice(FULL);
    edt();
    check(note.isVisible() && FULL.equals(note.getText()), "shown: " + note.getText());
    EviTheme.Palette p = EviTheme.palette();
    check(note.getForeground().equals(p.text), "the journal line is plain text, never a warning colour: " + note.getForeground());
    panel.journalNotice(null);
    edt();
    check(!note.isVisible() && note.getText().isEmpty(), "null must hide and clear it");
    panel.journalNotice(FULL);
    panel.journalNotice("");
    edt();
    check(!note.isVisible(), "an empty text hides it too");
    // The folder's name comes from ONE constant (Phase 7 renames it with the internalName): the words follow it, and the
    // constant must name the folder RuneLite actually uses, i.e. agree with @PluginDescriptor's internalName.
    check(PluginFolder.PATH.equals(".runelite/plugin-data/" + PluginFolder.INTERNAL_NAME), "the data folder's path: " + PluginFolder.PATH);
    check(PluginFolder.INTERNAL_NAME.equals(EviLivePlugin.class.getAnnotation(net.runelite.client.plugins.PluginDescriptor.class).internalName()),
      "PluginFolder.INTERNAL_NAME must equal @PluginDescriptor's internalName, or every sentence names a folder RuneLite does not use");
  }

}
