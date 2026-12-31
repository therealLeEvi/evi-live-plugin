package com.evi.live;

import net.runelite.client.util.Filepath;
import com.google.gson.Gson;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.GridLayout;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.border.CompoundBorder;
import javax.swing.border.LineBorder;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigManager;

/**
 * the maintainer's 6 Oct 2026 decisions, each asserted as a VALUE rather than by restating the code:
 *  - risk level and market-wide each moved to a NEW keyName (everyone starts at Low, market-wide on),
 *    the old items hidden and never read;
 *  - Layout B: three equal Low / Medium / High buttons in the sidebar, the chosen one outlined only;
 *  - a Skip lasts four hours, per RuneScape account, across reset() and a client restart.
 * Synthetic: no RuneLite client and no bridge. Sections 1-6 use stand-in writers and stores; section 7
 * drives the shipping paths through a real RuneLite ConfigManager (see realConfigManager).
 */
public final class EviLiveRiskSkipTest {
  static void set(Object target,String name,Object value)throws Exception {
    Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);
  }
  static Object get(Object target,String name)throws Exception {
    Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target);
  }
  static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
  static String query(EviLivePlugin p)throws Exception {
    Method m=EviLivePlugin.class.getDeclaredMethod("suggestionQuery");m.setAccessible(true);return (String)m.invoke(p);
  }
  static void call(EviLivePlugin p,String method)throws Exception {
    Method m=EviLivePlugin.class.getDeclaredMethod(method);m.setAccessible(true);m.invoke(p);
  }
  static void visit(Container parent,List<Component> out){
    for(Component c:parent.getComponents()){out.add(c);if(c instanceof Container)visit((Container)c,out);}
  }
  static JButton button(EviLivePanel panel,String text){
    List<Component> all=new ArrayList<>();visit(panel,all);
    return all.stream().filter(c->c instanceof JButton).map(c->(JButton)c).filter(b->text.equals(b.getText()))
      .findFirst().orElseThrow(()->new AssertionError("No \""+text+"\" button in the sidebar"));
  }
  static void edt()throws Exception {SwingUtilities.invokeAndWait(()->{});}

  /** A config whose ONLY non-default answers are the ones given; trade share off so the query is short. */
  static EviLiveConfig config(boolean newMarket) {
    return new EviLiveConfig(){
      public MaxTradeShare maxTradeShare(){return MaxTradeShare.OFF;}
      public boolean includeMarketWide(){return newMarket;}
      // 10 Nov 2026: the market choice now lives in Suggest from; "new key off" is modelled as Your history only.
      public SuggestionSource suggestionSource(){return newMarket?SuggestionSource.HISTORY_FIRST:SuggestionSource.HISTORY_ONLY;}
    };
  }

  /** An in-memory stand-in for RuneLite's per-account RS-profile config. */
  static final class FakeStore implements SkipMemory.Store {
    final Map<String,String> byProfile=new HashMap<>();
    String profile="rsprofile.accountA";
    public String profileKey(){return profile;}
    public String read(String p){return byProfile.get(p);}
    public void write(String p,String v){if(v.isEmpty())byProfile.remove(p);else byProfile.put(p,v);}
  }
  /**
   * A read that fails (the profile changed between lookup and read) is never cached as "no skips", and a Skip pressed then
   * does not write over the stored list (review, 10 Oct). Called from main.
   */
  static void skipUnreadable()throws Exception {
    AtomicLong clock=new AtomicLong(1_000_000L);
    final boolean[] failNext={false};
    FakeStore store=new FakeStore();
    SkipMemory.Store flaky=new SkipMemory.Store(){
      public String profileKey(){return store.profileKey();}
      public String read(String p){if(failNext[0]){failNext[0]=false;throw new IllegalStateException("profile changed");}return store.read(p);}
      public void write(String p,String v){store.write(p,v);}
    };
    store.byProfile.put("rsprofile.accountA","5:"+(clock.get()+SkipMemory.SKIP_MILLIS)+",6:"+(clock.get()+SkipMemory.SKIP_MILLIS));
    SkipMemory m=new SkipMemory(flaky,clock::get);
    failNext[0]=true;
    check(!m.skip(7),"a Skip pressed while the stored list cannot be read falls back to the session");
    check(store.byProfile.get("rsprofile.accountA").startsWith("5:")&&store.byProfile.get("rsprofile.accountA").contains(",6:"),
      "...and leaves the stored list alone: "+store.byProfile.get("rsprofile.accountA"));
    check(m.active().equals(new java.util.TreeSet<>(java.util.Arrays.asList(5,6))),"the failed read was not cached: the next look reads the list: "+m.active());
    failNext[0]=true;
    SkipMemory fresh=new SkipMemory(flaky,clock::get);
    check(fresh.active().isEmpty(),"an unreadable list reads as none for that call");
    check(fresh.active().equals(new java.util.TreeSet<>(java.util.Arrays.asList(5,6))),"...and is read again on the next");
    check(fresh.skip(8)&&store.byProfile.get("rsprofile.accountA").contains("5:")&&store.byProfile.get("rsprofile.accountA").contains("8:"),
      "a Skip once it reads adds to the list: "+store.byProfile.get("rsprofile.accountA"));
    failNext[0]=true;
    SkipMemory clearing=new SkipMemory(flaky,clock::get);
    clearing.clear();
    check(!store.byProfile.containsKey("rsprofile.accountA")&&clearing.active().isEmpty(),
      "Show skipped items again clears the list even when it could not be read just then: "+store.byProfile.get("rsprofile.accountA"));
  }
  static EviLivePlugin skipPlugin(FakeStore store,AtomicLong clock)throws Exception {
    EviLivePlugin p=new EviLivePlugin();
    set(p,"config",config(false));
    set(p,"suggestionCache",new SuggestionCache());
    set(p,"skipMemory",new SkipMemory(store,clock::get));
    return p;
  }
  static void offer(EviLivePlugin p,int itemId)throws Exception {
    ((SuggestionCache)get(p,"suggestionCache")).set(EviLiveSuggestionTest.suggestion(itemId,"buy",10,20,30));
  }

  static EviLivePlugin.Offer offerOf(String state,int itemId,long price,int total,int filled) {
    EviLivePlugin.Offer o=new EviLivePlugin.Offer();o.state=state;o.itemId=itemId;o.price=price;o.total=total;o.filled=filled;return o;
  }
  static Suggestion bidCard(int itemId,int quote,long bid) {
    Suggestion s=EviLiveSuggestionTest.suggestion(itemId,"buy",4,quote,quote+50);
    s.patientBid=new Suggestion.PatientBid();s.patientBid.price=bid;s.patientBid.quickPrice=quote;return s;
  }
  /** A buy card for the item at {@code quote} that offers no patient bid. */
  static Suggestion plainCard(int itemId,int quote) {
    return EviLiveSuggestionTest.suggestion(itemId,"buy",4,quote,quote+50);
  }
  /** A patient bid that ended with nothing filled rests its item for a day; everything else changes nothing. Called from main. */
  static void patientBidRest()throws Exception {
    AtomicLong clock=new AtomicLong(5_000_000L);
    FakeStore skips=new FakeStore(),bids=new FakeStore();
    EviLivePlugin p=skipPlugin(skips,clock);
    PatientBidMemory memory=new PatientBidMemory(bids,clock::get);
    set(p,"patientBidMemory",memory);
    SkipMemory sm=(SkipMemory)get(p,"skipMemory");
    long hour=3_600_000L;
    EviLivePlugin.Offer empty=offerOf("EMPTY",0,0,0,0);
    // the main card bids 80 on item 100 (quote 100); a further card bids 150 on item 200
    p.rememberPatientCards(bidCard(100,100,80),java.util.Arrays.asList(bidCard(200,200,150)));
    p.patientBidOfferChanged(empty,offerOf("BUYING",100,80,4,0));
    check(memory.holds(100,80),"a buy placed at the card's bid is remembered");
    check(sm.active().isEmpty(),"placing a bid sets nothing aside");
    p.patientBidOfferChanged(offerOf("BUYING",100,90,4,0),offerOf("CANCELLED_BUY",100,90,4,0));
    check(sm.active().isEmpty()&&memory.holds(100,80),"another offer of that item, at another price, ending unfilled is not the bid: nothing set aside, the bid still remembered");
    p.patientBidOfferChanged(offerOf("BUYING",100,80,4,0),offerOf("BUYING",100,80,4,0));
    check(memory.holds(100,80)&&sm.active().isEmpty(),"a running bid that is still running changes nothing");
    // cancelled within the hour: a typing mistake, not a bid that failed
    clock.addAndGet(hour-1);
    p.patientBidOfferChanged(offerOf("BUYING",100,80,4,0),offerOf("CANCELLED_BUY",100,80,4,0));
    check(sm.active().isEmpty()&&!memory.holds(100,80),"a bid cancelled before it stood an hour sets nothing aside, and is forgotten");
    p.patientBidOfferChanged(empty,offerOf("BUYING",100,80,4,0));
    clock.addAndGet(hour);
    p.patientBidOfferChanged(offerOf("BUYING",100,80,4,0),offerOf("CANCELLED_BUY",100,80,4,0));
    check(sm.active().contains(100),"a patient bid cancelled with nothing filled sets its item aside");
    check(!memory.holds(100,80),"and the placement is forgotten");
    {
      // a bid whose end this client never saw (logged out, another client) leaves its placement behind; days later an
      // ORDINARY buy at that same price, cancelled after a minute, is not that bid
      AtomicLong late=new AtomicLong(9_000_000L);
      FakeStore lateSkips=new FakeStore(),lateBids=new FakeStore();
      EviLivePlugin q=skipPlugin(lateSkips,late);
      PatientBidMemory left=new PatientBidMemory(lateBids,late::get);
      set(q,"patientBidMemory",left);
      SkipMemory lateSm=(SkipMemory)get(q,"skipMemory");
      q.rememberPatientCards(bidCard(100,100,80),null);
      q.patientBidOfferChanged(empty,offerOf("BUYING",100,80,4,0));
      late.addAndGet(72*hour);
      q.rememberPatientCards(plainCard(100,80),null);   // the item's card now quotes 80 and offers no bid
      q.patientBidOfferChanged(empty,offerOf("BUYING",100,80,4,0));
      check(!left.holds(100,80),"an ordinary buy at an old bid's price is not remembered as a bid, and the unseen one is let go");
      late.addAndGet(60_000L);
      q.patientBidOfferChanged(offerOf("BUYING",100,80,4,0),offerOf("CANCELLED_BUY",100,80,4,0));
      check(lateSm.active().isEmpty(),"so cancelling it after a minute sets nothing aside");
      // the same without any card for the item in between: the stale placement alone
      q.rememberPatientCards(bidCard(300,100,70),null);
      q.patientBidOfferChanged(empty,offerOf("BUYING",300,70,4,0));
      late.addAndGet(72*hour);
      EviLivePlugin q2=skipPlugin(lateSkips,late);     // a new client session: no card remembered
      set(q2,"patientBidMemory",left);
      q2.patientBidOfferChanged(empty,offerOf("BUYING",300,70,4,0));
      late.addAndGet(60_000L);
      q2.patientBidOfferChanged(offerOf("BUYING",300,70,4,0),offerOf("CANCELLED_BUY",300,70,4,0));
      check(((SkipMemory)get(q2,"skipMemory")).active().isEmpty(),"a stale placement does not make a new buy count as standing for days");
      // the card loses its bid while the player is typing it: the offer placed at it is still that bid
      q.rememberPatientCards(bidCard(500,100,80),java.util.Arrays.asList(bidCard(600,200,150)));
      q.rememberPatientCards(plainCard(500,99),java.util.Arrays.asList(plainCard(600,199)));
      q.patientBidOfferChanged(empty,offerOf("BUYING",500,80,4,0));
      q.patientBidOfferChanged(empty,offerOf("BUYING",600,150,4,0));
      check(left.holds(500,80)&&left.holds(600,150),"a bid shown a moment ago is remembered although the card has moved to a plain price");
      // but a bid still on its card and placed again is a bid, dated from now
      q.rememberPatientCards(bidCard(400,100,60),null);
      q.patientBidOfferChanged(empty,offerOf("BUYING",400,60,4,0));
      late.addAndGet(2*hour);
      q.patientBidOfferChanged(offerOf("BUYING",400,60,4,0),offerOf("CANCELLED_BUY",400,60,4,0));
      check(lateSm.active().contains(400),"a real bid still rests its item");
    }
    clock.addAndGet(5*hour);
    check(sm.active().contains(100),"it rests longer than a Skip's four hours");
    clock.addAndGet(18*hour);
    check(sm.active().contains(100),"still resting at 23 hours");
    clock.addAndGet(2*hour);
    check(!sm.active().contains(100),"and back after a day");
    // the further card's bid counts the same; a partly filled one does not rest
    p.patientBidOfferChanged(empty,offerOf("BUYING",200,150,4,0));
    check(memory.holds(200,150),"a bid placed from a further card is remembered too");
    clock.addAndGet(2*hour);
    p.patientBidOfferChanged(offerOf("BUYING",200,150,4,1),offerOf("CANCELLED_BUY",200,150,4,1));
    check(!sm.active().contains(200),"a bid that filled anything is not set aside");
    check(!memory.holds(200,150),"and is forgotten all the same");
    // bought in full: no rest
    p.patientBidOfferChanged(empty,offerOf("BUYING",200,150,4,0));
    p.patientBidOfferChanged(offerOf("BUYING",200,150,4,3),offerOf("BOUGHT",200,150,4,4));
    check(!sm.active().contains(200)&&!memory.holds(200,150),"a bid that bought everything is not set aside");
    // an offer at the going price, with a card on screen, is not a patient bid
    p.patientBidOfferChanged(empty,offerOf("BUYING",100,100,4,0));
    check(!memory.holds(100,100)&&!memory.holds(100,80),"a buy at another price is not remembered");
    p.patientBidOfferChanged(offerOf("BUYING",100,100,4,0),offerOf("CANCELLED_BUY",100,100,4,0));
    check(!sm.active().contains(100),"and cancelling it sets nothing aside");
    // an item no card bid on; a sell at the bid's price
    p.patientBidOfferChanged(empty,offerOf("BUYING",300,80,4,0));
    p.patientBidOfferChanged(offerOf("BUYING",300,80,4,0),offerOf("CANCELLED_BUY",300,80,4,0));
    check(!sm.active().contains(300),"an item no card bid on is never set aside");
    p.patientBidOfferChanged(empty,offerOf("SELLING",100,80,4,0));
    p.patientBidOfferChanged(offerOf("SELLING",100,80,4,0),offerOf("CANCELLED_SELL",100,80,4,0));
    check(!sm.active().contains(100)&&!memory.holds(100,80),"a sell at the bid's price is not a patient bid");
    // collected straight from running, nothing filled (the cancel itself not seen)
    p.patientBidOfferChanged(empty,offerOf("BUYING",100,80,4,0));
    clock.addAndGet(hour);
    p.patientBidOfferChanged(offerOf("BUYING",100,80,4,0),empty);
    check(sm.active().contains(100),"a bid seen to vanish with nothing filled rests as well");
    // "show them again" brings it back; a Skip pressed on a resting item does not shorten the rest
    sm.clear();
    check(sm.active().isEmpty(),"Show them again ends the rest");
    p.patientBidOfferChanged(empty,offerOf("BUYING",100,80,4,0));
    clock.addAndGet(hour);
    p.patientBidOfferChanged(offerOf("BUYING",100,80,4,0),offerOf("CANCELLED_BUY",100,80,4,0));
    sm.skip(100);
    clock.addAndGet(5*hour);
    check(sm.active().contains(100),"a Skip on a resting item does not shorten its day");
    // another character: its own list
    p.patientBidOfferChanged(empty,offerOf("BUYING",200,150,4,0));
    skips.profile="rsprofile.accountB";bids.profile="rsprofile.accountB";
    check(!memory.holds(200,150),"one character's bid is not another's");
    p.patientBidOfferChanged(offerOf("BUYING",200,150,4,0),offerOf("CANCELLED_BUY",200,150,4,0));
    check(sm.active().isEmpty(),"and nothing is set aside for the other character");
    skips.profile="rsprofile.accountA";bids.profile="rsprofile.accountA";
    check(memory.holds(200,150),"the first character's bid is still remembered");
    clock.addAndGet(PatientBidMemory.KEEP_MILLIS);
    check(!memory.holds(200,150),"a placement lapses after its keep time");
    // no profile known: nothing remembered, nothing thrown; a malformed stored value is dropped, not fatal
    bids.profile=null;
    p.patientBidOfferChanged(empty,offerOf("BUYING",100,80,4,0));
    check(!memory.holds(100,80),"with no character known nothing is remembered");
    check(PatientBidMemory.parse("x,5:6,7:80:99,8:0:5,9:a:b").size()==1,"a malformed entry is dropped, the rest kept");
    check(EviLivePlugin.PATIENT_BID_REST_MILLIS==24*hour&&SkipMemory.SKIP_MILLIS==4*hour,"a day for an unfilled bid, four hours for a Skip");
  }
  public static void main(String[] args)throws Exception {
    patientBidRest();
    // ------------------------------------------------------------- 1. the new keys and their defaults
    EviLiveConfig untouched=new EviLiveConfig(){};
    check(untouched.includeMarketWide()==true,"Market-wide must default ON on the new key");
    // 31 Dec 2026: the risk levels and the settings that did nothing are no longer declared (section 8: nor obeyed when stored).
    for(Method m:EviLiveConfig.class.getDeclaredMethods()) {
      ConfigItem ci=m.getAnnotation(ConfigItem.class);
      check(ci==null||!RETIRED.containsKey(ci.keyName()),"A retired setting is declared again: "+ci);
    }

    // ------------------------------------- 3. market-wide reads the NEW key, in the query and the message
    check("includeMarket=1".equals(query(withConfig(config(true)))),
      "Any source but Your history only: market-wide must be asked for");
    check("".equals(query(withConfig(config(false)))),
      "Your history only: market-wide must NOT be asked for");
    // The no-suggestion message is driven from the same choice. Under Market only, the market check ran -- so the sentence must not say it is off.
    check(("No market-wide pick passes your settings right now. \"Suggest from\" is set to Market only,"
        +" so your own trade history was not considered -- switch it to include that too.")
        .equals(diagnosis(marketOnly(true))),"The message must follow the NEW key (on): "+diagnosis(marketOnly(true)));
    // 10 Nov 2026: the hidden toggle no longer switches the market off -- Market only searches the market whatever it holds.
    check(("No market-wide pick passes your settings right now. \"Suggest from\" is set to Market only,"
        +" so your own trade history was not considered -- switch it to include that too.")
        .equals(diagnosis(marketOnly(false))),"The hidden toggle must not change the message: "+diagnosis(marketOnly(false)));

    // ------------------------------------------------- 5. a Skip lasts four hours, per account
    skipUnreadable();
    {
      FakeStore store=new FakeStore();
      AtomicLong clock=new AtomicLong(1_000_000L);
      EviLivePlugin p=skipPlugin(store,clock);
      offer(p,5);
      call(p,"skipSuggestion");
      check("5:15400000".equals(store.byProfile.get("rsprofile.accountA")),"The skip must be stored on account A, expiring 4 hours (14,400,000 ms) later: "+store.byProfile);
      check(((java.util.Set<?>)get(p,"skippedItemIds")).isEmpty(),"With an account known, a Skip must NOT go to the session set that reset() clears");
      check("exclude=5".equals(query(p)),"The skipped item must be excluded: "+query(p));
      check(p.setAsideCount()==1,"The sidebar count must include it");
      // The same item in BOTH lists (e.g. skipped, then also marked in the session) is ONE item set aside.
      ((java.util.Set<Integer>)get(p,"skippedItemIds")).add(5);
      check(p.setAsideCount()==1,"An item in both the session list and the four-hour store counts once, got "+p.setAsideCount());
      // A world hop, relog or lost connection.
      call(p,"reset");
      check("exclude=5".equals(query(p)),"A Skip must survive reset() (world hop / relog / lost connection): "+query(p));
      // A client restart: a brand-new plugin over the same per-account store.
      EviLivePlugin restarted=skipPlugin(store,clock);
      check("exclude=5".equals(query(restarted)),"A Skip must survive a client restart: "+query(restarted));
      // Per account: another account sees nothing of it, and keeps its own.
      clock.set(1_000_000L+3_600_000L);
      store.profile="rsprofile.accountB";
      check("".equals(query(restarted)),"Another account must not inherit account A's skips: "+query(restarted));
      offer(restarted,6);
      call(restarted,"skipSuggestion");
      check("exclude=6".equals(query(restarted)),"Account B's own skip: "+query(restarted));
      check("5:15400000".equals(store.byProfile.get("rsprofile.accountA"))&&"6:19000000".equals(store.byProfile.get("rsprofile.accountB")),
        "Each account keeps its own list: "+store.byProfile);
      store.profile="rsprofile.accountA";
      check("exclude=5".equals(query(restarted)),"Back on account A its skip is still there: "+query(restarted));
      // Expiry, with the injected clock: still there one millisecond before four hours, gone at four.
      clock.set(15_400_000L-1);
      check("exclude=5".equals(query(restarted)),"One millisecond short of four hours the skip still applies");
      clock.set(15_400_000L);
      check("".equals(query(restarted)),"At four hours the skip must have expired: "+query(restarted));
      check(restarted.setAsideCount()==0,"...and drop out of the sidebar count");
      // Expired entries are dropped from storage at the next write, so the stored list cannot grow.
      offer(restarted,8);
      call(restarted,"skipSuggestion");
      check("8:29800000".equals(store.byProfile.get("rsprofile.accountA")),"The expired skip must be pruned on the next write: "+store.byProfile);
      // "Show skipped items again" forgets this account's skips and only this account's.
      call(restarted,"clearSkips");
      check("".equals(query(restarted))&&!store.byProfile.containsKey("rsprofile.accountA"),"Clearing must forget account A's skips: "+store.byProfile);
      check("6:19000000".equals(store.byProfile.get("rsprofile.accountB")),"...and leave account B's alone");
      // Block stays separate and permanent-by-bridge: it never lands in the four-hour store.
      offer(restarted,9);
      set(restarted,"gson",new Gson());
      call(restarted,"blockSuggestion");
      check(!store.byProfile.containsKey("rsprofile.accountA"),"Block must not be written as a four-hour Skip: "+store.byProfile);
      check(((java.util.Set<?>)get(restarted,"skippedItemIds")).contains(9),"Block still sets the item aside at once");
      // Logged out: no account known, so the press still applies -- for the session.
      store.profile=null;
      offer(restarted,11);
      call(restarted,"skipSuggestion");
      check(((java.util.Set<?>)get(restarted,"skippedItemIds")).contains(11),"With no account known, Skip must still apply, for the session");
    }
    // ------------------------------------------- 6. the Skip button's own words, as the player reads them
    {
      AtomicReference<EviLivePanel> ref=new AtomicReference<>();
      SwingUtilities.invokeAndWait(()->ref.set(new EviLivePanel(()->{},()->{},()->{},()->{},()->{},()->{},()->{})));
      EviLivePanel panel=ref.get();
      check("Set this suggestion aside for 4 hours on this account and check for the next-best one. Does not affect any offer you have already placed."
        .equals(EviLivePanel.plainTip(button(panel,"Skip").getToolTipText())),"The Skip tooltip must promise four hours on this account: "+button(panel,"Skip").getToolTipText());
      EviLivePlugin p=skipPlugin(new FakeStore(),new AtomicLong(1_000_000L));
      set(p,"panel",panel);
      offer(p,5);
      call(p,"skipSuggestion");edt();
      check("Skipped for 4 hours. Checking for the next suggestion...".equals(((JTextArea)get(panel,"suggestion")).getText()),
        "The line shown after a Skip must say four hours: "+((JTextArea)get(panel,"suggestion")).getText());
    }

    // --------------------------- 7. the PRODUCTION paths, through a real RuneLite ConfigManager
    // Everything above swaps in a writer or a store. This drives the code that ships:
    // the plugin's own SkipMemory store, and the config proxy RuneLite builds
    // from EviLiveConfig's annotations -- so a keyName typo, a wrong group or a profile guard that
    // reads another account would all fail here and nowhere else.
    {
      net.runelite.client.eventbus.EventBus bus=new net.runelite.client.eventbus.EventBus();
      ConfigManager cm=realConfigManager(bus);
      EviLiveConfig real=cm.getConfig(EviLiveConfig.class);
      check(real.includeMarketWide(),"Through RuneLite's own proxy, market-wide must be on for an untouched install");
      // An existing user: market-wide off stored under the RETIRED key, as an older plugin left them.
      cm.setConfiguration("evilive","includeMarketSuggestions","false");
      check(real.includeMarketWide(),"An old stored value must not reach the new key");
      EviLivePlugin plugin=new EviLivePlugin();
      set(plugin,"config",real);
      set(plugin,"configManager",cm);
      AtomicReference<EviLivePanel> ref=new AtomicReference<>();
      SwingUtilities.invokeAndWait(()->ref.set(new EviLivePanel(()->{},()->{},()->{},()->{},()->{},()->{},()->{})));
      EviLivePanel panel=ref.get();
      set(plugin,"panel",panel);
      bus.register(plugin);
      Map<String,String> q=params(query(plugin));
      check("1".equals(q.get("includeMarket")),"An existing user with the old toggle off must ask with market-wide on: "+q);
      // The plugin's OWN skip store over RuneLite's per-account configuration.
      Field key=ConfigManager.class.getDeclaredField("rsProfileKey");key.setAccessible(true);
      key.set(cm,"rsprofile.aaaa");
      set(plugin,"suggestionCache",new SuggestionCache());
      offer(plugin,5);
      long before=System.currentTimeMillis();
      call(plugin,"skipSuggestion");
      long after=System.currentTimeMillis();
      String stored=cm.getRSProfileConfiguration("evilive","skippedUntil");
      Map<Integer,Long> parsed=SkipMemory.parse(stored);
      check(parsed.size()==1&&parsed.containsKey(5),"The Skip must be stored in account aaaa's profile as item 5: "+stored);
      check(parsed.get(5)>=before+14_400_000L&&parsed.get(5)<=after+14_400_000L,"...expiring four hours after the press: "+stored);
      check(((java.util.Set<?>)get(plugin,"skippedItemIds")).isEmpty(),"With a profile known, the Skip must not fall back to the session set");
      check("5".equals(params(query(plugin)).get("exclude")),"The skipped item must be excluded: "+query(plugin));
      // Another account logs in: nothing of aaaa's shows.
      key.set(cm,"rsprofile.bbbb");
      check(!params(query(plugin)).containsKey("exclude"),"Account bbbb must not inherit aaaa's skip: "+query(plugin));
      check(cm.getRSProfileConfiguration("evilive","skippedUntil")==null,"bbbb's profile must hold nothing");
      // THE GUARD: a read or write addressed to a profile that is no longer the current one must do
      // nothing -- RuneLite's RS-profile calls always hit the CURRENT account, so without it a write
      // meant for aaaa would land in bbbb.
      SkipMemory.Store realStore=(SkipMemory.Store)get(get(plugin,"skipMemory"),"store");
      realStore.write("rsprofile.aaaa","7:1");
      check(cm.getRSProfileConfiguration("evilive","skippedUntil")==null,"A write for aaaa while bbbb is current must not land in bbbb: "+cm.getRSProfileConfiguration("evilive","skippedUntil"));
      key.set(cm,"rsprofile.aaaa");
      check(stored.equals(cm.getRSProfileConfiguration("evilive","skippedUntil")),"...nor change aaaa's own value: "+cm.getRSProfileConfiguration("evilive","skippedUntil"));
      boolean refused=false;
      try{realStore.read("rsprofile.bbbb");}catch(IllegalStateException e){refused=true;}
      check(refused,"A read for bbbb while aaaa is current must FAIL (never aaaa's list, and never \"nothing stored\", which would be cached)");
      check(stored.equals(realStore.read("rsprofile.aaaa")),"A read for the current profile returns its list");
      // "Show skipped items again" removes the key from aaaa's profile entirely.
      call(plugin,"clearSkips");
      check(cm.getRSProfileConfiguration("evilive","skippedUntil")==null,"Clearing must unset aaaa's stored skips: "+cm.getRSProfileConfiguration("evilive","skippedUntil"));
      // Logged out: RuneLite has no profile, so the press lasts the session.
      key.set(cm,null);
      offer(plugin,11);
      call(plugin,"skipSuggestion");
      check(((java.util.Set<?>)get(plugin,"skippedItemIds")).contains(11),"With no RuneLite profile, Skip must still apply, for the session");
      check(!nowhere.exists(),"The test ConfigManager must never write a file: "+nowhere);
    }

    // The stored format is read leniently: a damaged entry is dropped, never fatal.
    check(SkipMemory.parse("5:100,bad,7:x,:3,-1:5, 9 : 200 ").equals(Map.of(5,100L,9,200L)),"Lenient parse: "+SkipMemory.parse("5:100,bad,7:x,:3,-1:5, 9 : 200 "));
    check(SkipMemory.SKIP_MILLIS==14_400_000L,"A Skip lasts exactly four hours");

    noRiskLevels();

    System.out.println("PASS: market-wide on by default through Suggest from, never from the hidden or retired toggles; a Skip kept four hours per character, across reset and restart; an unfilled patient bid rests its item; the Skip button's words; the shipping stores through a real ConfigManager");
  }

  static EviLivePlugin withConfig(EviLiveConfig c)throws Exception {EviLivePlugin p=new EviLivePlugin();set(p,"config",c);return p;}

  /** What an untouched install sends: market-wide on, the 25% trade-size cap, nothing else. Recorded as a LITERAL
   *  (the request a default player's bridge has received since the 6 Oct keys), so the hidden levels are proven
   *  byte-identical for a default player rather than re-derived from the code under test. */
  static final String DEFAULT_QUERY="includeMarket=1&stackShare=25";

  /** A count written in digits or in words, either side of an odds phrase. */
  static final String ODDS_NUM="(?:\\d+|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|twenty|fifty|a\\s+hundred|hundred)";
  /** Matches odds in every form the 7 Oct 2026 rule covers -- no odds anywhere in the plugin, permanently (a FAQ
   *  explains them instead):
   *   - "N in M" / "N out of M", digits or words on either side, spaces or hyphens between, an optional "every"
   *     ("9 out of 10", "nine out of ten", "three in four", "one in every ten", "1-in-10");
   *   - a bare "1 in" / "1-in" ("roughly 1 in");
   *   - "1:N" written as a ratio ("1:10"), but not a ternary's "? 1 : 0" or a time like "11:30";
   *   - "N/M" or "N:M" followed by what the odds are OF ("1/10 trades lose", "3/4 times") -- a bare fraction such
   *     as Sizing's "1/24" stays legal, because it is arithmetic, not odds. */
  static final java.util.regex.Pattern ODDS=java.util.regex.Pattern.compile("(?i)"
    +"(?<![\\w.])"+ODDS_NUM+"[\\s-]*(?:in|out[\\s-]+of)[\\s-]*(?:every[\\s-]+)?"+ODDS_NUM+"(?!\\w)"
    +"|(?<![\\w.])1[\\s-]+in\\b"
    +"|(?<![\\w.:/?])1:(?:[2-9]|\\d{2,})(?![\\w.:])"
    +"|(?<![\\w./:])\\d+\\s*[/:]\\s*\\d+[\\s-]+(?:trades?|flips?|los\\w*|times|chances?|odds)\\b");

  /** Every file under the plugin's main source (and the Hub listing beside it) that carries odds text, as "file:line: text". */
  static List<String> oddsInSource(Filepath root)throws Exception {
    List<String> hits=new ArrayList<>();
    List<Filepath> files=new ArrayList<>(TestFiles.files(root,""));
    Filepath listing=root.isRoot()||root.getParent().isRoot()?null:root.getParent().getParent().joinSegment("runelite-plugin.properties");
    if(listing!=null&&listing.isFile())files.add(listing);
    for(Filepath f:files){
      List<String> lines=TestFiles.lines(f);
      for(int i=0;i<lines.size();i++)if(ODDS.matcher(lines.get(i)).find())hits.add(f+":"+(i+1)+": "+lines.get(i).trim());
    }
    return hits;
  }

  /** Whether a component would be drawn: it and every parent up to the sidebar itself are visible. */
  static boolean drawn(Component c,EviLivePanel panel){
    for(Component x=c;x!=null;x=x.getParent()){if(!x.isVisible())return false;if(x==panel)return true;}
    return false;
  }

  /** Settings no longer declared (31 Dec 2026), each with a stored value that would change the request if anything still read it. */
  static final Map<String,String> RETIRED=Map.of("riskLevelV2","HIGH","riskLevel","HIGH","forecastPolicy","SKIP","requireMarginAboveNoise","true","includeMarketSuggestions","false");

  /** 8. NO RISK LEVELS (hidden since 7 Oct 2026, taken out 31 Dec): nothing on screen, no odds anywhere, the request unchanged. */
  static void noRiskLevels()throws Exception {
    // (a) The sidebar as startUp() draws it.
    EviLivePlugin p=new EviLivePlugin();
    set(p,"config",new EviLiveConfig(){public MaxTradeShare maxTradeShare(){return MaxTradeShare.OFF;}});
    AtomicReference<EviLivePanel> ref=new AtomicReference<>();
    SwingUtilities.invokeAndWait(()->ref.set(p.buildPanel()));edt();
    EviLivePanel panel=ref.get();
    List<Component> all=new ArrayList<>();visit(panel,all);
    List<String> found=new ArrayList<>();
    int read=0;
    for(Component c:all){
      String text=c instanceof JButton?((JButton)c).getText():c instanceof javax.swing.JLabel?((javax.swing.JLabel)c).getText():c instanceof JTextArea?((JTextArea)c).getText():null;
      if(text==null)continue;
      read++;
      if(text.equals("Risk level")||text.equals("Low")||text.equals("Medium")||text.equals("High")||ODDS.matcher(text).find())found.add(c.getClass().getSimpleName()+" \""+text+"\"");
      if(c instanceof javax.swing.JComponent){String tip=EviLivePanel.plainTip(((javax.swing.JComponent)c).getToolTipText());if(tip!=null&&ODDS.matcher(tip).find())found.add("tooltip \""+tip+"\"");}
    }
    check(read>10,"The sidebar scan read only "+read+" texts");
    check(found.isEmpty(),"Nothing of the risk levels, and no odds, may be in the sidebar: "+found);

    // (b) No odds anywhere in the plugin's main source, permanently -- after the scan proves it catches them.
    for(String bad:new String[]{"Low (~1 in 10 lose)","Aims for about 1 in 4 losing.","EVI aims for about 1 in 6 at Medium","one in ten trades","9 out of 10 trades","roughly 1 in",
        "safe 9 out of 10 times","nine out of ten trades","three in four lose","Three In Four","one in every ten","1 in every 4","1-in-10","a 1-in-6 chance",
        "two-in-five","1/10 trades lose","3/4 times","1 / 4 lose","1:10","odds of 1:6","1:4 trades","twenty out of a hundred","nine out of every ten"})
      check(ODDS.matcher(bad).find(),"The odds scan must catch: "+bad);
    for(String good:new String[]{"Low","Mostly busy, high-volume items.","slots 60-62","v1.13.1 in 2026","Total 1,396,000 gp","item 4151 index 3",
        "VOLUME_SHARE_PER_HOUR, 1/24, as the same double.","return d > 0 ? 1 : d < 0 ? -1 : 0;","append(members?1:0)","int w=wide?1:2;","at 11:30 and 14:50",
        "none in stock","often in the list","x/2 + y","hours < 10 ? 1 : 0","a positive one in"})
      check(!ODDS.matcher(good).find(),"The odds scan must not flag: "+good);
    String mainSource=System.getProperty("evi.mainSource");
    check(mainSource!=null,"riskSkipTest must be given evi.mainSource (build.gradle), or the source scan reads nothing");
    Filepath root=TestFiles.rooted(mainSource);
    check(TestFiles.at(root,"java","com","evi","live","EviLivePlugin.java").isFile(),"The scan must be pointed at src/main: "+root);
    List<String> hits=oddsInSource(root);
    check(hits.isEmpty(),"No odds text (\"1 in X\") may appear anywhere in the plugin's main source: "+hits);

    // (c) The request: byte-identical to what a default player has always sent, and NO stored level changes it.
    check(DEFAULT_QUERY.equals(query(withConfig(new EviLiveConfig(){}))),"An untouched install must send exactly "+DEFAULT_QUERY+": "+query(withConfig(new EviLiveConfig(){})));
    // Through a REAL RuneLite ConfigManager holding a value for every retired setting: exactly a default player's request.
    ConfigManager cm=realConfigManager(new net.runelite.client.eventbus.EventBus());
    RETIRED.forEach((k,v)->cm.setConfiguration("evilive",k,v));
    EviLivePlugin plugin=withConfig(cm.getConfig(EviLiveConfig.class));
    set(plugin,"configManager",cm);
    check(DEFAULT_QUERY.equals(query(plugin)),"Stored values of retired settings must not reach the request: "+query(plugin));
    cm.setConfiguration("evilive","exitRiskCheck",ForecastHorizon.SIX_HOUR);
    check((DEFAULT_QUERY+"&forecast=6h&onForecast=warn").equals(query(plugin)),"The exit-risk check only ever warns, whatever an old choice says: "+query(plugin));
    check(!nowhere.exists(),"The test ConfigManager must never write a file: "+nowhere);
    System.out.println("PASS: no risk level in the sidebar or the settings, no odds in any label, tooltip or file under src/main, and no stored value of a retired setting changes the request");
  }
  static EviLiveConfig marketOnly(boolean newMarket) {
    return new EviLiveConfig(){
      public MaxTradeShare maxTradeShare(){return MaxTradeShare.OFF;}
      public boolean includeMarketWide(){return newMarket;}
      public SuggestionSource suggestionSource(){return SuggestionSource.MARKET_ONLY;}
    };
  }
  /** Drives the REAL pollSuggestion() against a bridge that answers 200 with nothing, and returns what
   *  the sidebar then says -- the message's wiring, not the pure function. */
  static String diagnosis(EviLiveConfig c)throws Exception {
    Method poll=EviLivePlugin.class.getDeclaredMethod("pollSuggestion",long.class);poll.setAccessible(true);
    EviLivePlugin p=new EviLivePlugin();
    set(p,"gson",new Gson());set(p,"config",c);
    set(p,"running",true);set(p,"lifecycle",1L);
    set(p,"suggestionCache",new SuggestionCache());
    set(p,"openItemPriceCache",new OpenItemPriceCache());
    AtomicReference<EviLivePanel> ref=new AtomicReference<>();
    SwingUtilities.invokeAndWait(()->ref.set(new EviLivePanel(()->{},()->{},()->{},()->{},()->{}, () -> { }, () -> { })));
    set(p,"panel",ref.get());
    set(p,"answers",(AnswerSource)q->"{\"suggestion\":null}");
    poll.invoke(p,1L);
    edt();
    return ((JTextArea)get(ref.get(),"suggestion")).getText();
  }
  /** A query string as a map, so a check names the parameter it means rather than the whole string. */
  static Map<String,String> params(String q) {
    Map<String,String> out=new HashMap<>();
    if(q==null||q.isEmpty())return out;
    for(String part:q.split("&")){int eq=part.indexOf('=');out.put(eq<0?part:part.substring(0,eq),eq<0?"":part.substring(eq+1));}
    return out;
  }
  /** Where the test ConfigManager's two ConfigData objects point. It never exists: ConfigData only
   *  READS its file in the constructor (a missing one is an empty config) and keeps every change in
   *  memory until RuneLite's own save, which nothing here calls. Section 7 asserts it stays absent. */
  static final Filepath nowhere=TestFiles.systemTemp().joinSegment("evi-riskskip-"+System.nanoTime()+"-never-written.properties");
  /** A REAL RuneLite ConfigManager (1.13.1), built without its injected constructor -- which wants a
   *  live client, a profile manager over ~/.runelite and a session manager. Allocated empty, then given
   *  only what setConfiguration / getConfiguration / the RS-profile calls / getConfig actually touch.
   *  Every method then runs RuneLite's own code. If a RuneLite update renames one of these private
   *  fields this fails loudly with NoSuchFieldException: re-read ConfigManager with javap and update
   *  the names here; do not delete the section, it is the only test of the shipping write paths. */
  static ConfigManager realConfigManager(net.runelite.client.eventbus.EventBus bus)throws Exception {
    check(!nowhere.exists(),"Test config path unexpectedly exists: "+nowhere);
    Class<?> unsafeClass=Class.forName("sun.misc.Unsafe");
    Field theUnsafe=unsafeClass.getDeclaredField("theUnsafe");theUnsafe.setAccessible(true);
    ConfigManager cm=(ConfigManager)unsafeClass.getMethod("allocateInstance",Class.class).invoke(theUnsafe.get(null),ConfigManager.class);
    Object file=TestFiles.asFile(nowhere); // ConfigData takes a java.io.File
    Constructor<?> data=Class.forName("net.runelite.client.config.ConfigData").getDeclaredConstructor(file.getClass());
    data.setAccessible(true);
    setField(cm,"configProfile",data.newInstance(file));
    setField(cm,"rsProfileConfigProfile",data.newInstance(file));
    setField(cm,"eventBus",bus);
    setField(cm,"serializers",new HashMap<>());
    Constructor<?> handler=Class.forName("net.runelite.client.config.ConfigInvocationHandler").getDeclaredConstructor(ConfigManager.class);
    handler.setAccessible(true);
    setField(cm,"handler",handler.newInstance(cm));
    return cm;
  }
  static void setField(ConfigManager cm,String name,Object value)throws Exception {
    Field f=ConfigManager.class.getDeclaredField(name);f.setAccessible(true);f.set(cm,value);
  }
}
