package com.evi.live;

import java.awt.event.KeyEvent;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import net.runelite.api.Client;
import net.runelite.client.config.ModifierlessKeybind;

/**
 * Fake widget/client only; never launches a game client. Covers the eligibility gate the hint
 * widget shares with the fill hotkey (GEOffer.openFieldFor) -- including that it resolves to
 * BUY_PRICE or SELL_PRICE by which side the player is actually on, independent of the
 * suggestion's own "action" field, so the same suggestion can show/fill both sides of one flip --
 * and the widget lifecycle itself: created once per fresh prompt-open, reused (never duplicated)
 * while it stays open, cleared on mismatch or close, and respects the display on/off config
 * toggle. Reuses EviLiveSuggestionTest's FakeClient/FakeWidget/suggestion() fixtures rather than
 * duplicating them.
 */
public class EviLiveHintTest {
  static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }

  static void set(Object target, String name, Object value) throws Exception {
    Field f = target.getClass().getDeclaredField(name);
    f.setAccessible(true);
    f.set(target, value);
  }

  public static void main(String[] args) throws Exception {
    EviLiveSuggestionTest.FakeClient fc = new EviLiveSuggestionTest.FakeClient();
    Client client = fc.proxy();
    GEOffer geOffer = new GEOffer();
    set(geOffer, "client", client);

    // -- GEOffer.openFieldFor / isPromptOpen: the same gate SuggestionKeybindHandler uses, so the
    // hint and the hotkey never disagree about what's eligible. --
    check(!geOffer.isPromptOpen(), "No GE slot open: prompt must not be considered open");
    check(geOffer.openFieldFor(EviLiveSuggestionTest.suggestion(1, "buy", 100, 50, 65)) == GEOffer.PromptField.NONE, "No slot open: no field");

    fc.openSlotVarbit = 1;
    // A slot being open is not a prompt being open: until the chatbox names one of the four GE
    // prompts, nothing is being asked for. This used to pass on VarClientInt.INPUT_TYPE == 7 alone,
    // with the title still empty, which is what made the gate breakable by a number Jagex owns.
    check(!geOffer.isPromptOpen(), "Slot open but no prompt title: nothing is being asked for");
    fc.chatboxTitle.text = "Set a price for each item:";
    check(!geOffer.isPromptOpen(), "Asking for a price with no item chosen yet: not an open prompt");
    fc.currentItemId = 1;
    check(geOffer.isPromptOpen(), "Slot open, an item chosen and the chatbox asking for a price: the prompt is open");
    // THE REGRESSION TEST. "Beyond Max Cash" changed the price prompt's input type from 7 to 30 on
    // 30 Sept 2026 and the gate went permanently false, killing the price hint and hotkey for every
    // user. Measured in the client: title="Set a price for each item:" inputType=30. The input type
    // must no longer be able to decide this, whatever value Jagex gives it next.
    fc.inputType = 30;
    check(geOffer.isPromptOpen(), "A changed input type must not close the prompt (30 = the real post-update value)");
    fc.inputType = 12345;
    check(geOffer.isPromptOpen(), "No input-type value may close a prompt the chatbox itself is showing");
    fc.inputType = 7;
    fc.chatboxTitle.text = "";
    check(!geOffer.isPromptOpen(), "The old input type alone must not open a prompt either");
    // ...and the title alone must not either, because the title widget KEEPS its text after the
    // prompt closes. Measured in the client: title="Set a price for each item:" inputType=0
    // currentItem=-1, with nothing open. Treating that as an open prompt would hide the search row.
    fc.chatboxTitle.text = "Set a price for each item:";
    fc.inputType = 0;
    check(!geOffer.isPromptOpen(), "A stale prompt title with no active chatbox input is not an open prompt");
    // THE SECOND REGRESSION TEST. The stale title also survives into the ITEM SEARCH, where the
    // search box IS an active input (the client reported inputType=14, currentItem=-1). Reading
    // that as an open price prompt made SuggestionItemSelectWidget -- which uses isPromptOpen as a
    // NEGATIVE gate -- stop drawing the clickable suggestion row. That shipped in the first 3.10.3
    // commit. A quantity or price is always asked about a CHOSEN item; the search has none.
    fc.inputType = 14;
    fc.currentItemId = -1;
    check(!geOffer.isPromptOpen(), "Item search with a stale prompt title is not an open prompt");
    fc.currentItemId = 1;
    check(geOffer.isPromptOpen(), "Once an item is chosen and the chatbox is asking, the prompt is open");
    fc.inputType = 7;

    fc.currentItemId = 1;
    fc.chatboxTitle.text = "How many do you wish to buy?";
    check(geOffer.openFieldFor(EviLiveSuggestionTest.suggestion(1, "buy", 100, 50, 65)) == GEOffer.PromptField.QUANTITY, "Matching quantity prompt");
    check(geOffer.openFieldFor(EviLiveSuggestionTest.suggestion(2, "buy", 100, 50, 65)) == GEOffer.PromptField.NONE, "Different item: no field");
    check(geOffer.openFieldFor(null) == GEOffer.PromptField.NONE, "Null suggestion: no field");
    // A quantity of 0 (a plain OpenItemPriceCache price, never a ranked suggestion -- see its own
    // class doc) must never offer QUANTITY: there's no track record to size one by.
    check(geOffer.openFieldFor(EviLiveSuggestionTest.openItemPrice(1, 50, 65)) == GEOffer.PromptField.NONE, "Matching item but zero quantity: no field on the quantity prompt");

    // Price prompt while buying resolves to BUY_PRICE regardless of the suggestion's own "action"
    // (a "sell"-labelled suggestion still has a usable buy price and must still offer it here).
    fc.chatboxTitle.text = "Set a price for each item:";
    fc.offerContainer.children.put(20, new EviLiveSuggestionTest.FakeWidget());
    fc.offerContainer.children.get(20).text = "Buy offer";
    check(geOffer.openFieldFor(EviLiveSuggestionTest.suggestion(1, "buy", 100, 50, 65)) == GEOffer.PromptField.BUY_PRICE, "Buying resolves to BUY_PRICE");
    check(geOffer.openFieldFor(EviLiveSuggestionTest.suggestion(1, "sell", 100, 50, 65)) == GEOffer.PromptField.BUY_PRICE, "Buying resolves to BUY_PRICE even for an action:sell suggestion");
    check(geOffer.openFieldFor(EviLiveSuggestionTest.suggestion(1, "buy", 100, 0, 65)) == GEOffer.PromptField.NONE, "Buying with no usable buy price: no field");

    // Price prompt while selling the SAME item resolves to SELL_PRICE -- this is the case that was
    // missing before: a suggestion always carries both prices now, so selling an item you already
    // hold still gets a hint/fill, not just buying it.
    fc.offerCreationType = 1; // selling
    fc.offerContainer.children.get(20).text = "Sell offer";
    check(geOffer.openFieldFor(EviLiveSuggestionTest.suggestion(1, "buy", 100, 50, 65)) == GEOffer.PromptField.SELL_PRICE, "Selling resolves to SELL_PRICE even for an action:buy suggestion");
    check(geOffer.openFieldFor(EviLiveSuggestionTest.suggestion(1, "buy", 100, 50, 0)) == GEOffer.PromptField.NONE, "Selling with no usable sell price: no field");
    fc.offerCreationType = 0; // back to buying for the widget-lifecycle section below

    // -- SuggestionHintWidget: end-to-end create/update/clear using the same fake. --
    SuggestionCache cache = new SuggestionCache();
    EviLiveConfig enabled = (EviLiveConfig) Proxy.newProxyInstance(EviLiveConfig.class.getClassLoader(), new Class[]{EviLiveConfig.class},
      (p, m, a) -> {
        if ("suggestionKeybind".equals(m.getName())) return new ModifierlessKeybind(KeyEvent.VK_F8, 0);
        if ("showSuggestionHint".equals(m.getName())) return Boolean.TRUE;
        return null;
      });
    OpenItemPriceCache openItemPriceCache = new OpenItemPriceCache();
    SuggestionHintWidget hint = new SuggestionHintWidget();
    set(hint, "client", client);
    set(hint, "geOffer", geOffer);
    set(hint, "suggestionCache", cache);
    set(hint, "openItemPriceCache", openItemPriceCache);
    set(hint, "config", enabled);

    // Prompt already open (price, buy side, from above) but no suggestion cached yet.
    fc.offerContainer.children.get(20).text = "Buy offer";
    hint.update();
    check(fc.chatboxContainer.createdChildren.size() == 1, "Hint widget must be created as soon as the prompt is open");
    check(fc.chatboxContainer.createdChildren.get(0).text.isEmpty(), "No suggestion cached: hint widget must show no text");

    cache.set(EviLiveSuggestionTest.suggestion(1, "buy", 100, 50, 65));
    hint.update();
    check(fc.chatboxContainer.createdChildren.size() == 1, "Exactly one hint child widget must be created per open prompt");
    String shownBuy = fc.chatboxContainer.createdChildren.get(0).text;
    check(shownBuy.contains("50") && shownBuy.toLowerCase().contains("buy"), "Buy-side hint text must name the suggested buy price: " + shownBuy);
    // The patient bid (2 Dec 2026): when the card leads with the bid, the hint names the BID, the number the hotkey types;
    // after "buy now instead" it names the quote again. The engine's buyPrice (50) never moves.
    Suggestion bidded = EviLiveSuggestionTest.suggestion(1, "buy", 100, 50, 65);
    bidded.patientBid = new Suggestion.PatientBid();
    bidded.patientBid.price = 44;
    bidded.patientBid.quickPrice = 50;
    cache.set(bidded);
    hint.update();
    String shownBid = fc.chatboxContainer.createdChildren.get(0).text;
    check(shownBid.contains("patient bid 44") && !shownBid.contains("50"), "With a patient bid leading, the hint must name the bid and not the quote: " + shownBid);
    bidded.buyNow = true;
    hint.update();
    String shownNow = fc.chatboxContainer.createdChildren.get(0).text;
    check(shownNow.contains("buy price 50") && !shownNow.contains("44"), "After 'buy now instead' the hint must name the quote: " + shownNow);
    cache.set(EviLiveSuggestionTest.suggestion(1, "buy", 100, 50, 65));
    hint.update();
    check(fc.chatboxTitle.originalY == 7, "Chatbox title must be nudged down exactly once on hint creation");

    // Updating again while still open must reuse the same child, not create a second one, and must
    // not nudge the title down again (that would drift it further every tick).
    hint.update();
    check(fc.chatboxContainer.createdChildren.size() == 1, "Hint widget must be reused across ticks, not recreated");
    check(fc.chatboxTitle.originalY == 7, "Repeated updates must not nudge the title down again");

    // Switching to the sell side of the same item, same open widget: text must switch to the sell
    // price, not stay on the buy price or go blank -- this is the exact behaviour the on-screen
    // hint was missing before.
    fc.offerCreationType = 1;
    fc.offerContainer.children.get(20).text = "Sell offer";
    hint.update();
    check(fc.chatboxContainer.createdChildren.size() == 1, "Switching sides must not create another child widget");
    String shownSell = fc.chatboxContainer.createdChildren.get(0).text;
    check(shownSell.contains("65") && shownSell.toLowerCase().contains("sell"), "Sell-side hint text must name the suggested sell price: " + shownSell);
    check(!shownSell.contains("LOSS"), "A buy-labelled suggestion with no loss data must not warn: " + shownSell);
    // A holding sell that would lose GP: the hint still offers the price (never blocked) but says so.
    Suggestion losing = EviLiveSuggestionTest.suggestion(1, "sell", 100, 50, 65);
    losing.lossIfSoldNow = 1100L; losing.breakEvenPrice = 1234L;
    cache.set(losing);
    hint.update();
    String shownLoss = fc.chatboxContainer.createdChildren.get(0).text;
    check(shownLoss.contains("65") && shownLoss.contains("LOSS") && shownLoss.contains(String.format("%,d", 1234)), "A losing sell must still show its price, flagged with the break-even price: " + shownLoss);
    cache.set(EviLiveSuggestionTest.suggestion(1, "buy", 100, 50, 65));
    fc.offerCreationType = 0;
    fc.offerContainer.children.get(20).text = "Buy offer";

    // Item changes to something the cached suggestion no longer matches: text must clear, but the
    // prompt is still open, so no extra child widget should appear.
    fc.currentItemId = 999;
    hint.update();
    check(fc.chatboxContainer.createdChildren.size() == 1, "A mismatch must not create another child widget");
    check(fc.chatboxContainer.createdChildren.get(0).text.isEmpty(), "A mismatch must clear the hint text");

    // -- Fallback to a plain open-item price when there's no ranked suggestion for this item at
    // all: this is what makes the hint work for ANY item being traded, not only EVI's current #1
    // pick (see GEOffer.resolveOpenSuggestion and OpenItemPriceCache's own class doc). --
    openItemPriceCache.set(EviLiveSuggestionTest.openItemPrice(999, 210, 240));
    hint.update();
    check(fc.chatboxContainer.createdChildren.size() == 1, "An open-item fallback must reuse the same hint widget, not create another one");
    String shownOpenItem = fc.chatboxContainer.createdChildren.get(0).text;
    check(shownOpenItem.contains("210") && shownOpenItem.toLowerCase().contains("buy"), "Open-item fallback must show its buy price when there's no ranked suggestion for this item: " + shownOpenItem);

    // 2 Nov 2026: an "Also worth buying" position for the open item wins over the plain price, because it carries a real
    // quantity -- reported: the price filled for a 2nd/3rd position and the quantity did not.
    cache.setExtras(java.util.Arrays.asList(EviLiveSuggestionTest.suggestion(998, "buy", 7, 1, 2),
      EviLiveSuggestionTest.suggestion(999, "buy", 400, 205, 240)));
    Suggestion extraResolved = geOffer.resolveOpenSuggestion(cache.get(), cache.extras(), openItemPriceCache.get());
    check(extraResolved != null && extraResolved.itemId == 999 && extraResolved.quantity == 400,
      "An extra position for the open item must resolve ahead of the quantity-less open-item price");
    hint.update();
    String shownExtra = fc.chatboxContainer.createdChildren.get(0).text;
    check(shownExtra.contains("205"), "The hint must show the extra position's own buy price: " + shownExtra);
    cache.setExtras(null);
    hint.update();
    check(fc.chatboxContainer.createdChildren.get(0).text.contains("210"), "With no extras the open-item fallback must return");

    // The reported loss: a held item sold through this fallback, which never knew what the player
    // paid, so the prompt offered their own buy price with no warning, and the sale lost exactly the
    // tax. (The figures below are invented; the shape is the report's.) Parsed exactly as the bridge now sends it (see
    // withCostBasis in bridge/suggestions.mjs).
    fc.offerCreationType = 1;
    fc.offerContainer.children.get(20).text = "Sell offer";
    openItemPriceCache.set(new com.google.gson.Gson().fromJson(
      "{\"itemId\":999,\"buyPrice\":400000,\"sellPrice\":400000,\"action\":\"sell\",\"breakEvenPrice\":408163,\"lossIfSoldNow\":8000}", Suggestion.class));
    hint.update();
    String shownHeldLoss = fc.chatboxContainer.createdChildren.get(0).text;
    check(shownHeldLoss.contains("LOSS") && shownHeldLoss.contains(String.format("%,d", 408163)), "Selling a held item below its break-even through the open-item fallback must warn with the break-even: " + shownHeldLoss);
    check(shownHeldLoss.contains(String.format("%,d", 400000)), "A warning, never a block: the price is still offered: " + shownHeldLoss);
    // And the same fallback with no cost basis (an item the player does not hold) stays silent.
    openItemPriceCache.set(EviLiveSuggestionTest.openItemPrice(999, 400000, 400000));
    hint.update();
    check(!fc.chatboxContainer.createdChildren.get(0).text.contains("LOSS"), "With no known cost there is nothing to warn about, and nothing is guessed");
    fc.offerCreationType = 0;
    fc.offerContainer.children.get(20).text = "Buy offer";
    openItemPriceCache.set(null);

    // Prompt closes entirely, then a fresh one opens: must drop the old widget reference and
    // create a genuinely new one rather than reusing a widget from a torn-down chatbox.
    fc.openSlotVarbit = 0;
    hint.update();
    fc.currentItemId = 1;
    fc.openSlotVarbit = 1;
    cache.set(EviLiveSuggestionTest.suggestion(1, "buy", 100, 50, 65));
    hint.update();
    check(fc.chatboxContainer.createdChildren.size() == 2, "A fresh prompt-open must get a fresh hint widget");
    check(fc.chatboxContainer.createdChildren.get(1).text.contains("50"), "The fresh widget must show the current suggestion");

    // The display toggle, off: must clear existing text and never show anything, even with a
    // matching suggestion and an open prompt.
    EviLiveConfig disabled = (EviLiveConfig) Proxy.newProxyInstance(EviLiveConfig.class.getClassLoader(), new Class[]{EviLiveConfig.class},
      (p, m, a) -> "showSuggestionHint".equals(m.getName()) ? Boolean.FALSE : new ModifierlessKeybind(KeyEvent.VK_F8, 0));
    set(hint, "config", disabled);
    hint.update();
    check(fc.chatboxContainer.createdChildren.stream().allMatch(w -> w.text.isEmpty()), "Toggling the hint off must clear any shown text");

    System.out.println("PASS: prompt-open gating, buy/sell price resolution independent of action, zero-quantity never offers QUANTITY, create-once-per-open, side-switch updates text, mismatch clears without leaking widgets, open-item price fallback for a non-ranked item, fresh-open replacement, and the display toggle");
  }
}
