import type { ReactNode } from 'react'
import { B, Bullets, Callout, DataTable, H3, P, Section, Ui } from '../blocks'

export function PrivacySecurity() {
  return (
    <>
      <Section id="intro" title="In short">
        <P>This chapter explains what Breakout stores about you, where it goes, how it's protected, and what you can
          do to stay safe. It describes the app as built; your administrator decides where it is hosted, so confirm
          the hosting details with them.</P>
        <div className="grid gap-3 sm:grid-cols-3">
          {[
            ['Never seen', 'Your Zerodha password and PIN — you type them only on Zerodha’s own page.'],
            ['Encrypted', 'Zerodha sessions, your TOTP secret and Telegram bot token (AES-256-GCM).'],
            ['Wiped daily', 'Zerodha sessions are deleted every morning at 6:15 AM IST.'],
          ].map(([k, v]) => (
            <div key={k} className="rounded-xl border border-gray-200 bg-surface p-4">
              <p className="text-sm font-semibold text-accent-700">{k}</p>
              <p className="mt-1 text-sm leading-6 text-gray-700">{v}</p>
            </div>
          ))}
        </div>
      </Section>

      <Section id="what-we-store" title="What Breakout stores about you">
        <DataTable head={['Data', 'Why', 'How it is stored']} rows={[
          ['Name, email, role', 'Your login and account', 'Database (plain text)'],
          ['Password', 'Signing in', 'One-way BCrypt hash — nobody, including admins, can read it'],
          ['Zerodha access token (daily)', 'Placing orders for you', 'AES-256-GCM encrypted; wiped every morning at 6:15 AM'],
          ['Zerodha TOTP secret (optional)', 'Generating your 2FA code', 'AES-256-GCM encrypted; never sent back to the browser'],
          ['Telegram bot token, chat ID', 'Sending you alerts', 'Bot token encrypted; chat ID stored to address messages'],
          ['Trading settings', 'Sizing and automation rules', 'Database'],
          ['Positions, orders, P&L history', 'Running and reporting your trades', 'Database, linked only to your user'],
          ['Password-reset tokens', 'Forgot-password links', 'Stored only as a hash; single use; expire in 30 minutes'],
          ['Sign-in attempts (IP address)', 'Blocking password guessing', 'In memory only, cleared every minute'],
        ]} />
        <H3>What Breakout does not collect</H3>
        <Bullets items={[
          "Your Zerodha password or PIN — you type these only on Zerodha's own page.",
          'Your bank account, PAN, Aadhaar, address or phone number.',
          'Your Instagram account — imports contain only stock chart levels.',
          'Advertising or tracking cookies. The only cookies are the sign-in session cookies.',
        ]} />
        <H3>Who can see your data</H3>
        <Bullets items={[
          <><B>You</B> see your own positions, orders, history and settings. Other users can't.</>,
          <><B>Signals and Instagram setups are shared</B> across all users of the installation.</>,
          <><B>Administrators</B> see the user list, system health and whether users are connected to Zerodha.
            Whoever runs the server and database can technically access stored records, as with any hosted app.</>,
          <>Breakout does <B>not</B> sell or share your data with anyone for marketing.</>,
        ]} />
      </Section>

      <Section id="third-parties" title="Services your data passes through">
        <DataTable head={['Service', 'What is sent', 'Where it is processed']} rows={[
          ['Zerodha Kite Connect', 'Your orders, holdings, positions, margin and GTT requests', 'India (Zerodha)'],
          ['Telegram', 'Your trade alerts, summaries and reset links, via your own bot', "Telegram's global data centres (outside India)"],
          ['Mailjet (email)', 'Your email address and a reset link — only if you use Forgot password without Telegram', 'European Union'],
          ['Google Sheets', 'Nothing about you — Breakout only reads the shared signal sheet', 'Google (global)'],
          ['Google Finance', 'Only stock symbols, to fetch public prices — no user data', 'Google (global)'],
          ['Hosting provider', 'Everything listed above (the database and app server)', 'The region your administrator chose'],
        ]} />
      </Section>

      <Section id="residency" title="Data residency">
        <P>Breakout is self-hosted: <B>your data lives wherever your administrator runs it</B>. The reference
          deployment runs the app server and PostgreSQL database on a cloud host (Render) in the region chosen when
          the service was created, with the web pages served from a global content network. It can also run on any
          server — including one in India — using the provided Docker set-up.</P>
        <Bullets items={[
          <>Ask your administrator which <B>region</B> hosts the database. If Indian data residency matters to you, ask for an India-hosted deployment.</>,
          'Data sent to Telegram and Mailjet is processed outside India by those providers under their own policies.',
          'Trade data held by Zerodha stays with Zerodha in India; Breakout keeps its own copy of the orders and positions it manages.',
          "India's Digital Personal Data Protection Act, 2023 lets you ask what is held about you and have it corrected or erased — contact your administrator.",
        ]} />
      </Section>

      <Section id="retention" title="Keeping and deleting your data">
        <Bullets items={[
          <>Zerodha sessions are deleted every morning automatically. <Ui>Disconnect</Ui> in Settings → Connections deletes the stored session immediately.</>,
          <><Ui>Disconnect Bot</Ui> removes your Telegram bot token. Clear the TOTP field to stop storing your secret.</>,
          <>Trade history is kept until you ask for it to be removed, so your stats stay intact. Use <Ui>Export CSV</Ui> first if you want a copy.</>,
          "There's no self-service account deletion: ask your administrator to delete your account and data.",
        ]} />
      </Section>

      <Section id="protections" title="How Breakout is secured">
        <DataTable head={['Area', 'Protection']} rows={[
          ['Connection', 'HTTPS only; secure cookies in production.'],
          ['Sign-in session', <>A short-lived signed token (JWT) in an <B>HttpOnly, SameSite=Strict</B> cookie — page scripts can't read it and other sites can't use it. Signing out ends it.</>],
          ['Passwords', 'BCrypt hashing; at least 8 characters.'],
          ['Password guessing', 'At most 10 sign-in or reset attempts per minute from one IP address.'],
          ['Password reset', 'Single-use, hashed, 30-minute links; the page never reveals whether an email has an account.'],
          ['Secrets at rest', 'Zerodha sessions, TOTP secrets and bot tokens encrypted with AES-256-GCM, using a server key kept outside the database.'],
          ['Zerodha access', "Official Kite Connect login; access expires daily. Breakout can't withdraw funds — Kite Connect doesn't allow transfers out of your account."],
          ['Isolation', 'Every position, order and setting is checked against the signed-in user.'],
          ['Cross-site requests', "Only the app's own web address may call the API."],
        ]} />
      </Section>

      <Section id="concerns" title="Security concerns and what to do">
        <DataTable head={['Concern', 'What to do']} rows={[
          ['Someone gets your Breakout password', 'Use a unique, long password and never share it. While Zerodha is connected, someone signed in as you could place or close trades. Change it immediately if in doubt and tell your admin.'],
          ['TOTP secret stored', "Convenient, but it's one of your two Zerodha factors. If you'd rather not store it, leave it blank and type the code from your authenticator."],
          ['Telegram chat', "Alerts show stock names, quantities and P&L. Keep Telegram locked and don't add your bot to group chats."],
          ['Phishing', <>Breakout will never ask for your Zerodha password in a message. Only enter it on kite.zerodha.com after clicking <Ui>Connect</Ui> in the app.</>],
          ['Shared or public computers', <>Always <Ui>Sign out</Ui>, and don't let the browser save your password.</>],
          ['Lost phone', 'Revoke Breakout in Kite (under Apps), disconnect your Telegram bot, and change your Breakout password.'],
          ['Exported CSVs', 'They contain your trades and P&L — store them like any financial record.'],
        ]} />
        <Callout title="Something looks wrong?" tone="danger">
          If you see trades you didn't expect, a login you don't recognise, or anything suspicious: switch on
          {' '}<Ui>Pause Trading</Ui>, <Ui>Disconnect</Ui> Zerodha, change your password, and contact your administrator.
        </Callout>
      </Section>
    </>
  )
}

export function Risks() {
  return (
    <>
      <Section id="risks" title="Know the risks">
        <DataTable head={['Risk', 'Why it happens', 'What to do']} rows={[
          ['Stop loss not executed', 'Zerodha not connected that day, or the server was down at candle close.', <>Log in every morning. Watch the 3:45 PM summary and <B>Needs attention</B>. Sell in Kite if needed, then record only.</>],
          ['Stop checked at candle close, not instantly', 'By design — it avoids being shaken out by intraday wicks.', "A gap-down or fast fall can close well below the stop. Size positions so that's survivable."],
          ['Fill worse than expected', 'Market orders in thin or fast markets.', 'Prefer liquid stocks; check the fill in Kite.'],
          ['Wrong levels from a source', 'A Sheet typo or a misread Instagram chart.', 'Check levels before trading; keep Instagram auto-trade off until you trust it.'],
          ['Positions out of sync', 'You traded the same stock directly in Kite.', <>Use <Ui>Adjust Qty</Ui> or <Ui>Close</Ui> in record-only mode to match Kite.</>],
          ['Server asleep', 'Some low-cost hosting pauses idle apps.', 'Ask your admin whether the server is always on.'],
          ['Over-exposure', 'Large sizing or many positions.', <>Use Max Positions, Margin Usage % and Max Margin ₹. Watch <B>Lost if all stops hit</B>.</>],
        ]} />
        <Callout title="Not investment advice" tone="danger">
          Signals are ideas, not recommendations. Past results don't guarantee future returns. You're responsible
          for every trade placed in your account, including automatic ones.
        </Callout>
      </Section>
    </>
  )
}

const FAQ: [string, ReactNode][] = [
  ['LTP or P&L shows a dash (—)', "Zerodha isn't connected (positions), or the public price source couldn't be read (signals). Connect Zerodha or wait a few minutes."],
  ['No order was placed for a signal', 'Check: Zerodha connected? Pause Trading / Pause Signals off? A free position slot? Enough margin? Instagram auto-trade on (for Instagram signals)? Price near entry?'],
  ['Zerodha says “insufficient holdings” when I close', <>You already sold in Kite. Use <Ui>Close</Ui> → record only.</>],
  ["I get the 8:00 AM reminder but don't use Zerodha", "It's safe to ignore."],
  ["The Telegram test message doesn't arrive", <>Send any message to your bot first, re-select the chat, then <Ui>Save Chat</Ui> and <Ui>Send Test</Ui>.</>],
  ['My password reset link expired', 'Links last 30 minutes and work once. Request a new one.'],
  ['The reset link never arrives', 'You need a Telegram bot connected or email set up. Otherwise ask your administrator — they can set a new password for you. Change it in Settings once you are signed in.'],
  ['Can two people share one Zerodha account?', 'No — each user connects their own Zerodha account.'],
  ['Can Breakout withdraw money?', "No. Kite Connect can't move funds out of your account."],
  ['How do I get my data?', <><Ui>History → Export CSV</Ui>. For a full copy or deletion, ask your administrator.</>],
]

export function Faq() {
  return (
    <>
      <Section id="faq" title="Common questions">
        <div className="divide-y divide-gray-200 rounded-xl border border-gray-200 bg-surface">
          {FAQ.map(([q, a]) => (
            <details key={q} className="group px-5 py-4 [&_summary::-webkit-details-marker]:hidden">
              <summary className="flex cursor-pointer list-none items-center justify-between gap-4 font-medium text-gray-900">
                {q}
                <span aria-hidden className="text-xl leading-none text-gray-400 transition-transform group-open:rotate-45">+</span>
              </summary>
              <div className="mt-2 leading-7 text-gray-700">{a}</div>
            </details>
          ))}
        </div>
      </Section>

      <Section id="quick-ref" title="Quick reference">
        <DataTable head={['When', 'Do this']} rows={[
          ['Every trading morning, before 9:15', <><Ui>Settings → Connections → Connect</Ui> Zerodha (automated mode only).</>],
          ['During the day', 'Glance at Dashboard → Needs attention; act on Telegram near-stop alerts.'],
          ['Traded in Kite yourself', <><Ui>Record Manual</Ui> for a new trade; <Ui>Adjust Qty</Ui> or <Ui>Close</Ui> in record-only mode for changes.</>],
          ['New Instagram setups', 'Instagram → Import export file → tick rows → Add to signals.'],
          ['Want to stop everything', <><Ui>Settings → Pause Trading</Ui> (positions are still managed).</>],
          ['3:45 PM', 'Read the Telegram summary.'],
          ['Weekly', 'History → Performance by source; adjust what you auto-trade.'],
        ]} />
      </Section>
    </>
  )
}
