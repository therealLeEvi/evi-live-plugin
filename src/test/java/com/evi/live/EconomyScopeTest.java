package com.evi.live;
import com.google.gson.Gson;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicInteger;
import net.runelite.api.WorldType;

public final class EconomyScopeTest {
  public static void main(String[] args) throws Exception {
    if(!EconomyScope.of(EnumSet.noneOf(WorldType.class)).isEmpty())throw new AssertionError("Free worlds share ordinary economy");
    if(!EconomyScope.of(EnumSet.of(WorldType.MEMBERS,WorldType.PVP,WorldType.HIGH_RISK)).isEmpty())throw new AssertionError("Ordinary world flags must not split account history");
    for(WorldType type:new WorldType[]{WorldType.DEADMAN,WorldType.SEASONAL,WorldType.FRESH_START_WORLD,WorldType.BETA_WORLD,WorldType.NOSAVE_MODE,WorldType.TOURNAMENT_WORLD}) {
      if(EconomyScope.of(EnumSet.of(type,WorldType.MEMBERS)).isEmpty())throw new AssertionError("Special economy merged into main: "+type);
    }
    if(EconomyScope.of(EnumSet.of(WorldType.DEADMAN)).equals(EconomyScope.of(EnumSet.of(WorldType.DEADMAN,WorldType.SEASONAL))))throw new AssertionError("Seasonal and permanent modes must remain separate");
    if(EconomyScope.of(null).isEmpty())throw new AssertionError("Unknown world is not ordinary economy");
    System.out.println("PASS: ordinary-world identity continuity and special-economy separation");
    separatePrices();
    gateWiring();
    views();
    System.out.println("PASS: a world with its own Grand Exchange gets no suggestion and no price (named worlds only; ordinary, unknown and unrecognised worlds are still asked; the real poll never reaches the engine there)");
  }

  /** Which worlds count as having prices of their own: the named ones, alone or beside ordinary flags, and nothing else. */
  static void separatePrices() {
    for(WorldType type:new WorldType[]{WorldType.DEADMAN,WorldType.SEASONAL,WorldType.TOURNAMENT_WORLD,WorldType.FRESH_START_WORLD,
        WorldType.BETA_WORLD,WorldType.NOSAVE_MODE,WorldType.QUEST_SPEEDRUNNING}) {
      if(!EconomyScope.separate(EnumSet.of(type)))throw new AssertionError("Its own Grand Exchange, yet not called separate: "+type);
      if(!EconomyScope.separate(EnumSet.of(type,WorldType.MEMBERS,WorldType.PVP)))throw new AssertionError("Ordinary flags beside it must not hide it: "+type);
    }
    if(EconomyScope.separate(EnumSet.noneOf(WorldType.class)))throw new AssertionError("A free ordinary world is the main game");
    for(WorldType type:new WorldType[]{WorldType.MEMBERS,WorldType.PVP,WorldType.BOUNTY,WorldType.HIGH_RISK,WorldType.SKILL_TOTAL,
        WorldType.PVP_ARENA,WorldType.LAST_MAN_STANDING})
      if(EconomyScope.separate(EnumSet.of(type)))throw new AssertionError("A main-game world must keep its suggestions: "+type);
    if(EconomyScope.separate(null))throw new AssertionError("An unknown world is not called separate: EVI must not go quiet on a reading it does not have");
    EviLivePanel.State st=EviLivePlugin.otherEconomyState();
    if(!EviLivePlugin.STATE_OTHER_ECONOMY.equals(st.label)||st.warn)throw new AssertionError("Another economy is a plain state, not a fault");
    if(st.body==null||!st.body.contains("own Grand Exchange prices")||!st.body.contains("still recorded"))throw new AssertionError("The sentence must say why, and that trades are still recorded: "+st.body);
  }

  /** Drives the REAL pollSuggestion(): on a separate world whatever answers the poll is never asked; on an ordinary one it is.
   *  The answering field differs between the two source trees (transport / answers), so it is found by name. */
  static void gateWiring() throws Exception {
    if(asked(true)!=0)throw new AssertionError("On a world with its own prices the poll must ask nothing");
    if(asked(false)<1)throw new AssertionError("Baseline: on an ordinary world the poll must still ask (otherwise the check above proves nothing)");
  }

  /** What else could show a main-game price there, or the last character's trades: the further cards, the item view, Top movers. */
  static void views() throws Exception {
    EviLivePlugin p=new EviLivePlugin();
    EviLivePanel panel=EviLivePatientBidTest.panel();
    set(p,"gson",new Gson());set(p,"config",new EviLiveConfig(){});set(p,"panel",panel);
    set(p,"running",true);set(p,"lifecycle",1L);set(p,"separateEconomy",true);
    set(p,"suggestionCache",new SuggestionCache());set(p,"openItemPriceCache",new OpenItemPriceCache());
    panel.alsoSuggested(java.util.Arrays.asList(EviLivePatientBidTest.parse(false)),true);
    edt();
    must(drawn(panel,"Dragon bones"),"Baseline: a further card is drawn");
    Method poll=EviLivePlugin.class.getDeclaredMethod("pollSuggestion",long.class);poll.setAccessible(true);
    poll.invoke(p,1L);edt();
    must(!drawn(panel,"Dragon bones"),"A further card drawn before the world was known must not stay on a world with its own prices");
    must(drawn(panel,EviLivePlugin.STATE_OTHER_ECONOMY),"and the main card says why");
    ItemView.Target t=new ItemView.Target(536,"Dragon bones",null,"Your ask",2300,null,0,null);
    p.openItemView(t);edt();
    must(EviLivePlugin.OTHER_ECONOMY_GRAPH.equals(panel.itemView.data().problem),"The item view draws no main-game price there");
    must(panel.itemView.ledger()!=null,"but its Ledger still answers");
    p.openMovers();edt();
    Field f=ExpandView.class.getDeclaredField("movers");f.setAccessible(true);
    must(EviLivePlugin.OTHER_ECONOMY_GRAPH.equals(((TopMovers)f.get(panel.expandView)).problem),"nor does Top movers list any");
    // another character: the views let go; the same one back after a hop: they stay
    set(p,"separateEconomy",false);
    p.viewsFor("acct-a");edt();
    p.openItemView(t);edt();
    javax.swing.SwingUtilities.invokeAndWait(panel::fillExpand);
    p.viewsFor("acct-a");edt();
    must(panel.itemOpen()&&panel.itemView.target()!=null,"The same character again keeps its view");
    p.viewsFor("acct-b");edt();
    must(!panel.itemOpen()&&panel.itemView.target()==null&&panel.itemView.ledger()==null&&panel.expandView.target()==null,"Another character finds neither view holding the last one's item");
    p.openItemView(t);edt();
    p.viewsFor(null);edt();
    must(!panel.itemOpen(),"Logging out closes it too");
    // a trade record still being read for the last character is dropped, even for the same item
    javax.swing.SwingUtilities.invokeAndWait(()->panel.showItemNow(t));
    com.evi.live.journal.PluginJournal j=com.evi.live.journal.HistoryImportTest.journal(com.evi.live.journal.HistoryImportTest.tempRoot(),new java.util.concurrent.atomic.AtomicLong(com.evi.live.journal.HistoryImportTest.NOW));
    String acct=com.evi.live.journal.HistoryImportTest.A;
    EviLivePlugin.loadLedger(panel,536,acct,j,null,com.evi.live.journal.HistoryImportTest.NOW,()->false);
    j.read(0L,(state,offers)->0).get(30,java.util.concurrent.TimeUnit.SECONDS);edt();
    must(panel.itemView.ledger()==null,"A record read for the last character must not reach a view opened since");
    EviLivePlugin.loadLedger(panel,536,acct,j,null,com.evi.live.journal.HistoryImportTest.NOW);
    j.read(0L,(state,offers)->0).get(30,java.util.concurrent.TimeUnit.SECONDS);edt();
    must(panel.itemView.ledger()!=null,"Baseline: one that is still wanted does");
    j.shutdown();
    System.out.println("PASS: no main-game price in the further cards, the item view or Top movers on such a world; the item views let go of the last character's trades");
  }
  static void edt() throws Exception { javax.swing.SwingUtilities.invokeAndWait(()->{}); }
  static void must(boolean ok,String what){if(!ok)throw new AssertionError(what);}
  static boolean drawn(EviLivePanel panel,String part) throws Exception {
    java.util.List<String> all=new java.util.ArrayList<>();
    javax.swing.SwingUtilities.invokeAndWait(()->EviLivePatientBidTest.texts(panel,all,new java.util.ArrayList<>()));
    return EviLivePatientBidTest.any(all,part);
  }

  static int asked(boolean separate) throws Exception {
    Method poll=EviLivePlugin.class.getDeclaredMethod("pollSuggestion",long.class);poll.setAccessible(true);
    EviLivePlugin p=new EviLivePlugin();
    set(p,"gson",new Gson());set(p,"config",new EviLiveConfig(){});
    set(p,"running",true);set(p,"lifecycle",1L);
    set(p,"suggestionCache",new SuggestionCache());
    set(p,"openItemPriceCache",new OpenItemPriceCache());
    set(p,"separateEconomy",separate);
    Field source=field("answers");
    if(source==null){source=field("transport");set(p,"pluginKey","abcdef0123456789".repeat(4));}
    if(source==null)throw new AssertionError("The plugin no longer has a field that answers the poll: update this test");
    AtomicInteger gets=new AtomicInteger();
    Object proxy=Proxy.newProxyInstance(EconomyScopeTest.class.getClassLoader(),new Class<?>[]{source.getType()},(self,m,a)->{
      if("get".equals(m.getName())){gets.incrementAndGet();return null;}
      Class<?> r=m.getReturnType();
      if(r==int.class)return 0;
      if(r==long.class)return 0L;
      if(r==boolean.class)return false;
      return null;
    });
    source.setAccessible(true);source.set(p,proxy);
    poll.invoke(p,1L);
    return gets.get();
  }
  static Field field(String name){try{return EviLivePlugin.class.getDeclaredField(name);}catch(NoSuchFieldException e){return null;}}
  static void set(Object o,String name,Object v)throws Exception{Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);f.set(o,v);}
}
