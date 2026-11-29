# Feeds

Shared baby feed tracker for two parents, replacing the current notes-app workflow (start / end / duration / side per feed). Uses `../meals` as the architectural reference, deviating only where recorded below.

Design decisions in this spec were resolved in a grill session on 2026-07-17. Key deviations from meals: native Kotlin/Compose client (meals is Expo/React Native), offline-first local cache, no Google offline-access grant, monorepo instead of multi-repo.

## Domain model

Entities, mirroring the meals `FamilyGroup` pattern (all data scoped to the group):

- **AppUser** — Google identity (email claim), belongs to one FamilyGroup.
- **FamilyGroup** — UUID id, members joined via invite code (see Group joining).
- **Baby** — belongs to a FamilyGroup. Name, date of birth. v1 UI assumes exactly one baby per group; the entity exists so twins or a second child are a data change, not a schema migration.
- **Feed** — the core record:
  - `id` — UUID, **generated client-side** (makes offline sync retries idempotent)
  - `baby_id` — FK to Baby
  - `type` — `BREAST | BOTTLE`. v1 UI is breast-only; the column exists to avoid a later migration if mixed feeding starts.
  - `side` — `L | R`, nullable (null for bottle)
  - `amount_ml` — nullable, bottle only
  - `start_time` — required
  - `end_time` — **nullable**: a feed with no end time is *in progress*. Tap start when the feed begins, tap end when it finishes.
  - `created_by`, `created_at`, `updated_at`

- **Nap** — the second record type, added after v1:
  - `id` — UUID, generated client-side, as for Feed
  - `baby_id` — FK to Baby
  - `start_time` — required
  - `end_time` — **nullable**: a nap with no end time is *in progress*
  - `created_by`, `created_at`, `updated_at`

  No side and no amount. A nap is a separate entity, not a third `Feed.type`, because no feed
  query carries a type filter — `findForBaby` and the Google Home state finders among them — so
  a nap sharing that table would enter all of them silently. A missed filter gives a wrong
  number in a baby tracker rather than an error.

One feed is one side. A side-switch mid-session is logged as two feeds. Duration is always derived from `end_time - start_time`, never stored.

**At most one event — feed or nap — is in progress at a time.** Starting either ends whatever
else is running, at the new event's start time, clamped so nothing ends before it began. Only a
*start* enforces this: a create that is already complete (every bottle, and any retrospective
log) ends nothing, an idempotent replay ends nothing, and an edit never does — correcting
history must not be refused. The rule lives on both sides, because the client must apply it
offline (every "what is happening now" surface reads Room directly) and the server is the only
place that sees both phones. The duplication is safe: the rule is a pure function of the new
`start_time`, which travels in the create body, so both sides compute the same end time.

Any group member can edit or delete any feed (two-person trust circle; `created_by` is display-only).

## Android client

Native **Kotlin + Jetpack Compose**. Both phones are Android (verified). Chosen over the meals Expo stack because the quick-entry requirement leans on OS surfaces (widget, Quick Settings tile) that Expo supports poorly.

### Entry screen

Time-first, one-thumb, usable eyes-half-closed at 3am (dark theme by default, see Theme below):

- The **editable feed time is the hero element**, not a live wall clock and not a running
  stopwatch (revised after dev testing: a parent is usually mid-feed by the time they reach
  the phone, so the value they set matters more than catching the live moment). Before a feed
  it is the **start** time; during one it is the **finish** time. Both default to **now** and
  track that until scrubbed. No elapsed-timer counter on the entry surface. (The earlier
  now-minus-1-minute backdate was reverted after daily use — in practice a parent hits the
  button as the feed starts, so the shown time should be the current moment.)
- One large start/finish button drives the in-progress lifecycle: START creates an in-progress
  feed at the shown start time; FINISH sets the end time to the shown finish time. In-progress
  feeds are retained (widget/tile still start/stop via the shared use case, defaulting to now
  since they have no time UI).
- The status card **always shows two blocks**: whatever is running (or the last feed) above, and
  the other kind's last completed record below. "How long since the last feed" and "how long
  since the last nap" are separate concerns — due to feed, versus overtired — and a parent needs
  both at once at 3am without changing mode. The feed block keeps the prominent reading (how long
  ago, side, start–end range) and the side stays welded to it; a nap has no side. Deliberate
  trade against the hero-time rule below: the card is about 96dp taller, and the hero clock gives
  up that space. Two columns were ruled out by width — the card's inner width is about 280dp, and
  "2h 10m ago · L" needs about 200dp at headlineMedium.
- The nap block is anchored on the nap's **end**, not its start: the useful number is how long
  the baby has been awake. Feeds stay start-to-start, which is how feeding frequency works.
- Side pre-selected to the **opposite of the last feed's side**; L/R also settable by **swiping
  left/right** anywhere on the entry surface, with tap-on-toggle as the discoverable fallback.
- Time adjustment is a **horizontal scrub gesture with haptic detents** at 1-minute steps — no
  fiddly time pickers. Tap the time to type it as a fallback. Retrospective edits of any feed
  (both start and end, crossing days) live in the tap-a-feed edit sheet.
- Recent feeds visible below/behind the entry surface.

### Quick entry surfaces

- **Home-screen widget** (Glance): shows the last feed's clock time + last side; one tap starts a feed with the side prepopulated; when a feed is in progress it shows the start clock time + stop. The glance-value is an absolute clock time (not a relative "2h ago"/"12m" duration) so it never goes stale between the widget's infrequent background refreshes. Reads the local Room cache so it works offline and without app launch.
- The widget's default size is unchanged at 2x1, where the running event owns the single
  glance-value and the chip ends it. Two chips plus the reading need roughly 190dp and 2 cells
  give about 110–140dp, so **starting** a nap from the widget appears only when the user stretches
  it to 3 cells or more.
- **Quick Settings tile**: starts a feed from the pull-down shade and stops whatever is running,
  naps included. Its label always names which of the two a tap will do.
- App shortcuts (long-press icon) are not planned; the widget and tile cover the use case.

### Offline-first

Feeds write to a local **Room** database instantly and sync in the background (**WorkManager** with retry). Entry never blocks on network. Client-generated UUIDs make sync idempotent; conflict resolution is last-write-wins on `updated_at` (acceptable for a two-user, append-mostly workload). History and the widget work fully offline.

### Sync / "close to realtime"

Foreground polling: refetch on app open/resume plus a ~15 second poll while the app is foregrounded. No push, no websockets, no Supabase Realtime in v1 — meals ships with less than this and for two users logging ~8–12 feeds/day polling satisfies "see it without refreshing" at near-zero complexity. An in-progress feed synced to the server means the other phone shows "feed in progress, R, 12 min". Upgrade path to FCM stays open if foreground polling ever feels slow.

### History and charts

- Chronological list grouped by day; tap to edit or delete (full replacement for the notes app).
- **Feeds and naps share one timeline**, in time order. Feeds group into sessions; a nap stands
  alone, because only one event runs at a time so a nap is never part of a feeding session. A nap
  draws no duration bar — the feed bar cap is 20 minutes, so every nap would clamp to full width
  and a 35-minute nap would look like a three-hour one. Naps use the dot row the list already
  reserves for hours-scale magnitudes.
- Session gaps stay feed-only and a nap never replaces one: the gap measures feeding frequency,
  and whether the baby slept through it does not change that number.
- A sticky **Feeds / Both / Naps** filter sits at the sheet's bottom edge, in the thumb arc when
  the sheet is expanded. The day header drops terms it can no longer count under a filter.
- **The day header counts a feeding session as one feed**, as "7 feeds · 56m". A side switch or a
  top-up bottle is still one feed to a parent, so there is no separate session count and no
  bottle volume. The nap terms add an awake total, from the day chart's rule: finished wake
  windows only, and no wake-up that was not logged.

#### Naps view: awake gaps and night sleep

- **Under Naps, the spine shows time awake between naps**, end to start. The useful sleep number
  is time awake, the same reason the status card's nap block anchors on the nap's end. The rows
  appear under Naps only: under Both, two kinds of gap row on one spine would read as one
  measure. They run across the day boundary, so the morning's first nap measures from the end of
  last night's sleep.
- **A nap is night sleep when it starts inside the baby's night window**, bedtime to wake time.
  The rule uses the start only, so a parent can predict it at a glance. Night sleep keeps the
  moon and the nap purple, which the rest of the app already uses for sleep. A day nap takes a
  sun and a yellow. The glyph pair carries the split, so the split needs no word and does not
  rest on colour alone. The day header shows night sleep as its own total.
- **The night window is family data**, on the baby: `bedtimeMinute` and `wakeMinute` on
  `BabyDto`, minutes after local midnight. Both parents see the same split, unlike the theme. Null
  means not set, and the client then uses 19:00 to 07:00. It is set on a screen behind a moon icon
  in the home top bar, and saves online at once, like creating the baby.
- A night sleep belongs to the day it started, like any nap. So a day's night total holds the
  early-morning sleeps of the night before and the evening sleep of that day.
- Charts, v1: **interval pattern** (gap between feeds / time-of-day view) and **duration trend** (feed minutes per day). Feeds-per-day count and L/R balance are deferred. Naps and a configurable window landed in v2, below.

#### Charts, v2: naps and a window

- **The window is configurable**: 7d / 14d / 30d / All, in the app bar. All starts at the first
  logged event. The column width has a floor, and the floor is measured rather than chosen. The
  time-of-day chart gives one column per day out of about 337dp of plot on a 411dp screen, so 30
  days leaves 11dp a column against a 5dp mark. At 60 days a column is 5.6dp and the marks touch.
  So a column is never narrower than 11dp. A window wider than the screen scrolls sideways and
  opens on today. The value axis stays still, and all the charts share one scroll, so a day keeps
  its column down the screen.
- **The Feeds / Both / Naps filter is the timeline's**, not a second control. `HistoryFilter`
  became `EventFilter` and moved with its pill to `ui/components/`. The pill now carries no
  position of its own; the timeline adds the inset that floats it over the sheet.
- **Naps are bands behind the feed marks.** A nap is hours where a feed is minutes, so it reads as
  ground rather than as another event on the same scale. Under Naps the trend charts swap to
  slept minutes per day and time awake per day. Time awake replaced average nap
  length, and uses the day view's rule for wake windows. Under Both all five show, and shortening that is
  what the filter is for.
- The series live in `ui/charts/ChartSeries.kt` as pure functions, for the reason the timeline's
  builders do: splitting an event across midnight is where a silently wrong number would live,
  and a view model taking an `AppContainer` cannot be tested here.
- Both range queries filter on `startTime` alone, so the view model queries **one day wider** than
  the window and lets the day clamp trim it. Without that an overnight nap on the leading edge
  vanished whole.

#### Charts, v3: the day view

The question is: when does he usually nap, and how does this day compare? The answer is a new
window, **1d**, first in the picker and the default. A longer window shows the v2 trends with no
change. The picker is the one control that switches, so the screen has no tabs.

- **One page per day for the last 30 days, opening on today.** Arrows or a swipe change the day.
  The Feeds / Both / Naps pill shows on the trends only, because 1d is about sleep.
- **Time runs down the screen**, from an hour before wake time to an hour after bedtime. That
  range holds every day nap by definition, and one range for all days keeps the chart still on a
  swipe. Two lanes share one scale: the usual day in grey, and the day in colour, with night sleep
  purple at the two ends and the day naps yellow. The guidance calls this an emphasis chart, and
  a shift in position shows an early, late, short or long nap before any number is read. Only the
  grey lane has a heading. Yellow and purple mean day nap and night everywhere in the app.
- **Every nap and wake window has a label with its length only**, as "40m". The grey lane
  already shows the comparison, so the label does not repeat it. The first build added
  "· 11m shorter", "awake" and "extra" to the labels. The parents asked for these to go.
- **Three totals at the top** give the day against the usual: day sleep, night sleep and time
  awake. There are no averages. Night sleep follows the timeline's rule: the night sleeps that
  start on the day. Awake is the sum of the wake windows with a logged edge at both ends, and
  the window still open on today. On today the totals count up to now, against the usual up to
  the same clock time, and the tile says "usual by now", so a morning never reads as a short day.
  The words are neutral and use text colour, not red or green, because more sleep is not always
  better.
- On today, a now line shows where the day stops, and the wake window in progress shows "so far". After an hour past bedtime the window is no longer open: he is in bed,
  and the bed is not logged yet.
- **Each element answers one of the three questions or it is not there.** The first build had a
  nap count, a legend, woke and bed times as text, "wake-up not logged", "next nap usually …",
  a caption line, a tap for detail, and Day / Trends tabs. It felt cramped. Each one either
  answered no question or repeated what a bar already shows, so each one went.

**Measured against 338 real naps from 12 Sep to 6 Nov**, deciding the rules (`ui/charts/DaySeries.kt`):

- **Usual is the 14 days before the day**, so a day is never measured against what came after
  it. The pattern at four months moves week by week, so a short span gives the truer usual, and
  14 real days held 8 with the usual nap count.
- **Usual is the median, not the mean.** Some logged naps are 0 to 5 minutes long, and some days
  have holes in the logging. These move a mean a long way and a median hardly at all. A day with no
  naps logged is a logging hole, so it is not part of the usual. Today is never part of it.
- **A nap is compared by its time of day, not by its order.** In 14 days, a day had 3 to 7 day
  naps, mostly 4 or 5, so one extra catnap moved every later nap by one place. The usual naps come
  from the days with the median nap count, where nap 2 is the same nap each time. Each nap then
  pairs with the nearest usual nap, in time order and within 90 minutes. A nap with no partner is
  an "extra". On real data this gave usual naps at 09:20, 11:51, 14:32 and 17:08, and the three
  catnaps of 23 Oct showed as extras while the four main naps still matched.
- **A wake window is compared only between neighbouring usual events.** The window after an extra
  catnap is not the window that usually comes there, so it shows its length only.
- **The morning wake-up is often not logged.** On 9 of 14 days the last night sleep ended near
  midnight, and the next record was the first nap. So the wake-up counts only when the night's
  last sleep ends no more than 3 hours before wake time. Otherwise the wake-up is unknown: the
  first wake window has no label and is not part of any average. The Naps timeline still shows
  the long gap. It is a known follow-up.
- A usual day needs 3 days with the median nap count. With fewer, the chart shows the day alone
  and says that too few days are logged.

**Measured against 1,102 real feeds over 69 days**, deciding what is worth charting at all:

- The night is where the signal is. The mean gap between night feeds roughly doubled over ten
  weeks, 72 to 111 minutes, and night feeds fell from 55 a week to 33. **Still not charted.**
- If that chart is built, chart the **mean** night gap, not the longest stretch. The weekly
  maximum reads 386, 279, 266, 429 - noise that would suggest reversals that did not happen.
- Feeds per day peaked at 19.3 in late July and now sits at 13.5. Real, and still invisible.
- **L/R balance stays out of scope, and the data is the reason.** Weekly counts run 50/54, 58/57,
  65/64, 51/51, 43/44. The chart would report "even" forever.

## Server

Mirror of the meals server: **Spring Boot 3.4, Java 21, Gradle, JPA/Hibernate**, REST/JSON under `/api`. Schema managed by `ddl-auto=update` (entities are the source of truth, as in meals — no Flyway at this scale).

### Auth

Android Credential Manager Google sign-in → client sends the Google ID token → server verifies it, upserts the AppUser, and issues its own JWTs, exactly the meals pattern **minus** the offline-access machinery: no `serverAuthCode`, no stored Google refresh tokens (those exist in meals only for Gemini/Calendar access, which feeds does not have). Refresh token lifetime set long (90 days, rotation on) so a 3am forced re-login effectively never happens.

### Group joining

Invite code, not the meals `/join/:uuid` deep link (feeds has no web client to catch the URL and App Links verification isn't worth it for a link used once). Creator generates a short code in the app; the second user signs in with Google and enters it.

The code is **stable**: `GET /familyGroup/inviteCode` returns the group's current code (minting one on first request), so viewing it never changes it. `POST /familyGroup/inviteCode` explicitly regenerates it (invalidating the old one) behind a "Regenerate" action. The code is copyable and shareable (system share sheet) from both the post-creation screen and the in-app invite dialog.

## API contract

Contract-first like meals: `model/openapi.yaml` is the source of truth; openapi-generator produces Java server DTOs and a Kotlin/Retrofit client consumed by the app (and its widget/tile code). Surface is small: auth/login, feeds CRUD (including starting/ending an in-progress feed), baby, group + invite code.

## Repo layout and deployment

Monorepo (this repo): `android/`, `server/`, `model/`, `k8s/`. Meals' multi-repo split serves publishing and deploy cadences this project doesn't have.

- Server image built with `bootBuildImage`, pushed to the existing self-hosted registry, deployed to the **existing k8s cluster via ArgoCD** (new application, manifests in `k8s/`), following the meals DEPLOY.md playbook.
- Database is a **new Supabase project** (isolation from meals; free tier is ample), connected over plain JDBC via Supabase's connection pooler — Supabase is hosted Postgres only, no Supabase SDK/auth/realtime anywhere.

## Historical data import

One-off import of the existing notes-app history: export/paste the notes text, parse it with a throwaway script (parse output eyeball-verified before load), insert via SQL or an admin endpoint. Not an in-app feature.

### Theme

A parent picks the app's colours on a theme screen, reached from a third icon in the home top
bar. Nine presets, six dark and three light, plus one hand-made theme.

- A theme is **eight colours**: the background, the chrome accent, the five event accents (L, R,
  bottle, nap, day nap) and the stop colour. A preset and a hand-made theme are the same type, so one code
  path serves both.
- **Text is never picked.** The app derives every foreground by WCAG contrast ratio from the
  ground it sits on, and picks whichever of the theme's two tones reads better. This is what
  makes free choice safe: no six colours a parent picks can hide the words. It also removed a
  latent defect — the old single fixed near-black glyph colour held only because every accent the
  app shipped was light.
- **The default is unchanged.** Candlelight holds exactly the colours the app shipped with, and
  the derivation is calibrated against the hand-tuned scheme it replaces. Measured over the 15
  Material slots the app reads, 7 land exactly and the worst drifts by 5/255.
- **The theme stays on one device**, in `SharedPreferences`. It is a display preference, not
  family data, so the two parents can differ. No contract change, no server field, nothing syncs.
- The **dark-only commitment is revised, not dropped.** The nocturnal default stands, and the
  reason still holds: warm dark light preserves night vision at 3am. A parent who reads the
  history in daylight now has an answer as well.
- The widget follows the theme through the same refresh hook a new feed uses. The Quick Settings
  tile carries no colour and is unaffected.
- A light theme forced a fix: the app draws edge to edge and nothing set the system-bar
  appearance, so white status-bar icons would vanish on a light ground.
- **Day nap was added after the theme shipped.** Its yellow sits near R's amber, and near Pine's
  gold bottle, and differs from them in luminance, which `looksAlike` accepts. Each preset's
  day-nap colour was searched for against the same rules `PaletteTest` and `DeriveTest` apply:
  glyph contrast of 4.5:1 and no look-alike with any other event accent. Pine is the closest
  pair, so there the sun and bottle glyphs do most of the work. A custom theme saved before day
  naps existed takes its base preset's day-nap colour, rather than falling back to the default.
- The editor **warns and does not refuse.** Two event accents that converge in both hue and
  lightness raise a line of text. Telling a nap row from a side row at 3am is what those colours
  are for, but the choice stays the parent's.

## Out of scope for v1

- FCM push / background realtime
- Multiple-baby UI (schema supports it)
- Feeds-per-day and L/R balance charts, CSV export
- Day naps on the Trends charts. Trends draws every nap in the nap colour; the day and night
  split is on the timeline and the Day tab only.
- **Google Home voice for naps.** `GOOGLEHOME.md` records that Gemini does not surface custom
  mode state, so a `last_nap` mode would land in that same gap. The integration already has the
  precedent that a type can stay app-only: bottles are deliberately app-only too. Voice start and
  stop still end a running nap, so the server cannot contradict the one-event rule.
- **A shared theme.** The theme is per device by decision, not by omission. Making it family-wide
  would need a contract change, a server field and sync, and it would let one parent's choice
  override the other's with no way to differ.
- **More than one saved custom theme.** One editable slot. A second would need a naming and
  management UI for a preference a parent sets and forgets.
- iOS and web clients

Shipped since v1, so no longer out of scope: bottle feed entry UI (commit `8d77b7b`).
