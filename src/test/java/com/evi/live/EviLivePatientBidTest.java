package com.evi.live;

import com.google.gson.Gson;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

/**
 * The patient bid on the plugin's side (board C, 2 Dec 2026): a buy the stretched-price warning speaks about arrives with
 * the item's usual price BESIDE its quote. The card leads with the bid, the offer-box hint and the hotkey use it, one
 * link switches to the quote and back, and a buy offer standing at or above the usual price is not told to relist nearer
 * the market. The engine's buyPrice never moves.
 */
public final class EviLivePatientBidTest {
  static int checks;

  static void ok(boolean cond, String what) {
    checks++;
    if (!cond) throw new AssertionError(what);
  }

  static final String MESSAGE = "This is its usual price. Right now it trades at 2,300 gp, 10% higher, and prices that far up often fall back.";
  static final String CAUTION = "The bid may not fill. Leave it up for up to a day.";
  static final String STRETCH = "10% above its usual price -- often falls back. Consider waiting.";

  static String json(boolean withBid) {
    return "{\"itemId\":536,\"name\":\"Dragon bones\",\"action\":\"buy\",\"quantity\":100,\"buyPrice\":2300,\"sellPrice\":2500,"
      + "\"source\":\"market\",\"reasoning\":\"r\",\"expectedProfit\":15000,\"stretch\":{\"level\":2091,\"abovePct\":10},"
      + (withBid ? "\"patientBid\":{\"price\":2091,\"quickPrice\":2300,\"abovePct\":10,\"message\":\"" + MESSAGE + "\",\"caution\":\"" + CAUTION + "\"}," : "")
      + "\"verdict\":{\"level\":\"caution\",\"label\":\"Caution\",\"checks\":[{\"ok\":false,\"text\":\"" + STRETCH + "\"},"
      + "{\"ok\":true,\"text\":\"Traded 96 of 96 hours\"}]}}";
  }

  static Suggestion parse(boolean withBid) { return new Gson().fromJson(json(withBid), Suggestion.class); }

  public static void main(String[] args) throws Exception {
    model();
    lines();
    card();
    offers();
    choice();
    link();
    System.out.println("PASS: the patient bid on the card, the hotkey price, the buy-now link and the standing-offer line -- " + checks + " checks");
  }

  /** What the card, the hint and the hotkey read. */
  static void model() {
    Suggestion s = parse(true);
    ok(s.buyPrice == 2300, "the engine's quote is untouched by parsing");
    ok(s.hasPatientBid() && s.bidLeads(), "a buy with a bid below its quote leads with the bid");
    ok(s.cardBuyPrice() == 2091, "the card price is the bid: " + s.cardBuyPrice());
    ok(!s.buyNow, "the player's choice is never read from the engine's answer");
    s.buyNow = true;
    ok(s.hasPatientBid() && !s.bidLeads() && s.cardBuyPrice() == 2300, "after 'buy now' the quote leads");

    Suggestion plain = parse(false);
    ok(!plain.hasPatientBid() && !plain.bidLeads() && plain.cardBuyPrice() == 2300, "no bid sent: exactly the old card price");

    Suggestion notBelow = parse(true);
    notBelow.patientBid.price = 2300;
    ok(!notBelow.hasPatientBid() && notBelow.cardBuyPrice() == 2300, "a bid that is not below the quote is ignored");
    Suggestion zero = parse(true);
    zero.patientBid.price = 0;
    ok(!zero.hasPatientBid() && zero.cardBuyPrice() == 2300, "a bid of 0 gp is ignored, never typed");
    Suggestion sell = parse(true);
    sell.action = "sell";
    ok(!sell.hasPatientBid() && sell.cardBuyPrice() == 2300, "only a buy has a patient bid");
  }

  /** The card's own lines. */
  static void lines() {
    Suggestion s = parse(true);
    ok("Bid 2,091 gp each".equals(EviLivePanel.priceLine(s)), "price line: " + EviLivePanel.priceLine(s));
    ok("x 100 · Total cost 209,100 gp".equals(EviLivePanel.sizeLine(s)), "the total is at the bid: " + EviLivePanel.sizeLine(s));
    ok("Buy now at 2,300 instead".equals(EviLivePanel.buyChoiceLink(s)), "link: " + EviLivePanel.buyChoiceLink(s));
    s.buyNow = true;
    ok("Buy 2,300 → sell 2,500 gp each".equals(EviLivePanel.priceLine(s)), "after 'buy now': " + EviLivePanel.priceLine(s));
    ok("x 100 · Total cost 230,000 gp".equals(EviLivePanel.sizeLine(s)), "the total is at the quote: " + EviLivePanel.sizeLine(s));
    ok("Bid 2,091 instead (its usual price)".equals(EviLivePanel.buyChoiceLink(s)), "link back: " + EviLivePanel.buyChoiceLink(s));
    Suggestion plain = parse(false);
    ok("Buy 2,300 → sell 2,500 gp each".equals(EviLivePanel.priceLine(plain)), "no bid: the old line");
    ok(EviLivePanel.buyChoiceLink(plain) == null, "no bid: no link");
  }

  static EviLivePanel panel() throws Exception {
    Constructor<?> best = null;
    for (Constructor<?> c : EviLivePanel.class.getDeclaredConstructors())
      if (best == null || c.getParameterCount() < best.getParameterCount()) best = c;
    Object[] a = new Object[best.getParameterCount()];
    Class<?>[] types = best.getParameterTypes();
    for (int i = 0; i < a.length; i++) {
      if (types[i] == Consumer.class) a[i] = (Consumer<String>) x -> { };
      else if (types[i] == Runnable.class) a[i] = (Runnable) () -> { };
      else throw new AssertionError("the panel's smallest constructor takes something this test cannot build: " + types[i]);
    }
    best.setAccessible(true);
    final Constructor<?> ctor = best;
    AtomicReference<EviLivePanel> out = new AtomicReference<>();
    AtomicReference<Exception> failed = new AtomicReference<>();
    SwingUtilities.invokeAndWait(() -> {
      try { out.set((EviLivePanel) ctor.newInstance(a)); } catch (Exception e) { failed.set(e); }
    });
    if (failed.get() != null) throw failed.get();
    return out.get();
  }

  static void texts(Component c, List<String> out, List<AbstractButton> buttons) {
    if (c instanceof JLabel && ((JLabel) c).getText() != null) out.add(((JLabel) c).getText());
    if (c instanceof JTextComponent && ((JTextComponent) c).getText() != null) out.add(((JTextComponent) c).getText());
    if (c instanceof AbstractButton) {
      if (((AbstractButton) c).getText() != null) out.add(((AbstractButton) c).getText());
      buttons.add((AbstractButton) c);
    }
    if (c instanceof Container) for (Component k : ((Container) c).getComponents()) texts(k, out, buttons);
  }

  static boolean any(List<String> all, String part) {
    for (String t : all) if (t.contains(part)) return true;
    return false;
  }

  /** The card as drawn: the bid's sentence and its caution in, the profit figure and "Consider waiting" out; and back. */
  static void card() throws Exception {
    EviLivePanel panel = panel();
    List<int[]> chosen = new ArrayList<>();
    panel.onBuyChoice((id, now) -> chosen.add(new int[]{id, Boolean.TRUE.equals(now) ? 1 : 0}));

    Suggestion s = parse(true);
    panel.suggestion(s, "prose");
    SwingUtilities.invokeAndWait(() -> { });
    List<String> all = new ArrayList<>();
    List<AbstractButton> buttons = new ArrayList<>();
    texts(panel, all, buttons);
    ok(any(all, EviLivePanel.PATIENT_BID_HEAD), "the heading says it is a patient bid: " + all);
    ok(any(all, "Bid 2,091 gp each"), "the card's price is the bid: " + all);
    ok(any(all, "Total cost 209,100 gp"), "the total is at the bid");
    ok(any(all, MESSAGE), "the engine's sentence is on the card");
    ok(any(all, CAUTION), "it says the bid may not fill");
    ok(!any(all, "Consider waiting"), "the stretch line is replaced by the bid's own sentence: " + all);
    ok(any(all, "Traded 96 of 96 hours"), "every other check line stays");
    ok(!any(all, "+15,000"), "no profit figure on a bid: the engine's figure is for the quote");
    ok(!any(all, "sell 2,500"), "no sell price is promised on a bid");
    AbstractButton linkButton = null;
    for (AbstractButton b : buttons) if (Boolean.TRUE.equals(((JComponent) b).getClientProperty(EviLivePanel.BUY_CHOICE))) linkButton = b;
    ok(linkButton != null && "Buy now at 2,300 instead".equals(linkButton.getText()), "the link to the quote is on the card");
    final AbstractButton press = linkButton;
    SwingUtilities.invokeAndWait(press::doClick);
    ok(chosen.size() == 1 && chosen.get(0)[0] == 536 && chosen.get(0)[1] == 1, "a click asks for 'buy now' on that item");

    Suggestion now = parse(true);
    now.buyNow = true;
    panel.suggestion(now, "prose");
    SwingUtilities.invokeAndWait(() -> { });
    all.clear();
    buttons.clear();
    texts(panel, all, buttons);
    ok(!any(all, EviLivePanel.PATIENT_BID_HEAD), "after 'buy now' it is an ordinary buy card: " + all);
    ok(any(all, "Buy 2,300 → sell 2,500 gp each") && any(all, "Total cost 230,000 gp"), "with the quote and its total");
    ok(any(all, "Consider waiting"), "and the stretch warning is back: the player chose the higher price knowingly");
    ok(any(all, "+15,000"), "and the engine's profit figure, which is for this price");
    ok(any(all, "Bid 2,091 instead (its usual price)"), "with the way back to the bid");

    // the same pick as a further card
    panel.suggestion(parse(false), "prose");
    panel.alsoSuggested(java.util.Arrays.asList(parse(true)), true);
    SwingUtilities.invokeAndWait(() -> { });
    all.clear();
    buttons.clear();
    texts(panel, all, buttons);
    ok(any(all, "Bid for 100 at 2,091 gp"), "a further card names the bid: " + all);
    ok(java.util.Collections.frequency(all, "+15,000") == 1, "and no profit under it: the only figure is the main card's: " + all);
    panel.alsoSuggested(java.util.Collections.emptyList());

    Suggestion plain = parse(false);
    panel.suggestion(plain, "prose");
    SwingUtilities.invokeAndWait(() -> { });
    all.clear();
    buttons.clear();
    texts(panel, all, buttons);
    ok(any(all, "Buy 2,300 → sell 2,500 gp each") && any(all, "Consider waiting") && !any(all, "instead"),
      "an answer without a bid draws exactly the old card: " + all);
  }

  /** A buy offer waiting at or above the usual price is not told to relist nearer the market. */
  static void offers() {
    Suggestion market = new Suggestion();
    market.itemId = 536;
    market.buyPrice = 2300;
    market.sellPrice = 2500;
    Suggestion[] prices = {market};
    EviLivePlugin.SlotBid bid = new EviLivePlugin.SlotBid();
    bid.itemId = 536;
    bid.price = 2091;
    bid.abovePct = 10;
    bid.message = "The market is 10% above this item's usual price of 2,091 gp. An offer at or above that price is waiting for it to come back. It may not fill; give it up to a day.";
    EviLivePlugin.SlotBid[] bids = {bid};

    List<EviLivePlugin.AdviceCard> at = EviLivePlugin.offerCards(one(2091, true), prices, null, null, null, true, bids);
    ok(at.size() == 1 && EviLivePlugin.PATIENT_BID_LABEL.equals(at.get(0).label) && bid.message.equals(at.get(0).message),
      "an offer AT the usual price gets the patient line: " + labels(at));
    ok("info".equals(at.get(0).level), "it is information, not a warning");
    List<EviLivePlugin.AdviceCard> above = EviLivePlugin.offerCards(one(2150, true), prices, null, null, null, true, bids);
    ok(above.size() == 1 && EviLivePlugin.PATIENT_BID_LABEL.equals(above.get(0).label), "and so does one between the usual price and the market: " + labels(above));
    List<EviLivePlugin.AdviceCard> below = EviLivePlugin.offerCards(one(1900, true), prices, null, null, null, true, bids);
    ok(below.size() == 1 && "Priced under market".equals(below.get(0).label), "an offer below even the usual price keeps the ordinary line: " + labels(below));
    List<EviLivePlugin.AdviceCard> near = EviLivePlugin.offerCards(one(2290, true), prices, null, null, null, true, bids);
    ok(near.isEmpty(), "an offer within 5% of the market gets no card at all, as before: " + labels(near));
    List<EviLivePlugin.AdviceCard> none = EviLivePlugin.offerCards(one(2091, true), prices, null, null, null, true, null);
    ok(none.size() == 1 && "Priced under market".equals(none.get(0).label), "with no slotBids from the engine: exactly the old card");
    List<EviLivePlugin.AdviceCard> old = EviLivePlugin.offerCards(one(2091, true), prices, null, null, null, true);
    ok(old.size() == 1 && "Priced under market".equals(old.get(0).label), "the old call is unchanged");
    EviLivePlugin.SlotBid other = new EviLivePlugin.SlotBid();
    other.itemId = 999;
    other.price = 10;
    other.message = "x";
    List<EviLivePlugin.AdviceCard> wrong = EviLivePlugin.offerCards(one(2091, true), prices, null, null, null, true, new EviLivePlugin.SlotBid[]{other});
    ok(wrong.size() == 1 && "Priced under market".equals(wrong.get(0).label), "another item's bid never speaks for this offer");
    List<EviLivePlugin.AdviceCard> sell = EviLivePlugin.offerCards(one(2700, false), prices, null, null, null, true, bids);
    ok(sell.size() == 1 && "Priced over market".equals(sell.get(0).label), "a SELL offer is never a patient bid: " + labels(sell));
  }

  static List<EviLivePlugin.ActiveOffer> one(long price, boolean buying) {
    return Collections.singletonList(new EviLivePlugin.ActiveOffer(-1, 536, price, buying, "Dragon bones", 100));
  }

  static String labels(List<EviLivePlugin.AdviceCard> cards) {
    StringBuilder b = new StringBuilder("[");
    for (EviLivePlugin.AdviceCard c : cards) b.append(c.label).append("; ");
    return b.append(']').toString();
  }

  /** The plugin remembers "buy now" per item and drops it by itself once no shown suggestion for the item has a bid. */
  static void choice() throws Exception {
    EviLivePlugin p = new EviLivePlugin();
    Field f = EviLivePlugin.class.getDeclaredField("buyNowItemId");
    f.setAccessible(true);
    Suggestion s = parse(true);
    p.markBuyChoice(s, new ArrayList<>());
    ok(!s.buyNow, "nothing chosen: the bid leads");
    f.set(p, 536);
    Suggestion extra = parse(true);
    p.markBuyChoice(s, new ArrayList<>(Collections.singletonList(extra)));
    ok(s.buyNow && extra.buyNow && s.cardBuyPrice() == 2300, "the chosen item is marked wherever it is shown");
    Suggestion otherItem = parse(true);
    otherItem.itemId = 561;
    p.markBuyChoice(otherItem, new ArrayList<>());
    ok(!otherItem.buyNow, "another item is never marked");
    ok((int) f.get(p) == -1, "and the choice ends once the item is no longer shown with a bid");
    f.set(p, 536);
    Suggestion plain = parse(false);
    p.markBuyChoice(plain, null);
    ok(!plain.buyNow && (int) f.get(p) == -1, "a suggestion without a bid cannot hold the choice");
  }

  /** The activity log's link: an offer at the quote OR at the bid, with the suggested quantity, is "exact". */
  static void link() {
    Suggestion s = parse(true);
    ok("exact".equals(ActivityEvents.link(true, 536, 2091, 100, s, false)), "an offer at the bid is EVI's own price");
    ok("exact".equals(ActivityEvents.link(true, 536, 2300, 100, s, false)), "and so is one at the quote");
    ok("item".equals(ActivityEvents.link(true, 536, 2200, 100, s, false)), "any other price is only the same item");
    ok("item".equals(ActivityEvents.link(true, 536, 2091, 99, s, false)), "the quantity still has to match");
    ok("exact".equals(ActivityEvents.link(true, 536, 2300, 100, parse(false), false)), "no bid: as before");
  }
}
