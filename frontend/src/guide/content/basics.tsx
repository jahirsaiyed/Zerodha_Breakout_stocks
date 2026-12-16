import { B, Bullets, Callout, DataTable, GuideLink, H3, P, Section, Shot, Steps, Ui } from '../blocks'

export function WhatItDoes() {
  return (
    <>
      <Section id="flow" title="How an automated trade flows">
        <Steps items={[
          <><B>A signal arrives.</B> Signals come from three places: the shared Google Sheet, Instagram chart
            setups (imported from Breakout Desk), and ones you add yourself. Each has a stock, an entry price,
            a stop loss, a target and a stop-loss basis (daily, hourly or weekly close).</>,
          <><B>The app ranks and checks it.</B> Every 15 minutes during market hours (9:15 AM – 3:30 PM IST,
            Monday–Friday) it scores the waiting signals. If you have free margin and a free position slot, it
            works out how many shares to buy using your sizing rules.</>,
          <><B>A buy order goes to Zerodha.</B> A limit order is placed in your account and you get a Telegram
            message. Unfilled orders are cancelled after the number of days you choose.</>,
          <><B>Once filled, the target is set.</B> A GTT sell order for the target price is placed at Zerodha,
            so it can trigger even if Breakout is offline.</>,
          <><B>The stop loss is watched at candle close.</B> At the end of each hourly, daily or weekly candle
            the app checks the price. If it closed below the stop loss, the app cancels the target order and
            sells. The position stays open until Zerodha confirms the sale; an unfilled sell is re-priced every few
            minutes, and a stop found after the market closes is sold at 9:15 the next morning.</>,
          <><B>The result lands in History</B> with the profit or loss, and you get a Telegram message.</>,
        ]} />
        <Callout title="Good to know">
          The <B>target</B> lives at Zerodha (GTT), so it works even if Breakout is down. The <B>stop loss does
          not</B> — Breakout checks it itself at candle close, and it needs a live Zerodha connection that day to
          sell. That's why the <GuideLink to="daily-login">morning login</GuideLink> matters.
        </Callout>
      </Section>

      <Section id="words" title="Words you will see">
        <DataTable head={['Word', 'What it means']} rows={[
          ['Signal', 'A trade idea: stock, entry, stop loss (SL), target. Comes from the Sheet, Instagram or you.'],
          ['SL basis', 'Which candle close is used to judge the stop loss: DAILY, HOURLY or WEEKLY.'],
          ['LTP', 'Last traded price — the most recent price of the stock.'],
          ['R:R', 'Reward-to-risk: (target − entry) ÷ (entry − stop loss). 2.6 means you aim to make 2.6× what you risk.'],
          ['Position', 'Shares you hold for a signal. Pending = buy order waiting; Active = bought.'],
          ['GTT', "Zerodha's Good-Till-Triggered order. Breakout uses it for the target sell."],
          ['Record only', 'Tell Breakout about a trade you did yourself in Kite — no order is sent to Zerodha.'],
          ['Margin', 'Cash available in your Zerodha account for new trades.'],
        ]} />
      </Section>
    </>
  )
}

interface Mode { name: string; zerodha: string; who: string; gets: string; best: string }

const MODES: Mode[] = [
  { name: 'Research only', zerodha: 'Not needed', who: 'Nobody — you just watch',
    gets: 'Ranked signal list with live prices, R:R and distance from entry; Instagram setups in one table; Telegram commands.',
    best: 'Learning, shortlisting ideas, checking a setup before you trade.' },
  { name: 'Trading journal', zerodha: 'Not needed', who: 'You, in Kite — then you record it in Breakout',
    gets: 'Everything in Research, plus positions, P&L, near-stop warnings on the dashboard, history, win rate, performance by source and CSV export.',
    best: 'Disciplined manual traders who want a clean record and honest stats.' },
  { name: 'Automated', zerodha: 'Required, with a login every trading morning', who: 'Breakout, in your Zerodha account',
    gets: 'Everything in Journal, plus automatic entries, target GTTs, candle-close stop losses, partial profit booking, margin-aware sizing and Telegram trade alerts.',
    best: 'Busy traders who want their rules followed consistently.' },
]

export function WaysToUse() {
  return (
    <>
      <Section id="compare" title="Pick the level that suits you">
        <P>You don't have to hand your trading over to the app. Breakout is useful at three levels, and you can
          move between them at any time.</P>
        <div className="grid gap-4 md:grid-cols-3">
          {MODES.map((m, i) => (
            <article key={m.name}
                     className={`flex flex-col rounded-xl border bg-surface p-5 ${i === 2 ? 'border-accent-400 shadow-md shadow-accent-500/10' : 'border-gray-200'}`}>
              <p className="font-mono text-xs text-gray-400">0{i + 1}</p>
              <h3 className="mt-1 text-lg font-semibold text-gray-950">{m.name}</h3>
              <p className={`mt-2 inline-flex w-fit rounded-full px-2.5 py-0.5 text-xs font-medium ${i === 2 ? 'bg-amber-100 text-amber-800' : 'bg-emerald-100 text-emerald-800'}`}>
                Zerodha: {m.zerodha}
              </p>
              <dl className="mt-4 space-y-3 text-sm leading-6">
                <div><dt className="font-medium text-gray-500">Who places orders</dt><dd className="text-gray-800">{m.who}</dd></div>
                <div><dt className="font-medium text-gray-500">What you get</dt><dd className="text-gray-800">{m.gets}</dd></div>
                <div><dt className="font-medium text-gray-500">Best for</dt><dd className="text-gray-800">{m.best}</dd></div>
              </dl>
            </article>
          ))}
        </div>
      </Section>

      <Section id="research" title="1 · Research only — no Zerodha">
        <P>Use the <Ui>Signals</Ui> and <Ui>Instagram</Ui> pages as a live, ranked watch list. Prices come from a
          public quote source (Google Finance), so you can see which setups are near their entry, which have already
          run, and which have broken down — without connecting any broker account.</P>
        <Bullets items={[
          <>Sort by <Ui>Best rank</Ui> to see setups closest to a good entry with the best R:R.</>,
          <>Watch the <B>VS ENTRY</B> column: red = below entry, amber = 0–5% above, green = more than 5% above (chasing).</>,
          <>Send <code>/signals</code> to your Telegram bot to get the list on your phone.</>,
          <>Optional: switch on <Ui>Pause Trading</Ui> in Settings so nothing can ever be placed, even if you connect Zerodha later.</>,
        ]} />
      </Section>

      <Section id="journal" title="2 · Trading journal — no Zerodha">
        <P>Trade in Kite (or any app) as you normally do, then tell Breakout what you did. Nothing is sent to your
          broker; Breakout simply keeps score.</P>
        <Bullets items={[
          <>On a signal row click <Ui>Record Manual</Ui> and enter quantity and average price.</>,
          <>For a stock that isn't in the list, use <Ui>Record Manual Trade</Ui> on the Positions page — it creates the signal and the position together.</>,
          <>Use <Ui>Adjust Qty</Ui> in record-only mode when you add or trim, and <Ui>Close</Ui> → record only, with your exit price, when you sell.</>,
          <>History then shows realised P&amp;L, win rate, average win/loss, profit factor and performance by source.</>,
        ]} />
        <Callout title="Limit of the journal mode" tone="warn">
          Without Zerodha the app can't sell for you. Stop losses on recorded trades are <B>shown</B> — the dashboard
          flags positions below or near their stop — but you must act on them yourself in Kite.
        </Callout>
      </Section>

      <Section id="automated" title="3 · Automated — with Zerodha">
        <P>Connect Zerodha each morning and Breakout runs the <GuideLink to="what-it-does">full loop</GuideLink>.
          You stay in control with these switches:</P>
        <Bullets items={[
          <><Ui>Pause Trading</Ui> — no new entry orders; existing positions are still managed.</>,
          <><Ui>Pause Signals</Ui> — signals keep syncing but none triggers a new order.</>,
          <><Ui>Auto-trade Instagram signals</Ui> — when off, Instagram setups are tracked but only traded when you click <Ui>Trade</Ui>.</>,
          <><B>Max positions</B>, <B>sizing method</B>, <B>margin usage %</B> and <B>max margin ₹</B> cap how much capital is ever used.</>,
        ]} />
        <H3>Mixing modes</H3>
        <P>Most people mix. A common set-up: automate Sheet signals, keep <i>Auto-trade Instagram</i> off and press
          {' '}<Ui>Trade</Ui> on the Instagram setups you like, and use <Ui>Record Manual</Ui> for trades you took on your
          own. Everything lands in the same Positions and History pages, tagged by source, so you can compare which
          source actually makes money.</P>
      </Section>
    </>
  )
}

export function GettingStarted() {
  return (
    <>
      <Section id="sign-in" title="1. Sign in">
        <Bullets items={[
          'Your administrator creates your account and sends you the web address. Sign in with your email and password.',
          <>Change the temporary password straight away: <Ui>Settings → Security → Change Password</Ui> (at least 8 characters).</>,
          <>Forgot it? Click <Ui>Forgot password?</Ui> on the sign-in page. A one-time reset link goes to your Telegram bot
            if you've connected one, otherwise to your email. It works once and expires after 30 minutes.
            If neither reaches you, ask your administrator to set a new password for you from the Admin page.</>,
        ]} />
        <Shot name="settings_security" alt="Settings, Security tab" width={1232} height={947}
              caption="Settings → Security: change your password at any time." />
      </Section>

      <Section id="telegram" title="2. Connect your Telegram bot (recommended)">
        <P>Telegram is how Breakout tells you what it did, warns you about stops, and reminds you to log in each
          morning. Each user connects <B>their own</B> bot, so your alerts are never mixed with anyone else's.</P>
        <Steps items={[
          <>In Telegram, open <B>@BotFather</B>, send <code>/newbot</code>, and copy the token it gives you.</>,
          <>In Breakout go to <Ui>Settings → Connections → Telegram Bot</Ui>, paste the token and connect.</>,
          <>Send any message (for example “hi”) to your new bot so Breakout can find the chat.</>,
          <>Under <B>Notification Chat</B> pick your chat, click <Ui>Save Chat</Ui>, then <Ui>Send Test</Ui>.</>,
        ]} />
        <Shot name="settings_connections" alt="Settings, Connections tab" width={1210} height={947}
              caption="Settings → Connections: Zerodha, your Telegram bot and the alert chat (personal details hidden)." />
      </Section>

      <Section id="zerodha" title="3. Connect Zerodha (automated trading only)">
        <Steps items={[
          <>Go to <Ui>Settings → Connections → Zerodha</Ui> and click <Ui>Connect</Ui>.</>,
          <>You're sent to Zerodha's own login page. Enter your Zerodha user ID, password and 2FA code
            <B> on Zerodha's site</B> — Breakout never sees your Zerodha password.</>,
          <>Approve the app. You're returned to Breakout and the badge turns <B>Connected</B>.</>,
        ]} />
        <P><B>TOTP secret (optional).</B> If you save the secret behind your Zerodha authenticator, Breakout can
          generate the 6-digit 2FA code for you, which makes the morning login quicker. It's stored encrypted, but
          anyone who gets it can produce your 2FA codes — leave it blank if you're not comfortable with that
          (see <GuideLink to="privacy-security">Privacy &amp; security</GuideLink>).</P>
      </Section>

      <Section id="settings" title="4. Choose your trading settings">
        <P>Before connecting Zerodha for the first time, set <Ui>Settings → Trading</Ui>
          {' '}(see <GuideLink to="settings">Settings</GuideLink>). Start small: a low <B>Max Positions</B> and a modest
          <B> Fixed Amount</B> per trade.</P>
      </Section>
    </>
  )
}

export function DailyLogin() {
  return (
    <>
      <Section id="why" title="Why you log in every morning">
        <P>Zerodha ends every API session once a day. Until you log in again Breakout can't place trades, sell at
          your stop loss or read your live margin. This is a Zerodha/SEBI rule, not something Breakout can switch off.</P>
      </Section>

      <Section id="timeline" title="A trading day, step by step">
        <ol className="relative border-l-2 border-gray-200 pl-6">
          {([
            ['~6:00 AM', "Zerodha ends yesterday's session.", false],
            ['6:15 AM', 'Breakout clears every stored Zerodha session. Everyone shows Not connected.', false],
            ['8:00 AM', 'If you aren\'t connected, your Telegram bot sends a reminder with a one-tap link (again at 9:00 and 9:10 if needed).', false],
            ['Before 9:15 AM', 'You: tap the link, copy the TOTP code it shows, press Open Kite login and log in. (Or Settings → Connections → Connect.)', true],
            ['9:05 AM', 'Telegram lists the signals autopilot will try at the open.', false],
            ['9:15 AM', 'First trading run. Only connected users get new entry orders.', false],
            ['10:16 AM – 3:16 PM', 'Hourly stop-loss checks, a minute after each hourly candle closes.', false],
            ['3:25 PM', 'Daily stop-loss check (and weekly on Fridays) — breaches are sold before the close.', false],
            ['3:32 PM', 'Check on the actual close: any stop it finds is sold at 9:15 AM the next trading day.', false],
            ['3:45 PM', 'Daily Telegram summary with open positions and P&L.', false],
          ] as const).map(([time, text, you]) => (
            <li key={time} className="relative pb-6 last:pb-0">
              <span aria-hidden className={`absolute -left-[1.95rem] top-1.5 h-3.5 w-3.5 rounded-full border-2 border-surface ${you ? 'bg-amber-500 ring-4 ring-amber-100' : 'bg-accent-500'}`} />
              <p className={`font-mono text-sm font-semibold ${you ? 'text-amber-700' : 'text-gray-900'}`}>{time}</p>
              <p className={`mt-0.5 leading-7 ${you ? 'font-medium text-gray-900' : 'text-gray-700'}`}>{text}</p>
            </li>
          ))}
        </ol>
      </Section>

      <Section id="forgot" title="What if I forget?">
        <Bullets items={[
          <><B>No new trades</B> are placed for you that day.</>,
          <>Targets already at Zerodha as GTT orders <B>still work</B>.</>,
          <><B>Stop losses aren't executed.</B> If a stock closes below its stop, Breakout can't sell it until you
            connect. Log in as soon as you can, or sell it yourself in Kite and use <Ui>Close</Ui> → record only.</>,
          <>Live P&amp;L and available margin show a dash (—) until you connect.</>,
          <>When you do connect during market hours, Breakout checks your signals within seconds — you don't wait
            for the next 15-minute run.</>,
        ]} />
        <Callout title="About the one-tap link">
          The link works once, for 30 minutes, and only in the browser that opened it. It shows whose account it is
          for (as a masked name). Don't forward it. Each Breakout account can only connect the Zerodha account it
          first connected; to switch, press <Ui>Disconnect</Ui> in Settings first.
        </Callout>
        <Callout title="Make it a habit" tone="warn">
          Add Breakout to your phone's home screen, connect Telegram so you get the 8:00 AM reminder, and log in
          with your morning coffee. It takes about 30 seconds.
        </Callout>
        <Callout title="Not using Zerodha?">
          If you use Breakout only for <GuideLink to="ways-to-use">research or as a journal</GuideLink>, you never
          need the morning login. You can ignore the 8:00 AM reminder.
        </Callout>
      </Section>
    </>
  )
}
