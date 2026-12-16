# Autopilot — Design

**Date:** 2026-12-16
**Branch:** `feat/autopilot` (cut from `feat/close-signal-per-user`, which it builds on)
**Status:** Approved in brainstorming; revised after critical review (2026-12-16)

## Goal

Run the system hands-off once the user has added signals and Instagram setups. Adding signals and Instagram setups stays manual. Everything after that (placing entries, exits, stop-losses, bookkeeping) runs by itself, and the user is told what it did and when it stopped working.

## What the user does by hand today (the problems)

1. Pressing Trade on new signals, because:
   - the 15-minute loop is too slow after a signal is added mid-session;
   - the loop skipped the user while Zerodha was disconnected;
   - the user doesn't trust automatic orders they can't see.
2. Reconnecting Zerodha every morning (tokens expire at 06:00 IST).
3. Recording exits for positions sold directly in Kite. They otherwise stay ACTIVE forever.
4. Dealing with the daily "unmanaged holding" warning for long-term holdings.

## Out of scope

- Adding signals or Instagram setups automatically.
- Fully automatic Zerodha login using a stored password and TOTP. It breaks Kite Connect terms.
- Adopting unmanaged holdings as managed positions.
- A per-user autopilot on/off switch. Existing `tradingPaused` and `syncPaused` stay the controls.
- A market-holiday calendar. None of the existing scheduled jobs check holidays either. On a holiday, orders are rejected by Kite and rolled back, as they are today.
- Changing how entry orders are placed (see the open question below).

## Open question (decide before implementation)

**Entry order type.** Entries are plain limit buys at `signal.entryPrice` (`PortfolioEngine.placeEntryOrder`). When the price is below entry, which is the normal case for a breakout signal, a limit buy priced above the market fills straight away at the market price. That means it buys *before* the breakout, and `/cancel` (section 2) has no pending order left to cancel. This is how entries already work today, but faster entries make it more visible. If that isn't the intended behaviour, entries should become stop-limit (SL) buys that only fire at the entry price. That would be a separate change, shipped before this one. Until it's decided, the grace period in 1.1 is the main protection against a bad order.

## 0. Prerequisite: keep the backend awake (Render free plan)

The backend runs on the Render **free** plan (`render.yaml`). It sleeps after about 15 minutes without inbound HTTP traffic, and while it sleeps no `@Scheduled` job runs. Autopilot can't work like that.

Required:
- **External keep-alive.** A free external cron service (e.g. cron-job.org) sends `GET https://zerodha-breakout-stocks.onrender.com/actuator/health` every **10 minutes, Mon–Fri 07:45–16:15 IST**. That covers the 08:00 reminder through the 15:45 summary.
  - Weekday-only pinging uses about 190 instance-hours a month, well inside the free 750.
  - The 02:30 Instagram auto-add will still miss whenever the server is asleep; it's run again on startup (below).
  - This is set up in the external service, not in code. The spec's docs section adds the steps to the README.
- **Catch-up on startup.** A new `StartupCatchUp` listens for `ApplicationReadyEvent`:
  - During market hours it runs `checkOrderFills`, `reconcileGttExits` and the holdings reconciler once. A cold start or a deploy then doesn't leave fills or exits unrecorded until the next tick.
  - Outside market hours it runs the Instagram auto-add if today's 02:30 run didn't happen. A last-run timestamp is kept in a new `job_runs` table (section 6).
- **Database expiry.** Render's free Postgres has a fixed lifetime. Check the expiry date in the Render dashboard. The README notes that hitting it would stop the whole system.
- **Recommendation (not required):** the Starter plan removes sleeping completely. The keep-alive is the zero-cost option.

The autopilot status line (section 6) shows how many scheduled runs actually happened, so a sleeping server shows up the same day.

## 1. Faster entries, with a grace period

### 1.1 Trade on signal creation
- Publish a `SignalCreatedEvent(signalId)` whenever an ACTIVE signal is saved. The save paths are sheet sync, manual create, the Instagram add or import, and the nightly Instagram auto-add.
- **Grace period** (`autopilot.grace-minutes`, default 3): no loop, scheduled or event-driven, trades a signal until `signal.addedAt + grace` has passed. `getCandidateSignals` filters on this, so every path respects it.
- **Heads-up before placing:** during market hours, `AutopilotTradeTrigger` (`@TransactionalEventListener(AFTER_COMMIT)`, `@Async`) does three things:
  1. Combines events that arrive within 30 s into one batch.
  2. Sends each connected, unpaused user who would trade the signal (Instagram signals only if `autoTradeInstagram`) one Telegram message:
     ```
     Queued for auto-trade at 10:42:
     • INFY  entry ₹1,540  SL ₹1,480  T ₹1,700  (#45, Sheet)
     Reply /skip 45 to not trade it
     ```
  3. Schedules one `runCoreLoopForUser(userId)` at `max(addedAt) + grace` for those users, using a `TaskScheduler`.
- **Pre-open heads-up:** signals added outside market hours have no grace period at 09:15, because `addedAt` is hours old by then. So at **09:05 IST** each connected user gets the same "Queued for auto-trade at 09:15" list of their current candidates. Users who connect later get the list when they connect (1.3).
- Outside market hours the event only feeds the 09:05 list. Nothing is placed.

### 1.2 Skipping a signal
- New table `signal_skips (user_id, signal_id, created_at, PK(user_id, signal_id))`, migration V25.
- `getCandidateSignals` excludes signals the user has skipped. Skips are per user, because signals are shared.
- Bot command `/skip <signalId>`: the signal must be ACTIVE. Inserting is idempotent. Reply: "Won't trade #45 INFY".
- The Signals page gets a per-user "Skip / Unskip" action (`POST/DELETE /api/signals/{id}/skip`).

### 1.3 Catch-up after connecting
- `ZerodhaAuthService.complete` publishes `ZerodhaConnectedEvent(userId)` after the token is saved.
- During market hours `AutopilotTradeTrigger` sends the user their current "Queued for auto-trade at HH:MM" candidate list, then schedules one `runCoreLoopForUser(userId)` **grace minutes after the connect**. The user always gets a chance to `/skip` before anything is placed, even for signals added hours earlier.
- If the user had already connected before 09:05, the 09:05 list counts as the heads-up, and the 09:15 loop runs as usual.

### 1.4 One trade loop per user at a time
- `UserTradeLock` is a `ConcurrentHashMap<Long, ReentrantLock>`.
- **Why a lock is needed:** Spring's default scheduler is single-threaded, so `@Scheduled` jobs never overlap with each other. The lock is about the *other* callers: async event runs, `StartupCatchUp`, and manual or bulk Trade HTTP requests. This must stay true. If a scheduler thread pool is ever added, every scheduled job that touches positions must take the lock too. Write this as a comment on `UserTradeLock`.
- Event and startup runs use `tryLock()`. If the lock is busy, they skip and log `[TRADE] user=X skipped — loop already running`.
- The scheduled core loop and the holdings reconciler take the lock with `tryLock(60 s)` and skip that user on timeout. This blocks the single scheduler thread for up to 60 s, which is acceptable at these intervals.
- Manual or bulk Trade waits up to **30 s**, because the core loop can be slow when it falls back to Google Finance for prices. After that it returns 409 "Another order placement is in progress — try again shortly".
- This also closes the known double-order risk in `validateEntryGuardrails` (open since PR #59).
- The lock is in memory, which assumes one backend instance. That's true on Render free.

## 2. Trust: seeing and cancelling automatic orders

- The `OrderPlacedEvent` message becomes:
  ```
  Auto order placed — INFY (Sheet)
  Qty 12 @ ₹1,540.00 limit  (₹18,480)
  SL ₹1,480.00 · Target ₹1,700.00
  Reply /cancel 123 to cancel if still unfilled
  ```
  `OrderPlacedEvent` gets `qty`, `price`, `stopLoss`, `target`, `source` (SHEET/INSTAGRAM/MANUAL) and `isAuto`. Manual orders keep a short message with no `/cancel` hint.
- New bot command `/cancel <positionId>`:
  - Accepted only from the user's configured chat. This check already exists for all commands.
  - The position must belong to that user and be PENDING_ENTRY. Otherwise the reply is "No unfilled order #123 for you". This includes orders that already filled.
  - Calls the existing `PortfolioEngine.cancelPendingPosition`.
- `/help` and the unknown-command reply list `/cancel`, `/skip` and `/ignore`.

## 3. One-tap Zerodha login

### 3.1 Data
Migration `V22__zerodha_connect_tokens.sql`:
```sql
CREATE TABLE zerodha_connect_tokens (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash  VARCHAR(64) NOT NULL UNIQUE,   -- SHA-256 hex
    expires_at  TIMESTAMPTZ NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_zct_user ON zerodha_connect_tokens(user_id);
```
Tokens are 32 random bytes, URL-safe Base64, valid for 30 minutes. Only the hash is stored, following the `password_reset_tokens` pattern. A daily cleanup deletes rows past their expiry.

### 3.2 Flow
1. `DailyScheduler` reminders run at **08:00, 09:00 and 09:10** IST, Mon–Fri. Each goes only to users who are disconnected and have Telegram set up. Each message includes a fresh link: `{app.frontend-url}/zerodha/quick-connect?t=<token>`.
2. The SPA route `/zerodha/quick-connect` (public, no app login) calls `POST /api/zerodha/quick-connect/totp` with `{token}` **every 30 s** and shows the current TOTP code with a countdown and a Copy button.
   - This call checks the token (exists, not used, not expired) but **doesn't use it up**.
   - It returns `{totpCode}`, or `{totpCode: null}` if no secret is stored.
   - Because it's a POST, a link preview (which only GETs the page) can't use the token up.
3. The **"Open Kite login"** button is a top-level form submit (`<form method="POST" action="/api/zerodha/quick-connect/start">`, hidden field `token`), not `fetch`.
   - The backend checks the token, **marks it used**, and calls `ZerodhaAuthService.initiate(userId)`.
   - It sets the same nonce cookie as `/api/zerodha/login` and replies 302 to Kite's login URL.
   - The page and the endpoint share one origin through the Vercel `/api` rewrite, so the cookie is first-party.
4. The existing `/api/zerodha/callback` finishes the flow and publishes `ZerodhaConnectedEvent`.
5. An invalid, expired or used token returns a generic 400 (the `totp` call) or a redirect to `/zerodha/quick-connect?error=expired` (the `start` call). The page says "This link has expired — use the newest reminder, or connect from Settings".

### 3.3 Security limits
- The token can only show the TOTP code and start the Zerodha OAuth flow. It never creates an app session or reveals any other data.
- **Trade-off, accepted:** anyone who can read the user's Telegram chat could see TOTP codes for 30 minutes. They would still need the Zerodha password. This is the price of one-tap login.
- Both endpoints are added to `LoginRateLimitFilter.LIMITED_PATHS`, both are permit-all in `SecurityConfig`, and the token is never logged.

## 4. Auto-closing positions exited in Kite

### 4.1 Schedule and order of work
`HoldingsReconciler` runs at `:10` and `:40` past each hour from 09:40 to 15:10, plus once at 15:40, Mon–Fri IST. That's offset from the `:00`/`:30` GTT reconcile. A manual trigger is added at `POST /api/admin/portfolio/reconcile-holdings`.

For each user, with that user's `UserTradeLock` held, it does two steps in this order:
1. **Target reconcile first:** run the existing `reconcileGtt` for each of the user's ACTIVE positions that has a target GTT. A triggered partial target is then already booked through `partialExitPosition` (sets the breakeven SL) before holdings are compared.
2. Compare holdings (4.2). **Skip any position whose GTT showed as triggered in step 1, or whose GTT status couldn't be fetched.** Look at it again in the next run.

This stops one partial target sale being counted twice: once by the GTT reconcile, once here.

### 4.2 Calculation (per connected user)
- `held(symbol) = holdings.quantity + dayPositions.quantity`, both from `Holding` records.
  - `getHoldings` already returns `quantity + t1_quantity`, so stock bought yesterday counts as held.
  - A day-position quantity is negative when shares were sold today.
- Only ACTIVE positions are looked at. PENDING_ENTRY is ignored.

| Case | Action |
|---|---|
| `held >= position.quantity` | Nothing. Clear any suspect flag. |
| `0 < held < position.quantity` | Two-check rule (4.3), then reduce to `held` with the existing `recordRemoveQuantity`. Price per 4.4. |
| `held <= 0` | Two-check rule (4.3), then close as CLOSED_MANUAL with the existing `recordManualExit`. That already cancels any open target GTT. |

### 4.3 Safety checks
- **Broker failure:** if holdings or day positions can't be fetched, skip the user.
- **Empty response:** if holdings and day positions are both empty while the user has at least one ACTIVE position, skip the user and log a warning.
- **Two-check rule, for both reductions and closes:**
  - The first run that finds a shortfall stores `positions.exit_suspected_at = now()` and `positions.exit_suspected_qty = held`.
  - The next run acts only if it finds the same `held` again.
  - Any other result clears both fields, or resets them to the new value.
- **Report-only first.** `autopilot.holdings-reconcile.mode` = `REPORT` (default) or `APPLY`.
  - In `REPORT` the reconciler does everything except the DB change and GTT cancel. It sends "Would record INFY as sold in Kite @ ₹X (P&L ₹Y) — no change made".
  - The default switches to `APPLY` in a follow-up commit after about a week of correct reports. This tests the assumptions about Kite's holdings fields (`collateral_quantity` for pledged shares, `used_quantity` for shares sold today) on the real account before anything is closed.
  - The mode can be changed with an env var, without a deploy.

Migration `V23__position_exit_suspected.sql`: adds `exit_suspected_at TIMESTAMPTZ NULL`, `exit_suspected_qty INT NULL` and `exit_price_estimated BOOLEAN NOT NULL DEFAULT FALSE` to `positions`.

### 4.4 Exit price
- New `BrokerAdapter.getTodaysSellAvgPrice(String symbol) : Optional<BigDecimal>`, built on Kite `GET /orders`. It takes the quantity-weighted average of COMPLETE SELL orders for that symbol today.
- If there's none (sold on an earlier day), it uses the LTP from `LivePriceService` and sets `exit_price_estimated = true`.
- If the LTP is missing too, it **leaves the position untouched** and reports "INFY looks sold in Kite but no price is available — record it from Positions". Writing the entry price would show P&L as ₹0 and skew the statistics.
- The Positions page shows an "estimated" badge on such exits. The close modal (record-only mode) can **edit the exit price** of a CLOSED_MANUAL position that has `exit_price_estimated = true`. That's a new `PATCH /api/portfolio/positions/{id}/exit-price`, which recalculates `realisedPnl` and clears the flag.

### 4.5 Notification
`Detected INFY sold in Kite — recorded exit @ ₹1,612.40 (P&L ₹+864.80)`, with "(estimated price)" added when it applies. For a partial sale: `Detected 5 of 12 INFY sold in Kite — position now 7`.

## 5. Ignore list for unmanaged holdings

Migration `V24__ignored_holdings.sql`:
```sql
CREATE TABLE ignored_holdings (
    user_id    BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    symbol     VARCHAR(40) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, symbol)
);
```
- `detectUnmanagedPositions` skips symbols on the user's ignore list.
- The unmanaged warning adds `Reply /ignore INFY to stop these alerts`.
- Bot command `/ignore <SYMBOL>`: symbol upper-cased, must match `^[A-Z0-9&_-]{1,40}$`, inserted idempotently.
- REST: `GET /api/users/me/ignored-holdings`, `POST` with `{symbol}`, `DELETE /api/users/me/ignored-holdings/{symbol}`.
- Settings page: an "Ignored holdings" panel that lists symbols with a remove button and has an add field. It follows the theming conventions (accent-*, bg-surface, no `dark:`).

## 6. Autopilot status (knowing when it stopped)

- New table `job_runs (job VARCHAR(40), user_id BIGINT NULL, ran_at TIMESTAMPTZ, outcome VARCHAR(20))`, migration V26.
  - Every scheduled job writes one row per run (`user_id` NULL), and per user where it matters: core loop, fill check, GTT reconcile, holdings reconcile, SL checks.
  - Rows older than 30 days are deleted daily.
- The 15:45 daily summary gets an **Autopilot** block:
  ```
  Autopilot
  Zerodha: connected 08:12 ✓          (or: ✗ never connected today)
  Trade loop: 25/25 runs · 2 orders placed · 1 skipped (/skip)
  Exits: 1 target · 0 SL · 1 detected sold in Kite
  ```
  - Expected run counts come from the cron schedules for today's elapsed market time.
  - **A shortfall is shown as a warning:** `⚠ Trade loop ran 9/25 times — server may have been asleep`.
- The 15:45 job itself can't report a server that's asleep at 15:45. The keep-alive (section 0) covers that window. Silence by 16:00 is itself the signal.

## 7. Components

| Unit | Package | Responsibility |
|---|---|---|
| `SignalCreatedEvent`, `ZerodhaConnectedEvent` | `portfolio.events` | Event records |
| `AutopilotTradeTrigger` | `portfolio` | Batch events, heads-up message, schedule a run after grace, connect catch-up |
| `UserTradeLock` | `portfolio` | Per-user lock shared by order and reconcile paths |
| `MarketHours` | `common` | `isOpen(ZonedDateTime)`, IST, Mon–Fri 09:15–15:30 (no holidays) |
| `StartupCatchUp` | `portfolio` | `ApplicationReadyEvent` catch-up (section 0) |
| `HoldingsReconciler` | `portfolio` | Section 4 |
| `SignalSkip` entity/repo/service + endpoints | `signals` | Section 1.2 |
| `ZerodhaQuickConnectService` + controller endpoints | `zerodha` | Token issue/verify, TOTP, start OAuth |
| `IgnoredHolding` entity/repo/service/controller | `users` | Section 5 |
| `JobRunRecorder` + `AutopilotStatusService` | `portfolio` | Section 6 |
| `TelegramBotService` | `notifications` | `/cancel`, `/skip`, `/ignore` commands |
| `QuickConnectPage.tsx`, `IgnoredHoldingsPanel.tsx`, skip action, estimated-exit badge and edit | `frontend/src` | UI |

## 8. Error handling

- Every scheduled or event path loops over users with one try/catch per user. `BrokerTokenException` means skip and log at info level, and other errors are logged at error level. This matches `runCoreLoop`. Each per-user failure is recorded in `job_runs` with `outcome = ERROR`.
- Async listeners and `TaskScheduler` tasks never throw back to the caller. A failed event-driven run is caught by the next scheduled tick.
- No user-facing endpoint returns broker error text or stack traces. Bot replies give short, generic reasons.
- Scheduled runs held in the `TaskScheduler` are lost on restart. That's acceptable, because the 15-minute loop picks them up.

## 9. Testing

Backend (JUnit 5, Mockito, AssertJ):
- `AutopilotTradeTrigger`:
  - events in a burst lead to one heads-up and one run per user, scheduled at `addedAt + grace`;
  - events outside market hours place nothing;
  - paused or disconnected users get nothing;
  - Instagram signals are skipped for `autoTradeInstagram = false`;
  - a connect event runs once.
- Candidate filter: a signal inside its grace window is excluded; a skipped signal is excluded for that user only.
- `UserTradeLock`: concurrent event, scheduled and manual runs lead to one placement; manual Trade returns 409 after 30 s.
- `HoldingsReconciler`:
  - GTT reconcile runs before the comparison, and a triggered GTT means the position is skipped (no double count);
  - two-check rule for close and reduce, including a held value that changes between checks;
  - stock bought yesterday (t1) and stock bought today (day +qty) are not treated as sold;
  - empty-response guard and broker failure;
  - `REPORT` mode changes nothing;
  - exit price fallbacks, including "no price means no change".
- `ZerodhaQuickConnectService`:
  - the `totp` call doesn't use the token up;
  - the `start` call uses it up and can't be repeated;
  - expired and unknown tokens are rejected;
  - only the hash is stored.
- `TelegramBotService`: `/cancel` (happy path, another user's position, filled, wrong chat), `/skip`, `/ignore` (validation, idempotent).
- `DailyScheduler`: reminders at 09:00 and 09:10 go only to users who are still disconnected, each with a fresh link; the 09:05 queue list; the Autopilot block flags missed runs.
- `StartupCatchUp`: runs the catch-ups only during market hours, and the Instagram re-run only when today's run is missing.
- Exit-price PATCH: recalculates P&L, is rejected when the price isn't flagged as estimated.

Frontend (Vitest + RTL):
- `QuickConnectPage`: TOTP refreshes, the button is a form POST, the expired state shows.
- `IgnoredHoldingsPanel`: lists symbols, adds one, removes one.
- Signals skip/unskip.
- Estimated-exit badge and edit.

## 10. Config

| Property | Default |
|---|---|
| `autopilot.grace-minutes` | 3 |
| `autopilot.batch-seconds` | 30 |
| `autopilot.quick-connect.ttl-minutes` | 30 |
| `autopilot.holdings-reconcile.mode` | `REPORT` (env `AUTOPILOT_HOLDINGS_MODE`) |
| `app.frontend-url` | existing (`FRONTEND_URL`), already used for password-reset links |

## 11. Docs

- README: keep-alive setup (cron-job.org target, schedule), the free-Postgres expiry warning, and the `AUTOPILOT_HOLDINGS_MODE` switch.
- The end-user guide, in both places (`frontend/src/guide/` and the PDF):
  - Telegram commands `/cancel`, `/skip`, `/ignore`;
  - the grace period and queue messages;
  - one-tap reconnect;
  - automatic detection of sales in Kite, including estimated prices;
  - the Ignored holdings panel and the Autopilot block in the daily summary.
