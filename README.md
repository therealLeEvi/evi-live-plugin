# EVI Live

**EVI works out what to flip on the Grand Exchange, and shows it to you while you trade.**

It tells you what to buy, how many, and at what price -- in the sidebar, and in the offer box itself -- and it keeps a
record of your own trades with the Grand Exchange tax worked out exactly, so you can see what you have actually made.

You place every trade yourself. EVI only ever shows you things.

Everything runs inside this plugin. There is nothing else to install.

---

## Getting started

1. **Install EVI Live from the Plugin Hub** and log in.
2. **Give it a few minutes the first time.** EVI downloads two weeks of public Grand Exchange price history from the
   OSRS Wiki before it suggests anything to buy. The sidebar shows how far it has got ("Loading price history: 140 of
   336 hours"). This takes about 16 to 21 minutes, once. Advice about offers you already have works from the first
   minute.
3. **That is it.** From then on EVI watches the offers you place and suggests trades. It gives useful suggestions with
   no history at all; your own trades simply give it more to go on.

If RuneLite was closed for a while, EVI fetches only the hours it missed when you next start it, which takes about a
minute after a day away.

---

## What you get

**A trade to make.** The sidebar shows one suggestion at a time by default: what to buy, how many, at what price, and
why. If you would rather run several positions at once, *Suggestions at once* lets you ask for more.

**A way to tell it what you did.** Under each suggestion is a row of five buttons:

- **Took it** -- you acted on this suggestion. This is what lets EVI measure whether following it actually made GP.
  Press again to take it back.
- **Mine** -- something you are holding was bought for your own use, not to flip. It stops being suggested and never
  counts toward profit.
- **Gone** -- something you are holding is no longer in your hands (used in-game, or sold while EVI was not running).
- **Skip** -- set this suggestion aside for 4 hours and show the next-best one.
- **Block** -- never suggest buying this item again on this character. Blocked items are listed under *Blocked items*
  in the sidebar, each with an Unblock button.

**The price, where you need it.** While a buy or sell box is open, EVI shows the price it suggests for that item.
Press **F8** (you can change this) and it types the number into the price or quantity box you already have open. You
still press Enter and click Confirm yourself.

**A check on your own offers.** EVI watches what you already have standing and tells you when one needs attention:
selling below what the stock cost you, the market moving away from your price, or an offer unlikely to fill in time.

**A price graph for any item you are trading.** Click one of your offers, a warning about it, or the name of a suggested
item (anything with a small arrow) to see its price over 6 hours, 24 hours or 7 days, with your own price drawn in. On
something you are selling it also shows what you paid and what the sale would make after tax. The *Ledger* tab lists your
own trades of that item and what each one made, and *Expand* opens it all in a larger window, together with the items
whose prices moved most over the last day. That list shows what has happened; it is not advice.

**A patient bid when a price is running high.** When an item trades well above its usual price, EVI suggests bidding its
usual price instead of chasing it, and says so on the card. A bid like that may not fill. A link under the card switches
to today's price if you would rather buy now.

**Suggestions sized to you.** EVI reads the coins in your inventory (platinum tokens included) and will not suggest a
trade you cannot afford, more of an item than the market is actually trading, or more than the Grand Exchange buy limit
allows. Coins in your bank are not counted, because EVI never reads your bank: carry the gold you want to flip with.

**A trade journal.** Every offer you place is recorded, matched buy to sell, with the Grand Exchange tax worked out
exactly. The sidebar shows your profit since you last pressed *Reset profit count*.

---

## The settings that matter most

All of these are in RuneLite's settings under EVI Live. The defaults are a sensible start.

| setting | default | what it does |
| --- | --- | --- |
| Minimum profit per trade | Auto | Skips suggestions predicted to make less than this. Auto scales with your cash. *No minimum (high risk)* also shows trades whose profit after tax is smaller than the tax itself, which a small price move can turn into a loss. |
| Trade pace | No preference | How long you will wait for one trade. Longer paces allow bigger, slower trades. *No preference* sizes trades as the shortest pace does, and advice that depends on how long you will wait stays quiet. |
| Max share of cash per trade | 25% of cash | The most of your cash one market-wide suggestion may use. |
| Suggestion focus | All items | Gear, bulk consumables and ammo, or everything. Sales are unaffected. |
| Suggestions at once | 1 | Up to 3 suggestions at a time, each using only the cash the earlier ones left. |
| Position sizing | Careful | *Bigger positions* buys more of thinly traded items. |
| Suggest from | Your history first | Your own history first (then the market), the best of both, the market only, or your history only (no market-wide suggestions). |
| Suggest selling idle inventory | Off | Also suggests selling valuable items in your inventory that EVI never saw you buy. |
| Show GE hints / Fill suggestion hotkey | On / F8 | The suggested number in the offer box, and the key that types it in. |
| Notify on offer warnings | Off | Uses RuneLite's notifier the first time EVI warns about one of your offers. |

---

## What EVI sends over the network

EVI downloads public Grand Exchange prices from the OSRS Wiki's price service (**prices.runescape.wiki**). **That is
the only internet address it contacts**, and it does so through RuneLite's own HTTP client. All of EVI's networking is
in one file, `WikiPriceClient.java`.

**What it fetches, and when**

- **The latest prices**, about once a minute, **only while you are logged in**. Each one is about 72 KB, so roughly
  4 MB for every hour you play.
- **One hour of price history each hour**, a few minutes after the hour closes (about 42 KB each). This happens
  whenever RuneLite is open, **logged in or not**.
- **Five-minute prices for the price graph**, one request every five minutes, **only while you are logged in**
  (about 18 KB each, so roughly 0.2 MB for every hour you play). They are only used to draw the 6-hour
  and 24-hour graphs; EVI's suggestions never read them. When you log in, EVI also fetches the five-minute periods it
  missed, up to 24 hours back: at most 288 requests, one at a time and at least 2.5 seconds apart, so a full day takes
  about 12 to 15 minutes and about 5 MB. This waits until the hourly history above is complete. You can switch all of
  it off under **Display and controls > Five-minute price graph**; the graphs then use hourly bars only.
- **The item list** (names and buy limits), once a day, also whenever RuneLite is open. It is kept on disk, so a
  restart does not fetch it again.
- **Catching up:** if RuneLite was closed for a while, EVI fetches the hours it missed, up to two weeks back, one
  request at a time and at least 2.5 seconds apart.
- **The first time**, that means the whole two weeks: 337 hourly requests, about 14 MB in total. **It takes about 16 to
  21 minutes** (2.5 seconds between requests sets a floor of 14 minutes; the Wiki's own answer time adds the rest).
  Until then EVI does not suggest buys, because it ranks them on the full two weeks.

Every one of these is an all-items request, **the same for every player**. EVI never asks the Wiki about a particular
item, so the Wiki cannot tell which items you are looking at. Opening a price graph makes no request of its own: the
graph is drawn from prices EVI has already stored. The larger window behind the graph's Expand button, and its Top
movers list, are drawn from the same stored prices and make no request either.

**What is sent, and what is not**

- The Wiki can see your IP address, as with any website you visit.
- Each request names EVI, its version and its public source page in the User-Agent header, which is what the Wiki asks
  of every program using its prices.
- **Nothing about you or your account is sent**: no name, no account, no offers, no trades, no gold amount.

---

## What EVI stores on your computer

Everything EVI keeps is in your RuneLite folder, under `.runelite/plugin-data/evi-flipping/`. EVI never sends any of it
anywhere.

| folder or file | what it holds |
| --- | --- |
| `journal/` | Your trade journal: the Grand Exchange offers you place (item, price, quantity, how much filled), one file per account. Accounts are told apart by a scrambled name, never your account name. |
| `prices/` | The price history from the Wiki: about 10 MB for the two weeks of hourly prices EVI keeps, plus about 4 MB for the last 24 hours of five-minute prices (only while the five-minute price graph is on). Older entries are deleted as new ones arrive. Also the cached item list. With two RuneLite clients open, the history is shared between them. |
| `suggestions/` | The suggestions EVI showed you and which ones you marked *Took it*, so it can check whether following them made GP. |
| `activity/` | A detailed local record, one file per account per month: each suggestion EVI showed and the prices it was looking at, what you did with it (skipped, blocked, took it, or filled it with the hotkey), each change to your offers, your cash stack at the time, and when you were logged in. It exists so EVI's suggestions can be measured and improved. Like everything here it stays on your computer and is never sent. Older months are compressed, nothing is deleted; you can delete the folder at any time and EVI works the same. |
| `identity-salt.txt` | The random value that scrambles account names. Keep it if you move the folder, or old journal files no longer match your accounts. |
| `import/` | Only if you use one of the two imports below. Files you put there yourself; EVI reads them and never changes them. |
| `share/` | Only if you press *Save my trade log...*: the trade log you chose to save (see below). |

Your settings, your *Block* list (one per character) and the *Reset profit count* time are kept with RuneLite's own
settings, like any plugin's.

EVI reads your Grand Exchange offers, your coin count, whether the world is members, and whether items it believes you
hold are in your inventory. It reads your whole inventory only if you switch on *Suggest selling idle inventory*. It
never reads your bank or your chat, and collects nothing about other players.

---

## Sharing your trade log (optional)

EVI can save a copy of your trade log as a file on your computer, and it does so only when you press *Save my trade
log...* at the bottom of the sidebar. **EVI never uploads it.** Nothing is sent anywhere unless you send the file
yourself.

- **What the file contains:** every Grand Exchange offer EVI saw (item, buy or sell, price, quantity, how much filled,
  when, and whether it was cancelled), EVI's suggested price when it suggested that item, and your finished flips with
  their profit or loss.
- **What it does not contain:** your account, your character name, your cash stack or your bank.
- **Times are exact**, because that is what makes the data useful. On a rarely traded item, someone watching that item
  could still recognise a trade by its time.
- **Where it is saved:** `.runelite/plugin-data/evi-flipping/share/`. It is a CSV file you can open and read in any
  spreadsheet program before deciding anything.

If you choose to share it: on the EVI Discord (**https://discord.gg/gFcEBHknVN**) go to **#share-your-log**, press
**Create Ticket**, and upload the file in the private channel that opens. Only you and the EVI team can see it.

*Not now* hides the invitation until the next EVI update.

---

## Bringing in trade history from another tracker

If another flipping tracker has a record of your finished trades, EVI can read it from a CSV file and use it to rank what
it suggests. This is off unless you switch it on, it reads a file on your own computer, and it makes no request to anyone.

1. **Switch it on.** In EVI's settings, under *Trade history*, tick *Import trade history from a file*, and log in to the
   game. EVI then makes an empty folder named `import` for your file.
2. **Open that folder.** You do not have to look for it. A card in EVI's sidebar, *IMPORT TRADE HISTORY*, has a
   *Copy folder location* link: click it, open any folder window, click its address bar, paste, and press Enter. (EVI
   copies the location for you to paste; it does not open the folder itself.) Or copy the line for your computer:
   - **Windows:** hold the Windows key and press R. A small *Run* box opens. Paste this line into it and press Enter:

     `%USERPROFILE%\.runelite\plugin-data\evi-flipping\import`
   - **Mac:** click the desktop, then hold Command and Shift and press G. Paste this line and press Return:

     `~/.runelite/plugin-data/evi-flipping/import`
   - **Linux:** open your file manager, press Ctrl and L, paste the Mac line above and press Enter.
3. **Put your file in it.** Export your finished trades from the other tracker as a CSV file and drag that file into the
   folder you just opened. (A spreadsheet works too: in Excel or Google Sheets choose *Save as* or *Download*, then CSV.)
4. **Review it.** Within a few seconds a card in EVI's sidebar names the file. Press *Review this file*. EVI shows how it
   read the columns, how many trades it would import for the character you are logged in as, and which rows it leaves
   out and why.
5. **Import.** Tick the box confirming that the profit column is after Grand Exchange tax, then press *Import*.

If the folder does not open in step 2, the setting is not on yet or you have not logged in since switching it on.

What to know:

- **Nothing is imported until you press Import.** While the setting is off, the folder is not even looked at.
- **One character at a time.** Rows that name another character are left out. Rows that name no character are imported
  only if you tick a second box saying they are all this character's. If the character was renamed since, list the old
  name in `import/preferences.json` as described [below](#i-renamed-my-character-and-the-trades-i-made-under-my-old-name-did-not-come-across); nothing is guessed from a name.
- **Nothing is guessed.** A row with no quantity, no buy or sell time, no cost, or an item name EVI does not recognise is
  left out and counted on the review screen. A file whose numbers could be read two ways is refused.
- **Imported trades are not profit.** They help EVI rank suggestions. The profit figure at the top still counts only
  trades EVI saw itself.
- **You can take an import back out.** The card shown after an import has *Take this import back out*, and while the
  setting is on a line at the bottom of the sidebar lists each import with *Take out*.
- **The same file twice adds nothing.** Each trade is taken once. If the other tracker ran beside EVI, a trade both of them
  recorded (same item and quantity, sold within two minutes of each other) is listed and counted once in the Ledger.

The file needs a heading row. EVI looks for an item column (*Item*, *Item name* or *Name*) and a profit column (*Profit*,
*Net profit* or *Profit after tax*), plus the quantity sold, the buy price or total cost, and the buy and sell times.
Times must carry a time zone, such as `2026-10-01T12:00:00Z`. If EVI cannot find a column, the card says which one and
which headings it understands.

---

## What it will never do

- **It never trades for you.** It never opens a menu, clicks a button, chooses an item, or confirms an offer. The
  hotkey fills in a number in a box you already opened -- the same thing RuneLite's own quantity buttons do.
- **It sends nothing about you anywhere.** The only network traffic is the public price downloads above.
- **It never promises a fill or a profit.** Every estimate is labelled as one, and when the data is too thin to say,
  EVI says so instead of guessing.

---

## Questions or problems

The [frequently asked questions](#frequently-asked-questions) are at the end of this page. There is a Discord for support: **https://discord.gg/gFcEBHknVN**

The source is here, so you can read exactly what EVI does: **https://github.com/therealLeEvi/evi-live-plugin**

---

## Frequently asked questions

### A fresh install says "Loading price history" and suggests no buys. Is it broken?

No. The first time EVI runs it downloads two weeks of hourly Grand Exchange prices from the OSRS Wiki: 337 requests,
spaced at least 2.5 seconds apart so EVI is a polite user of a free service. That takes about 16 to 21 minutes, once.

EVI ranks buys on the full two weeks, because a short window is easily fooled by one unusual day. So until the history
is complete it does not suggest buys at all. Everything else works from the first minute: advice about offers you
already have, sell reminders for what you hold, prices in the offer box, and the trade journal.

After that, EVI only fetches the hours it missed while RuneLite was closed. After a day away that takes about a
minute. If the Wiki does not answer for some hours, the sidebar says so and EVI asks again next time RuneLite starts.

### Why does EVI keep suggesting runes and other cheap bulk items?

Because they are what passes its checks most often. Every buy EVI suggests must:

- earn more than the Grand Exchange tax on the item, with margin to spare;
- trade often enough that you can actually get out again;
- fit within the item's buy limit and what the market trades in a typical hour.

Cheap items that trade in huge volumes clear all three easily. Each unit earns only a little, so the profit comes from
the quantity. Expensive gear often has a much bigger margin per item but trades too rarely to pass the second check,
and that check is there because an item you cannot sell is how GP gets stuck.

If you would rather not trade bulk, set *Suggestion focus* to *Gear*, or raise *Minimum profit per trade*. A longer *Trade
pace* changes the picks too, because EVI then sizes a trade over a longer window.

### All my Grand Exchange slots are full and EVI suggests nothing to buy.

That is deliberate. With every slot in use there is nowhere to place another offer, so EVI does not rank buys at all;
it says so in the sidebar rather than pretending nothing was good enough. If some offers have finished, collecting
them frees a slot.

EVI also holds back a new buy when your free slots are needed to sell stock you are holding with no sell offer placed.
Place those sells and suggestions resume. Filling every slot with purchases and leaving stock with no way out is how
capital gets stuck.

### I have plenty of gold, but EVI suggests tiny trades or nothing at all.

EVI sizes every suggestion to the coins in your inventory, platinum tokens included. It never reads your bank, so gold
you have banked does not exist as far as EVI can tell: with a few thousand coins on you it suggests trades a few
thousand coins can pay for, and with none it suggests no buy.

Withdraw the gold you want to flip with and carry it. *Max share of cash per trade* then decides how much of it one
suggestion may use.

### I am on a Deadman, seasonal or beta world and EVI shows "PRICES DO NOT APPLY HERE".

Those worlds have a Grand Exchange of their own, with their own prices. The prices EVI downloads are the main game's,
so on such a world it gives no suggestions and shows no price, neither in the offer box nor in a graph: a main-game price
there would simply be wrong. Your trades on that world are still recorded, kept apart from your main-game trades.

### The card says "PATIENT BID" and shows a price below what the item trades at. Why?

Because the item is trading well above its own usual price. EVI compares the current price with where the item traded
over the last two weeks; when it sits far above that, the price often falls back, and across the market buys made that
far up have lost GP more often than buys near the usual price.

So instead of the current price, the card leads with a bid at the item's usual price, and the hotkey types that number.
**A bid like this may not fill.** It is an offer waiting for the price to come back, and often it does not come back in
time: leave it up for up to a day, and cancel it if you need the slot. No sell price is shown yet, because what the
item sells for is only known once you hold it.

If you would rather buy right away, press *Buy now at ... instead* under the card. The card, the price in the offer
box and the hotkey then use the current price, and the warning about the high price is shown again. *Bid ... instead*
takes you back.

While the item is still running high, EVI does not tell you such a bid is "priced under market": it is under the market on
purpose. Once the price has come part of the way back, that ordinary line can appear again.

If the bid ends without buying anything after standing for an hour or more, EVI sets that item aside for a day, so the same
bid does not come straight back. Cancel it sooner, for instance to correct the quantity, and nothing is set aside.

### What do the words EVI uses mean?

- **Break-even** -- the lowest price you can sell at and get back what the stock cost you, after the Grand Exchange tax.
  Selling below it is a loss.
- **Margin** -- what is left between the buy price and the sell price once the tax is paid.
- **Buy limit** -- the most of one item the Grand Exchange lets an account buy in four hours.
- **Relist** -- cancel a sell offer and place it again at another price.
- **Thinly traded** -- few of the item change hands in an hour, so an offer can stand for a long time and the price
  shown rests on only a few trades.
- **Typical high** -- the price sellers usually got for the item over the last day, as opposed to the single latest
  trade.
- **Skip** and **Block** -- Skip sets one suggestion aside for 4 hours; Block stops buy suggestions for that item on
  that character until you unblock it.

### What do the buttons under a suggestion do?

- **Took it** -- you acted on this suggestion. EVI records it on your computer so it can measure whether following its
  suggestions actually made GP. Press again to take it back.
- **Mine** -- for something you are holding: it was bought for your own use, not to flip. EVI stops suggesting you sell
  it and it never counts toward profit. Only that purchase is affected; buying the item again later is not.
- **Gone** -- for something you are holding but no longer have: used in-game, or sold while EVI was not running. EVI
  closes that purchase. Whatever part of it EVI saw sold still counts toward profit.
- **Skip** -- set this suggestion aside for 4 hours and show the next-best one. Offers you have already placed are not
  affected.
- **Block** -- never suggest buying this item again on this character.

Block only stops BUY suggestions. If you already hold some of the item, EVI still reminds you to sell it, because going
quiet about stock you own is how GP ends up stuck.

### I blocked an item on one character and my other character still gets it suggested.

That is by design: blocks are kept per character, because what one account wants to trade is often not what another
does. Each character's blocked items are listed under *Blocked items* in the sidebar, each with an Unblock button, and
that list shows the character you are logged in as.

Before you log in, EVI uses the list of the character you were last logged in as, so a blocked item does not flash up
on the login screen. The list itself is hidden until you log in, so nothing can be unblocked on the wrong character.

If you imported blocks from an older EVI version, they were added to every character once. Unblocking an imported item
on one character does not bring it back on another.

### Why does EVI say only one thing about each of my sell offers?

Because two pieces of advice about the same offer can contradict each other, and the wrong one can cost GP. For each
sell offer EVI picks one sentence:

- if its relist advice has something to say (your price has drifted from the market, or the offer has stood for a good part of
  your trade pace without filling), that is the sentence you see;
- if the market is below what the stock cost you, EVI will **not** tell you to "take the current price", because that
  locks in a loss. Once the offer has stood for 15 minutes, the relist advice names the loss plainly so you can decide;
- otherwise, when the market has moved more than 5% from your price, EVI points that out.

Buy offers are unaffected.

### What are the price graphs drawn from? Does opening one tell anyone what I am looking at?

No. Click one of your offers, a warning about it (anything with a small arrow), or the name of a suggested item, and the sidebar shows that item's price graph. It is
drawn from prices EVI has already downloaded and stored: hourly prices for the 7-day view, five-minute prices for the
6-hour and 24-hour views. Opening a graph sends nothing. The downloads behind it are the same all-items requests for
every player.

The five-minute prices are fetched only while you are logged in, and you can switch them off under **Display and
controls > Five-minute price graph**. With it off, every view uses hourly bars.

For one of your own sell offers, the view also says what you paid for each, your break-even, what the units sold so far
made, and what the rest would make at your asking price, all after tax. That last figure only comes true if they sell at
that price. If EVI has no purchase on record for all of the units, it says so and works out no profit. When you hold
the item from several purchases, the units you list are counted against your oldest purchase first, the same order the
Ledger uses; if those purchases were at different prices, no single break-even is shown.

Two things EVI cannot know, and says: when an earlier sell offer for those units ended while EVI was not watching (sold on
another client, for example), it cannot tell which are still yours and works out no profit; and when a sell offer was placed
while EVI was not watching, its sale will not count in the Ledger or the profit line.

The same view has a **Ledger** tab: your own trades of that item on the character you are logged in as, marked on a
seven-day graph, totalled, and listed newest first. It is read from the trade record EVI already keeps on your computer
(and any history you imported). Nothing is sent, and another character's trades are never mixed in.

The **Expand** button in that view opens the same item in a larger window: a bigger graph, the Ledger as a table, and a
third tab, **Top movers**. Top movers lists the items whose prices moved most over the last 24 hours, up and down. It is
worked out on your computer from the hourly prices EVI has already stored for every item, so it makes no request either.
Under each name it also says how far what buyers paid and what sellers took moved on their own: when only one of the two
moved, a few odd trades may be behind it.
It shows what moved; it is not a forecast and not advice to buy or sell.

A graph shows what was traded. It does not predict anything: there is no forecast line, on purpose.

### Does EVI send anything about me?

No. The only network traffic is public price downloads from the OSRS Wiki (prices.runescape.wiki): the same all-items
requests for every player, with nothing about you, your account, your offers or your gold. The Wiki can see your IP
address, as with any website. The README has the full list of what is fetched and when.

### Why does EVI ask me to share my trade log?

Real offers from many players are the only way to check and improve how well EVI predicts whether an offer will fill.
One player's offers are not enough. Sharing is entirely voluntary: press *Not now* and the invitation stays away until
the next EVI update. The README's "Sharing your trade log" section lists exactly what the file holds.

### Does EVI send my trades anywhere?

No. *Save my trade log...* only saves a file on your computer, in `.runelite/plugin-data/evi-flipping/share/`. It stays
there unless you upload it yourself.

### What is the `activity` folder?

A detailed record EVI keeps on your computer, one file per account per month: each suggestion it showed and the prices
it was looking at, what you did with it, each change to your Grand Exchange offers, your cash stack at the time, and when
you were logged in. It is there so suggestions can be measured against what actually happened. EVI never sends it
anywhere and never reads it to decide a suggestion. You can delete the folder whenever you like.

### Where is my data, and how do I move it to another computer?

Everything is in `.runelite/plugin-data/evi-flipping/` in your RuneLite folder. Copy the whole folder, including
`identity-salt.txt`, which is what lets EVI recognise your accounts in its journal. Your settings and blocked items are
kept with RuneLite's own settings.

### I used EVI before version 4.0.0. What changed in my settings?

Your settings carry over, with two exceptions:

- **Exit-risk check** now offers only *Off* and *~6 hours* (the ~1 hour and Overnight choices gave no forecast and are
  gone). It starts at *Off* for everyone, so if you used it, switch it on again under *Safety checks*.
- **Suggestion focus** no longer has *Same as scanner*. If it was set to that, it is now *All items*, which is what it
  meant without the scanner. *Gear* and *Bulk* are kept.

EVI now keeps its files in `.runelite/plugin-data/evi-flipping/`. Earlier versions used
`.runelite/plugin-data/evi-live/`, which held only the old pairing key; nothing there is needed any more, and you can
delete that folder.

### I used an older EVI with a companion app. Can I keep my history?

History you already brought over with version 4.0 stays. Versions from 4.1.0 no longer copy it from the companion app.

### Can EVI use my trade history from another flipping tracker?

Yes, from a CSV file, and only if you switch it on. Switch on *Import trade history from a file*, drag the file into
EVI's `import` folder, and review it in the sidebar before anything is imported. The README's "Bringing in trade history
from another tracker" section has the five steps, including a line you can copy and paste to open the right folder
without looking for it. The file is read on your computer; EVI makes no request for it and sends nothing.

Imported trades help EVI rank what it suggests. They never count toward the profit figure, and you can take an import
back out at any time.

### I put a file in the import folder and EVI says it could not read it.

The card says what is missing. The usual causes:

- **It is a spreadsheet, not a CSV.** Save it as CSV from Excel or Google Sheets.
- **EVI could not find the item or the profit column.** Rename the heading to one the card lists, save, and EVI reads the
  file again on its own.
- **A number could be read two ways.** In some files `1.234` means one thousand two hundred and thirty-four, in others a
  fraction. EVI does not guess: save the file with whole numbers and no thousands separators.
- **The times carry no time zone.** Those rows are left out, because EVI cannot know when the trade happened.

### I renamed my character, and the trades I made under my old name did not come across.

When you import a CSV from another tracker, each character takes only the rows under its own name. If the file has your old
name, list it in `import/preferences.json`, mapped to your current name: `{"oldNames": {"OldName": "Current Name"}}`
(one entry per old name). Rows under a listed old name are then offered to the character that holds the current name.
Nothing is ever guessed: an old name only counts when you list it. You can add it afterwards and review the file again.

## License

BSD 2-Clause. See `LICENSE`.
