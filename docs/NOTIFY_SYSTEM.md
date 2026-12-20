# Announcements & notifications (`notify/`)

Admin-published content pulled by the launcher from a Supabase project (read-only anon key,
row level security exposes only live rows). Writes happen only from the private admin panel.

| Piece | Role |
|---|---|
| `NotifyConfig` | project URL, anon key, channel ids (`cs_announcements`, `cs_virtual_lan_players`, `cs_activity`), job id, poll interval (3 h) |
| `NotifyApi` | tiny PostgREST client (`HttpURLConnection`): fetch rows, post delivery events, download images |
| `NotifyStore` | SharedPreferences `cs_notify`: anonymous device hash, shown/dismissed/delivered ids, last sync |
| `NotificationSync` | fetches `notifications`, records every row in the Notification Center and posts real Android notifications (channel `cs_announcements`, HIGH) while the announcements category is on; `update` kind is only delivered to builds older than `version_code`; tap → `LauncherActivity` (`handleIntent`: opens URL, the Updates page, the Notification Center or the crash screen) |
| `NotifyJobService` | `JobScheduler` periodic job (persisted, any network) → `NotificationSync.sync` |
| `AnnouncementController` | fetches `announcements`, waits while onboarding/tutorial is busy, shows one `fullscreen` (Dialog, dimmed) and then one `card` (slide-in on home, auto-hide 18 s) per process |

Hooks: `LauncherActivity.onCreate` (after the first-launch chain, only once the policy is accepted)
and `onNewIntent`. `VirtualLanService.notifyNewPlayers()` posts a "X joined your room" heads-up
notification (channel `cs_virtual_lan_players`) for every `PLAYER_JOINED` event on the host.

Repeat rules: `show_once=true` → once per device; `show_once=false` → every launch until the user
dismisses or taps the button. Notifications are delivered once per device; items created more than
24 h before the launcher first ran with this module are skipped (no replay of old news).

## Notification Center (`notify/NotifyCenter`)

One history of everything the launcher wanted the player to know, plus unread counts and
per-category system-shade toggles:

- **`NotifyCenter`** — SharedPreferences `cs_notify`, key `center_entries` (JSON, capped at 100,
  deduplicated by id). `record()` only writes history (always safe, any thread);
  `recordAndNotify()` additionally rings the system shade **once**, and only when the entry is new
  and its category toggle is on. Categories: `announcements`, `friends`, `updates`, `downloads`,
  `crash` (pref `cat_on_<cat>`, default on). History is never gated by a toggle — muting only
  silences the shade.
- **`NotificationCenterFragment`** — the list UI (toolbar: mark-all, category dialog, clear;
  rows with category icon, relative time, unread dot). A tap marks the entry read and performs
  its action: open URL, Updates page, crash screen, or a friend chat. Opened from the **bell on
  the home banner** (`home_banner_bell`, unread badge `9+` cap) and from notification taps
  (`EXTRA_OPEN = center`).
- **`NotifyCenter` categories → sources**: announcements ← `NotificationSync.sync` (always
  recorded); friends ← `FriendsNotifier.show` (recorded even when the shade is off); updates ←
  `UpdateManager.showPopup` (id `update-<versionCode>`, so once per version); downloads ←
  `Downloader.runDownloads` after a run that really fetched files over the network
  (cache hits don't count — `mNetworkFetches`); crash ←
  `GameCrashActivity.recordFixInNotifyCenter` after Auto Fix finishes (FIXED / FAILED /
  ROLLBACK_INCOMPLETE).
- **Channels**: announcements keep `cs_announcements` (HIGH); local events post to `cs_activity`
  (DEFAULT, created in `NotificationSync.ensureChannels`); friends reuse `cs_friends`. Every
  local notification carries a "View all" action that opens the center.
- **Routing**: `NotificationSync.handleIntent` reads `EXTRA_OPEN` (`updates` | `center` |
  `crash`) and navigates with `Tools.swapFragment` / a `GameCrashActivity` intent, guarded by
  `WelcomePolicy` + `StorageRoot` the same way as the other shortcuts. Friend taps keep using
  `EXTRA_CHAT` → `LauncherActivity.openChatFromIntent`.
