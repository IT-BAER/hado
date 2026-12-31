# Changelog

All notable changes to HAdo will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.4.3] - 2026-12-31

### Changed
- Ticking in the widget is instant: the item closes with a short animation and syncs in the background, so you can tap one item after another. It only comes back if Home Assistant refuses the change or does not answer within 15 seconds

### Fixed
- The widget no longer jumps back to the top of the list when you tick an item or it refreshes (Android 17 QPR2)
- A scrolled widget list no longer moves when an item further up is ticked in the app, in Home Assistant or in another widget
- A tick is no longer lost when you tap several items quickly or Android ends the app during the sync
- Local Mode: an item can no longer get lost when the app and the widget save at the same moment
- One item without an ID or title no longer stops the whole widget from updating or crashes the app
- With several servers, one that does not answer no longer delays the widgets of the others
- Moving to a new phone no longer copies the saved login, which only works on the old phone

## [1.4.2] - 2026-12-28

### Added
- Carousel for widgets with several lists: one list at a time, switch with arrows or dots (Widget settings > Layout) (thanks @heit88)
- Corner refresh button for widgets without a title bar (Widget settings > Appearance) (thanks @heit88)

### Fixed
- The app no longer freezes when you scroll while the widget is updating
- Location reminder blueprint: tapping the notification opens the list in HAdo; re-import the blueprint to get it (thanks @chelming)
- Widget items no longer stay locked if Android ends the app while a tick is sent
- Location reminder blueprint: a selected Home zone now also works when your Home Assistant location has another name
- The widget no longer falls back to an older state when two updates overlap
- "Hide list name" in the widget settings can be changed while Home Assistant is unreachable
- Settings: lists can be moved with TalkBack, and the page scrolls while you drag a list
- Home says so when all lists are hidden, instead of telling you to create one

### Changed
- Settings section "List Icons" is now called "Lists"
- Fewer background refreshes: a change in the app only refreshes the widgets of that server

## [1.4.1] - 2026-11-20

### Fixed
- The widget updates right away again: changes made in the app now show on the widget, and ticking an item on the widget redraws it even when the system holds back background work (reported on HyperOS)
- Hiding or showing a list in Settings no longer switches the home screen to the neighbouring list

### Added
- Hide lists you don't need on this phone: Settings > List Icons > Hide. Hidden lists are kept per server and drop out of the home screen tabs; a `hado://list/<entity_id>` link still opens them (thanks @chelming)
- Reorder lists with the drag handle in Settings > List Icons; the order is shared with the home screen tabs (thanks @chelming)
- Home Assistant blueprint that notifies you when you arrive at a zone with open items on a matching list; tapping the notification opens the list in HAdo. Import it from the README (thanks @chelming)

## [1.4.0] - 2026-10-16

### Added
- Quick add from the widget: tap + next to a list name to add items in a small card above the keyboard, without opening the app
- The quick add card stays open for the next item and offers Today, Tomorrow or a date when the list supports due dates
- Add items by voice: tap the mic in the quick add card; the recognized text is filled in for you to check
- Optional mic button on the widget: Widget settings > Voice button
- Hide the list name on a widget that shows only one list: Widget settings > Hide list name
- Deep link `hado://list/<entity_id>` (e.g. `hado://list/todo.shopping`) opens HAdo on that list, handy for Home Assistant notification buttons (thanks @chelming)

### Changed
- Tapping a list name on the widget still opens the full list; the new + opens quick add

## [1.3.0] - 2026-10-08

### Added
- Sign in to several Home Assistant servers, for example home and a holiday flat: Settings > Servers > Add server
- Each widget shows the lists of one server; pick the server in the widget settings
- Give each widget its own title instead of "HAdo"
- Switch servers from the top bar of the app when more than one server is signed in
- Rename a server, or sign out of one server and keep the others
- A widget whose server was signed out says so and points to the widget settings

### Changed
- Overdue reminders check all signed-in servers; the reminder list selection is stored per server

### Fixed
- The app keeps the Home Assistant refresh token after a token refresh, so the sign-in no longer runs out

## [1.2.0] - 2026-09-15

### Fixed
- Due times follow the Android 24-hour setting, so they show AM/PM when 24-hour format is off

### Added
- Move an item to another list: long-press an item, tap "Move to list" and pick the target list
- Moving keeps the title, description, due date and done status when the target list supports them
- Before you move, the list picker warns when a target list would drop the description, the time, the due date or the done status
- If Home Assistant cannot remove the item from the old list, the item stays in both lists and nothing is lost

## [1.1.7] - 2026-08-28

### Added
- The widget refresh interval is now a slider from 1 to 60 minutes, instead of five fixed choices
- Below 5 minutes the slider warns that refreshing that often drains the battery and that Android may still delay refreshes while the screen is off

### Changed
- Widgets previously set to 1, 2 or 4 hours now refresh every 60 minutes, the new maximum

### Fixed
- Overdue reminders no longer fail when notification permission has been denied

## [1.1.6] - 2026-08-23

### Changed
- Updated the app to target Android 16 (API 36) to meet Google Play's target API level requirement
- Upgraded the build toolchain to Android Gradle Plugin 8.9.3 and Gradle 8.11.1

## [1.1.5] - 2026-08-21

### Fixed
- Dragging items to reorder them no longer jumps or lands in the wrong place, including lists with wrapped titles or due dates
- Adding an item from the widget's list view no longer scrolls the input field out of sight, so you can keep typing the next one
- Failed changes are no longer silent: if Home Assistant cannot be reached, adding, completing, or deleting an item is undone and an error message appears
- Settings and item updates always reach the widget they belong to when more than one widget is placed

### Changed
- "Checkbox only" now says which surface it applies to, since the app and each widget have their own setting

## [1.1.4] - 2026-06-22

### Added
- New item position: choose whether added items land at the top or bottom of a list, matching the Home Assistant web UI
- Checkbox-only mode in the app: only the checkbox marks an item done, while tapping a row opens its details
- Auto-hide completed items: keep the completed section collapsed when you open a list
- Widget item details now open as a popup over your home screen instead of opening the app, with in-place editing of title, description, and due date
- Completed translations for the new settings across every supported language

### Changed
- Adding an item to the top of a list no longer issues a redundant reorder request when Home Assistant already placed it first

## [1.1.3] - 2026-05-15

### Added
- Drag-to-reorder lists in the main app: long-press any list chip to pick it up and drag left or right to change the order; order is persisted across sessions
- Drag-to-reorder lists in widget settings: long-press the drag handle (⠿) on any list row to pick it up and drag to a new position; widget renders lists in the saved order

## [1.1.2] - 2026-05-08

### Added
- Optional due and overdue item notifications with per-list filtering, configurable lead time, repeat cadence, and quick actions for Later and Done
- In-app language picker with Android per-app locale support for all supported HAdo languages
- Completed translation coverage for the latest notification, language, and MDI icon strings across every supported locale

### Changed
- Home overview header now uses a tighter compact layout with clearer done and overdue status pills
- The add-item editor no longer applies top-bar padding when launched without the top app bar, keeping full-screen widget launches properly aligned

### Fixed
- Logging out now cancels scheduled reminder work, and signing in or switching to Local Mode reschedules it cleanly
- Notification list filters now self-heal when available to-do lists change, preventing stale saved selections from breaking reminder settings

## [1.1.1] - 2026-05-01

### Fixed
- Due date off-by-one error: The date picker now correctly handles UTC/Local time conversions so selected dates no longer shift by a day in certain timezones
- Login "www. error" toast: Replaced raw network exception messages (like "www.host: Unable to resolve host") with user-friendly descriptions and added URL validation to catch malformed addresses early


## [1.1.0] - 2026-04-24

### Added
- New list icon picker with direct typed `mdi:*` search, live preview, inline suggestions, and native MDI defaults; compatible emoji and MDI choices can sync upstream while custom images remain local-only
- Pull-to-refresh on every list editor: swipe down to force a fresh fetch from Home Assistant (or local store in local mode)
- Scroll animation fix: items no longer appear to reorder or shuffle when scrolling fast through a list — enter animations now only play for truly new items

### Changed
- The inline add row now stays above active items, and newly added items are inserted at the top in both the app editor and widget editor
- Newly added Home Assistant items are now moved to the top immediately after creation, so the refreshed persisted order matches the optimistic UI order
- Rapid check/uncheck taps on the same item are now debounced (350 ms) and coalesced — only the settled state is sent to Home Assistant, eliminating out-of-order API races
- Toggling an item now reverts its optimistic state if the Home Assistant API call fails, instead of leaving the item in a wrong state
- The widget editor now shows the list icon and list name directly in the top app bar, freeing more vertical space for items and the add row
- List icons now use a shared fixed-size preview across the editor, home overview, app settings, and widget settings so emoji and custom image icons stay visually aligned

### Fixed
- Expired or revoked Home Assistant sessions now clear saved auth state and return cleanly to the login screen instead of bouncing between screens in a 401 loop
- Tapping a list chip in the home editor now moves the horizontal pager to that list again; chip taps and swipes stay in sync
- Newly added items now animate existing rows downward instead of snapping when the optimistic temporary row is replaced by the confirmed item
- The Local Mode button on the login screen now uses a readable high-contrast style instead of a barely visible outline treatment
- Custom list images are now center-cropped before being stored and render as proper circular icons instead of malformed stretched thumbnails
- Non-admin Home Assistant accounts now fall back cleanly to local-only custom icons and show a note instead of attempting admin-only entity icon updates
- Reopening the list icon picker now shows the active MDI or emoji selection again, inline icon suggestions no longer dismiss the keyboard, and restoring the default icon now returns to the native `mdi:clipboard-list` list icon

### Security
- Updated Glance widget library from 1.1.0 to 1.1.1 to address CVE-2024-7254 (protobuf vulnerability in transitive dependencies `glance-appwidget-proto` and `glance-appwidget-external-protobuf`)

## [1.0.5] - 2026-04-23

### Added
- The currently open list now refreshes in the background about every 5 seconds while the home screen is visible, so changes from other users show up much faster
- New opt-in widget setting “Focus add field on open”: tapping a list title on the widget can now automatically focus the new-item input and open the keyboard
- Main app header now includes a purple heart support action that opens an optional external support dialog for Buy Me a Coffee and PayPal
- Widget settings now end with a `"💜 Support"` section that links to the same optional external support pages

### Changed
- Home list loading now uses a per-list cache and deduplicated item requests instead of letting each embedded page fetch on its own

### Fixed
- Swiping between lists no longer triggers duplicate `todo.get_items` bursts that could hit Home Assistant 429 rate limits
- Short `Retry-After` rate-limit responses are now retried once while the existing cached list stays visible
- Swiping between home lists now auto-scrolls the selected list chip into view so the active list stays visible

## [1.0.4] - 2026-04-22

### Added
- Widget settings now include a global switch to show or hide list title icons

### Changed
- Widget settings redraw immediately from cached widget state while a background refresh still updates live Home Assistant data

### Fixed
- Widget loading placeholder now uses a centered, rounded card style instead of a bright white overlay
- Widget list headers now fall back to the default list icon when custom icon data is missing or stale

## [1.0.3] - 2026-04-21

### Added
- Inline home list editing with drag-to-reorder, long-press item details, shared editor behavior, and horizontal swiping between lists
- Home overview now shows resolved list icons, and the editor reclaims vertical space while typing by hiding the overview strip
- Per-widget item height control and a dedicated widget loading placeholder during startup
- Extended translations for the new app and widget UI copy across all supported locales

### Changed
- Refreshed the app UI across login, home, settings, and Material 3 theme tokens, shapes, and spacing
- Widget refresh interval is now configured per widget instance instead of globally, and widget schedules are created and cancelled per widget
- Widget title area now opens the app directly while the refresh action stays refresh-only

### Fixed
- While adding items inline, the active field stays visible after Enter and a second Back after closing the keyboard restores the full layout instead of exiting the app
- Widget toggles are now optimistic across widget instances, show a pending state while syncing, and revert cleanly if Home Assistant update fails
- Build support and warning cleanup for `compileSdk 35`, including AGP 8.7.3, Gradle 8.9, deprecated UI API cleanup, and preserved debug symbols for `libdatastore_shared_counter.so`

## [1.0.2] - 2026-04-15

### Changed
- Widget settings: back gesture/button now saves changes instead of discarding them

### Added
- Full i18n support for 10 languages: English, German, Spanish, French, Portuguese (Brazil), Dutch, Russian, Japanese, Korean, Chinese (Simplified)

## [1.0.1] - 2026-04-13

### Fixed
- Release build: added ProGuard keep rules for widget data classes (`WidgetListData`, `WidgetSettings`, `RefreshTokenResponse`) that R8 was obfuscating, breaking Gson serialization
- Release build: extracted local `SimpleState` classes to shared model package covered by existing keep rules, fixing HA API state parsing
- Release build: added `@SerializedName` field preservation rule for R8 full mode (default in AGP 8.5+)
- Release build: added `android:usesCleartextTraffic="true"` to allow HTTP connections to local Home Assistant instances
- Added ProGuard keep rules for LocalTodoStore inner classes and Gson TypeToken

## [1.0.0] - 2026-04-09

### Added
- Material3 home screen with multi-list management
- Glance 1.1.0 home screen widget with multi-list support
- OAuth2 authentication with Home Assistant
- Long-Lived Access Token authentication fallback
- To-do item creation, editing, completion, and deletion
- Drag-to-reorder items (via WebSocket)
- Item descriptions with Markdown support (Markwon)
- Due date and due time support with date/time pickers
- Overdue item highlighting
- Dynamic relative due dates (Today, Tomorrow, In 3d, etc.)
- Full-screen list editor (Google Keep-inspired design)
- Item detail dialog (long-press) with description and due date
- Customizable widget appearance (font size, background opacity, compact mode)
- Per-list icon customization (emoji, image, or disabled)
- Show/hide widget title setting
- Checkbox-only interaction mode for widget
- Show/hide completed items in widget
- Configurable refresh interval (15m / 30m / 1h / 2h / 4h)
- Proactive OAuth token refresh (prevents 401 errors)
- Dark and light theme support (follows system)
- Adaptive launcher icon with monochrome support
