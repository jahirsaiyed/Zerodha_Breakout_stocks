import { B, Bullets, Callout, DataTable, GuideLink, P, Section, Shot, Steps, Ui } from '../blocks'

export function Signals() {
  return (
    <>
      <Section id="overview" title="The master list of ideas">
        <P>The Signals page lists trade ideas from every source, with live prices and a rank showing which are most
          attractive right now.</P>
        <Shot name="signals" alt="Signals page" width={1600} height={803}
              caption="Signals: a ranked list from the Google Sheet, Instagram and manual entry." />
      </Section>

      <Section id="sources" title="Where signals come from">
        <DataTable head={['Source', 'How it arrives']} rows={[
          ['Google Sheet', <>The shared signal sheet syncs every 15 minutes in market hours and at 4:00 PM. Click <Ui>Sync Now</Ui> to pull it immediately.</>],
          ['Instagram', <>Setups read from Instagram charts by Breakout Desk and imported on the Instagram page (see <GuideLink to="instagram">Instagram signals</GuideLink>).</>],
          ['Manual', <>Click <Ui>+ Add Signal</Ui> and enter symbol, entry, stop loss, target, SL basis and notes.</>],
        ]} />
      </Section>

      <Section id="columns" title="Reading the table">
        <DataTable head={['Column', 'Meaning']} rows={[
          ['# (rank)', <>The app's score — best entries with the best R:R first. Sort with <Ui>Best rank</Ui>.</>],
          ['Entry / Stop loss / Target', 'The trade plan. Entry must be above the stop loss; the target above entry.'],
          ['SL basis', 'DAILY, HOURLY or WEEKLY — which candle close triggers the stop loss.'],
          ['LTP / VS ENTRY', 'Live price and distance from entry. Red = below entry, amber = 0–5% above, green = more than 5% above.'],
          ['Upside, R:R', 'Percentage to the target, and the reward-to-risk ratio.'],
          ['Stop · Entry · Target bar', 'Where the price sits between the stop (red) and the target (green).'],
          ['Status', 'Active, Ordered (a position exists), Expired or Cancelled.'],
        ]} />
        <P>Filters at the top show active and/or closed signals, one source or one SL basis, and sort by rank, newest
          or upside. <Ui>Customize</Ui> picks which columns appear.</P>
      </Section>

      <Section id="actions" title="Actions on each row">
        <DataTable head={['Button', 'What it does', 'Needs Zerodha?']} rows={[
          ['Trade', 'Shows a preview (quantity, cost, risk) and places a buy order now.', 'Yes'],
          ['Record Manual', 'Records a trade you already made in Kite. No order is sent.', 'No'],
          ['Edit', 'Change entry, stop, target or notes (until a position is opened).', 'No'],
          ['Cancel', 'Retire the signal so it is never traded.', 'No'],
        ]} />
        <Callout title="Shared list">
          Signals and Instagram setups are a <B>shared list</B> that every user of this Breakout installation sees.
          Your positions, orders, history and settings are <B>private to you</B>. Don't put personal information in
          signal notes.
        </Callout>
      </Section>
    </>
  )
}

export function Instagram() {
  return (
    <>
      <Section id="what" title="Chart setups, turned into signals">
        <P>Many breakout ideas are shared as chart posts on Instagram. A companion tool, Breakout Desk, reads those
          charts and extracts the entry, stop and target. Breakout lets you review the setups and turn the good ones
          into signals.</P>
        <Shot name="instagram" alt="Instagram signals page" width={1600} height={832}
              caption="Instagram: setups imported from Breakout Desk, with live prices and R:R." />
      </Section>

      <Section id="how" title="How it works">
        <Steps items={[
          <><B>Export.</B> In Breakout Desk, use <Ui>Export JSON</Ui> to save the latest setups as a file.</>,
          <><B>Import.</B> In Breakout open <Ui>Instagram</Ui> and click <Ui>Import export file</Ui>. Setups are added
            or updated, and the <B>Last imported</B> card shows when. Only chart levels are imported — no Instagram
            login, usernames or followers.</>,
          <><B>Review.</B> Each row shows the date, symbol, timeframe (D = daily, W = weekly), entry, current price
            and % move, stop, target, upside and R:R. The stop basis follows the timeframe (DCB = daily close basis,
            WCB = weekly close basis).</>,
          <><B>Add to signals.</B> Tick the rows you like and click <Ui>Add to signals</Ui>. They appear on the
            Signals page with the <i>Instagram</i> badge, and the row here shows <B>In signals</B>.</>,
        ]} />
      </Section>

      <Section id="automation" title="Automation options">
        <P>Both live in <Ui>Settings → Trading → Automation &amp; Alerts</Ui>.</P>
        <DataTable head={['Setting', 'Default', 'What it does']} rows={[
          ['Auto-add Instagram setups to signals', 'Off',
            'Every night at 2:30 AM IST, new setups from the last 7 days are added to Signals — one per stock, skipping stocks that already have an active signal. Telegram tells you what was added.'],
          ['Auto-trade Instagram signals', 'On',
            <>When on, Instagram signals are traded automatically like Sheet signals. When off, the automatic loop skips them — you can still click <Ui>Trade</Ui> or <Ui>Record Manual</Ui>.</>],
        ]} />
        <Callout title="Tip" tone="warn">
          Instagram setups are someone else's chart reading, extracted automatically. Check the levels against the
          chart before trading them. <Ui>History → Performance by source</Ui> shows whether Instagram ideas are
          working for you before you switch on auto-trade.
        </Callout>
      </Section>
    </>
  )
}

export function Positions() {
  return (
    <>
      <Section id="overview" title="Your open trades">
        <Shot name="positions" alt="Positions page" width={1600} height={811}
              caption="Positions: live P&L, distance to stop, and Adjust Qty / Close on every row." />
        <P>The summary cards show active positions, total invested, unrealised P&amp;L, <B>Lost if all stops hit</B>
          {' '}(your total risk right now) and how many positions are within 2% of their stop. The <B>Active</B> tab lists
          positions you hold; <B>Pending</B> lists buy orders waiting to fill, which you can cancel there.</P>
      </Section>

      <Section id="actions" title="What you can do">
        <DataTable head={['Action', 'Live (sends an order to Zerodha)', 'Record only (no order)']} rows={[
          ['Close', 'Market sell of the whole position now.', "You already sold in Kite: enter the exit price and it's closed as Manual Exit."],
          ['Adjust Qty', 'Buy more or sell part at market.', 'Record that you added or trimmed in Kite.'],
          ['Record Manual Trade', '—', 'Add a position you bought outside Breakout, with its own entry, stop and target.'],
        ]} />
        <Callout title="Sold in Kite directly?" tone="warn">
          Always use <Ui>Close</Ui> → <B>record only</B>. A live close would be rejected by Zerodha (“insufficient
          holdings”) and the position would stay open in Breakout.
        </Callout>
      </Section>

      <Section id="partial" title="Partial profit booking">
        <P>If it's switched on in Settings, when the target is hit Breakout sells only your chosen percentage
          (for example 50%) and moves the stop loss on the rest up to your average buy price. The remainder can keep
          running without turning into a loss.</P>
      </Section>

      <Section id="near-stop" title="Near-stop alerts">
        <P>With Zerodha connected and Telegram set up, you get a message when an open position trades within 2% of
          its stop — at most once a day per position. The Dashboard's <B>Needs attention</B> panel shows the same
          warnings.</P>
      </Section>
    </>
  )
}

export function DashboardOrdersHistory() {
  return (
    <>
      <Section id="dashboard" title="Dashboard">
        <P>Your home page: unrealised and realised P&amp;L, the number of active positions, a <B>Needs attention</B>
          {' '}list (positions below or near their stop) and your active positions with a small stop-entry-target bar.
          The badge at the top right shows whether Zerodha is connected; the sidebar shows whether NSE is open and
          when the next trading run is.</P>
        <Shot name="dashboard" alt="Dashboard page" width={1600} height={808}
              caption="Dashboard: P&L at a glance and what needs your attention." />
      </Section>

      <Section id="orders" title="Orders">
        <P>Every entry and exit order, newest first: type (Entry, Exit – Target, Exit – SL, Exit – Manual), kind
          (LIMIT, MARKET, or MANUAL for record-only), quantity, price, status (Pending, Filled, Cancelled, Rejected)
          and the Zerodha order ID, so you can match it in Kite.</P>
        <Shot name="orders" alt="Orders page" width={1600} height={820}
              caption="Orders: the full record of what was sent to Zerodha." />
      </Section>

      <Section id="history" title="History">
        <P>All closed trades and how they ended: realised P&amp;L, win rate, average win vs loss, profit factor,
          <B> Performance by source</B> (Sheet, Instagram, Manual), a cumulative P&amp;L chart and a filterable table.
          {' '}<Ui>Export CSV</Ui> downloads your trades for your own records or tax working.</P>
        <Shot name="history" alt="History page" width={1600} height={817}
              caption="History: are your trades — and each signal source — actually working?" />
      </Section>
    </>
  )
}

export function Settings() {
  return (
    <>
      <Section id="overview" title="Overview">
        <P>Available margin, positions used against your maximum, and open P&amp;L, plus the two master switches —
          {' '}<Ui>Pause Trading</Ui> and <Ui>Pause Signal Evaluation</Ui>. They take effect immediately.</P>
        <Shot name="settings_overview" alt="Settings, Overview tab" width={1600} height={891}
              caption="Settings → Overview: account snapshot and master switches." />
      </Section>

      <Section id="trading" title="Trading">
        <DataTable head={['Setting', 'What it controls']} rows={[
          ['Max Positions', 'The most positions open at once (1–50).'],
          ['Order Expiry Days', 'Unfilled buy orders are cancelled after this many days.'],
          ['Margin Usage (%)', 'Share of your available margin Breakout may use (1–100%).'],
          ['Max Margin (₹)', 'Optional hard ₹ cap. The lower of this and the % cap applies.'],
          ['Position Sizing Method', <><B>Fixed Amount</B>: the same ₹ per trade (the margin caps don't apply). <B>Equal</B>: usable margin ÷ max positions. <B>Risk-based</B>: shares sized so a stop-out loses your chosen % of usable margin.</>],
          ['Partial Profit Booking', <>On/off, and the % to sell at the target (see <GuideLink to="positions">Positions</GuideLink>).</>],
          ['Automation & Alerts', 'Auto-add Instagram setups, auto-trade Instagram signals, near-stop Telegram alerts.'],
        ]} />
        <Shot name="settings_trading" alt="Settings, Trading tab" width={1564} height={956}
              caption="Settings → Trading: limits, sizing, partial booking and automation." />
      </Section>

      <Section id="other" title="Connections, Appearance and Security">
        <Bullets items={[
          <><B>Connections</B> — connect or disconnect Zerodha and save the TOTP secret; your Telegram bot and alert chat.</>,
          <><B>Appearance</B> — colour theme, and light, dark or follow-system mode (also the icons at the bottom of the sidebar).</>,
          <><B>Security</B> — change your password.</>,
        ]} />
      </Section>
    </>
  )
}

export function Telegram() {
  return (
    <>
      <Section id="messages" title="Messages you will receive">
        <Bullets items={[
          'Entry order placed, filled, expired or rejected.',
          'Target hit, partial profit booked, stop-loss exit, manual exit.',
          'Near-stop warning (within 2% of the stop, once a day per position).',
          "8:00 AM reminder to connect Zerodha, if you aren't connected.",
          '3:45 PM daily summary with open positions and unrealised P&L.',
          'Nightly list of Instagram setups auto-added (if switched on).',
          'Password reset links, when you ask for one.',
        ]} />
      </Section>

      <Section id="commands" title="Commands you can send to your bot">
        <DataTable head={['Command', 'Reply']} rows={[
          [<code key="p">/portfolio</code>, 'Your active and pending positions.'],
          [<code key="s">/signals</code>, 'Active signals with R:R.'],
          [<code key="u">/summary</code>, 'Closed trades, wins/losses and net P&L.'],
          [<code key="t">/status</code>, 'Whether the bot is online.'],
        ]} />
        <P>Commands from chats that aren't linked to your account are ignored.</P>
      </Section>
    </>
  )
}
