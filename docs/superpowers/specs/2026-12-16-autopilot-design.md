# Autopilot — Design

**Date:** 2026-12-16
**Branch:** `feat/autopilot` (cut from `feat/close-signal-per-user`, which it builds on)
**Status:** Approved in brainstorming, pending spec review

## Goal

Run the system hands-off once the user has added signals and Instagram setups. Adding signals and Instagram setups stays manual. Everything after that (placing entries, exits, stop-losses, bookkeeping) runs by itself.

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

## 1. Faster entries

### 1.1 Trade on signal creation
- Publish a `SignalCreatedEvent(signalId)` whenever an ACTIVE signal is saved. The save paths are sheet sync, manual create, the Instagram add or import, and the nightly Instagram auto-add.
- `AutopilotTradeTrigger` listens with `@TransactionalEventListener(AFTER_COMMIT)` and `@Async`.
- **Debounce:** events are combined, and one run happens 30 s after the last event (`autopilot.debounce-seconds`, default 30). A sheet sync that adds 10 signals causes one run.
- The run calls the new `PortfolioEngine.runCoreLoopForUser(userId)` (the existing private method, made public and wrapped) for every connected user who isn't paused.
- Only during market hours: Mon–Fri 09:15–15:30 IST. Outside those hours the event is dropped, and the next scheduled loop picks the signal up.

### 1.2 Catch-up after connecting
- `ZerodhaAuthService.complete` publishes `ZerodhaConnectedEvent(userId)` after the token is saved.
- `AutopilotTradeTrigger` runs `runCoreLoopForUser(userId)` once, asynchronously, if it's market hours. No debounce.

### 1.3 One trade loop per user at a time
- `UserTradeLock` is a `ConcurrentHashMap<Long, ReentrantLock>` used with `tryLock()`.
- The scheduled loop, the event loops and manual or bulk Trade all take the user's lock before placing an order.
- If the lock is already held, the event or scheduled run for that user is skipped and logged as `[TRADE] user=X skipped — loop already running`. Manual Trade waits up to 10 s, then returns 409 "Another order placement is in progress".
- This also closes the known double-order risk in `validateEntryGuardrails` (open since PR #59).
- The lock lives in memory: one backend instance, the same assumption the OAuth nonce map already makes.

## 2. Trust: seeing and cancelling automatic orders

- The `OrderPlacedEvent` message becomes:
  ```
  Auto order placed — INFY (Sheet)
  Qty 12 @ ₹1,540.00 limit  (₹18,480)
  SL ₹1,480.00 · Target ₹1,700.00
  Reply /cancel 123 to cancel
  ```
  `OrderPlacedEvent` gets `qty`, `price`, `stopLoss`, `target`, `source` (SHEET/INSTAGRAM/MANUAL) and `isAuto`. Manual orders keep a short message with no `/cancel` hint.
- New bot command `/cancel <positionId>` in `TelegramBotService`:
  - Accepted only from the user's configured chat. This check already exists for all commands.
  - The position must belong to that user and be PENDING_ENTRY. Otherwise the reply is "No pending order #123 for you".
  - Calls the existing `PortfolioEngine.cancelPendingPosition`. Replies "Cancelled #123 INFY" or the broker error text.
- `/help` and the unknown-command reply list `/cancel` and `/ignore`.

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
Tokens are 32 random bytes, URL-safe Base64, valid for 30 minutes and usable once. Only the hash is stored, following the `password_reset_tokens` pattern. Expired rows are deleted by the existing cleanup job, or by a new daily one if none fits.

### 3.2 Flow
1. `DailyScheduler` reminders run at **08:00, 09:00 and 09:10** IST, Mon–Fri. Each one goes only to users who are disconnected and have Telegram set up. Each message includes a fresh link: `{app.frontend-url}/zerodha/quick-connect?t=<token>`.
2. Frontend route `/zerodha/quick-connect` (public, no app login) calls `POST /api/zerodha/quick-connect` with `{token}`.
3. The backend checks the token (exists, not used, not expired), marks it used, and calls the existing `ZerodhaAuthService.initiate(userId)`. It sets the same nonce cookie as `/api/zerodha/login` and returns `{loginUrl, totpCode}`. `totpCode` is null if no TOTP secret is stored.
4. The page shows the TOTP code with a Copy button and an "Open Kite login" button that goes to `loginUrl`. The existing callback finishes the flow and publishes `ZerodhaConnectedEvent`.
5. An invalid, expired or used token returns a generic 400 "This link has expired — request a new one from Settings". The page offers a link to the app login.

### 3.3 Security limits
- The token can only start the Zerodha OAuth flow. It never creates an app session and never reveals positions, settings or other user data, apart from the TOTP code, which is what the link is for.
- The endpoint is rate-limited the same way as the login endpoint (`LoginRateLimitFilter`).
- The token is never logged.

## 4. Auto-closing positions exited in Kite

### 4.1 Schedule
`HoldingsReconciler` runs every 30 min from 09:30 to 15:30, plus once at 15:40, Mon–Fri IST. A manual trigger is added at `POST /api/admin/portfolio/reconcile-holdings`.

### 4.2 Calculation (per connected user)
- `held(symbol) = holdings.quantity + dayPositions.quantity`. Both come from `Holding` records; a day-position quantity is negative when shares were sold today. The adapter must return net day quantity with its sign, which is checked and fixed while implementing.
- Only positions that are ACTIVE are looked at. PENDING_ENTRY is ignored.

| Case | Action |
|---|---|
| `held >= position.quantity` | Nothing. Clear any suspect flag. |
| `0 < held < position.quantity` | Reduce the position to `held` with the existing `recordRemoveQuantity` path. Price: today's sell average, else last price. |
| `held == 0` | Two-run rule (4.3), then close as CLOSED_MANUAL with the existing `recordManualExit` path. Cancel any open target GTT; ignore a GTT-not-found error. |

### 4.3 Safety checks
- **Broker failure:** if holdings or day positions can't be fetched, skip the user.
- **Empty response:** if holdings and day positions are both empty while the user has at least one ACTIVE position, skip the user and log a warning. This avoids mass-closing positions because of an API glitch.
- **Two-run rule:** the first time `held == 0`, set `positions.exit_suspected_at = now()`. Close only if the next run still finds `held == 0`. Any run that finds the shares again clears the flag. Migration `V23__position_exit_suspected.sql` adds `exit_suspected_at TIMESTAMPTZ NULL` to `positions`.
- The reconciler and the trade loop both take the user's `UserTradeLock`.

### 4.4 Exit price
New `BrokerAdapter.getTodaysSellAvgPrice(String symbol) : Optional<BigDecimal>`, built on Kite `GET /orders`. It takes the quantity-weighted average of COMPLETE SELL orders for that symbol today. If there are none (sold on an earlier day), it uses the LTP from `LivePriceService`. If that's missing too, it uses the position's average entry price, and the Telegram message says "exit price estimated".

### 4.5 Notification
`Detected INFY sold in Kite — recorded exit @ ₹1,612.40 (P&L ₹+864.80)`, or for a partial sale: `Detected 5 of 12 INFY sold in Kite — position now 7`.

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
- `detectUnmanagedPositions` also skips symbols on the user's ignore list.
- The unmanaged warning adds `Reply /ignore INFY to stop these alerts`.
- Bot command `/ignore <SYMBOL>`: symbol upper-cased, must match `^[A-Z0-9&_-]{1,40}$`, inserted idempotently.
- REST: `GET /api/users/me/ignored-holdings`, `POST` with `{symbol}`, `DELETE /api/users/me/ignored-holdings/{symbol}`.
- Settings page: an "Ignored holdings" panel that lists symbols with a remove button and has an add field. It follows the theming conventions (accent-*, bg-surface, no `dark:`).

## 6. Components

| Unit | Package | Responsibility |
|---|---|---|
| `SignalCreatedEvent`, `ZerodhaConnectedEvent` | `portfolio.events` | Event records |
| `AutopilotTradeTrigger` | `portfolio` | Debounce, market-hours check, call per-user loop |
| `UserTradeLock` | `portfolio` | Per-user lock shared by all order paths |
| `MarketHours` | `common` | `isOpen(ZonedDateTime)`, IST, Mon–Fri 09:15–15:30 (no holiday calendar) |
| `HoldingsReconciler` | `portfolio` | Section 4 |
| `ZerodhaQuickConnectService` + controller endpoint | `zerodha` | Token issue/verify, start OAuth |
| `IgnoredHolding` entity/repo/service/controller | `users` | Section 5 |
| `TelegramBotService` | `notifications` | `/cancel`, `/ignore` commands |
| `QuickConnectPage.tsx`, `IgnoredHoldingsPanel.tsx` | `frontend/src/pages`, settings | UI |

## 7. Error handling

- Every scheduled or event path loops over users with one try/catch per user. `BrokerTokenException` means skip and log at info level, and other errors are logged at error level. This matches `runCoreLoop`.
- Async listeners never throw back to the event source. A failed event-driven run is caught up by the next scheduled tick.
- No user-facing endpoint returns broker error text or stack traces. Bot replies give short, generic reasons.

## 8. Testing

Backend (JUnit 5, Mockito, AssertJ):
- `AutopilotTradeTrigger`:
  - 10 events in a row lead to 1 run per user;
  - events outside market hours are dropped;
  - paused or disconnected users are skipped;
  - a connect event runs once, straight away.
- `UserTradeLock`: concurrent scheduled and event runs lead to one placement; manual Trade times out with 409.
- `HoldingsReconciler`:
  - fully sold (two runs needed), partly sold, bought today (holdings 0 plus day +qty), shares reappear after a suspected exit;
  - empty response guard, broker failure, PENDING_ENTRY ignored;
  - exit price fallbacks, GTT cancel.
- `ZerodhaQuickConnectService`: valid, expired, reused and unknown tokens; only the hash is stored; null TOTP.
- `TelegramBotService`: `/cancel` happy path, another user's position, not pending, wrong chat; `/ignore` validation and idempotency.
- `DailyScheduler`: reminders at 09:00 and 09:10 go only to users who are still disconnected, each with a fresh link.
- Unmanaged detection skips ignored symbols.

Frontend (Vitest + RTL):
- `QuickConnectPage`: shows the TOTP code and the Kite button; shows the error state for a bad token.
- `IgnoredHoldingsPanel`: lists symbols, adds one, removes one.

## 9. Config

| Property | Default |
|---|---|
| `autopilot.debounce-seconds` | 30 |
| `autopilot.quick-connect.ttl-minutes` | 30 |
| `app.frontend-url` | existing (`FRONTEND_URL`), already used for password-reset links |

## 10. Docs

Update the end-user guide in both places (`frontend/src/guide/` and the PDF): Telegram commands `/cancel` and `/ignore`, the one-tap reconnect, automatic detection of sales in Kite, and the Ignored holdings panel.
