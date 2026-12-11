# Auralore

English | [简体中文](README.zh-CN.md)

The model continues the story from your direction. Diary entries, body data, items, calendars and dates, and
world-building notes are created and updated by the model in a `<novel-state>` block at the end of each reply.
This project is **Android only**: `android/` is a native Kotlin + Jetpack Compose client, and the former web
app has been removed.

## Run (Android)

`android/` is a native Kotlin + Jetpack Compose client, minSdk 26 / targetSdk 35. It needs JDK 21 and the
Android SDK (`sdk.dir` in `android/local.properties`):

```sh
cd android
./gradlew assembleDebug          # output: app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # unit tests
```

When the phone cannot reach the model service directly, forward the port first:

```sh
adb reverse tcp:8000 tcp:8000
```

Set the model service URL and model name in Settings. Both OpenAI-compatible and Anthropic-compatible
protocols are supported; leaving the key empty sends requests without an authorization header.
Settings also carry the sampling temperature (0 – 2; leave it empty to send none and use the model's default),
the interface language (中文 / English) and the theme (light / dark / follow system).

## Features

- **Direction → story**: send a direction each round; the model streams the story and appends a structured state block.
- **Panels**: diary, body data (organ states), items, calendars and dates, characters, relations, places and
  world-building notes are maintained by the model; tapping an item inserts it at the cursor in the input box.
- **Next-idea suggestions**: the model returns a few directions in the state block's `suggest` field.
  They appear as chips above the input box, never in the story text, and are replaced wholesale each round —
  a round without a state block discards the previous suggestions.
- **Rewrite a selected passage**: long-press the story, select a passage and write instructions.
  The model rewrites only that passage and it is replaced in place; undo restores the original text.
- **Thinking and live output preview**: while generating or rewriting, one line each of the latest
  "Thinking" and "Output" text is shown above the input box, so you can tell whether the model is still producing.
  It disappears when the request ends. The model's reasoning chain (`<think>`, `reasoning_content`, Anthropic thinking
  deltas) is stripped out of the prose as it streams: afterwards it stays in a "Thinking" panel under that round and
  can be expanded again.
- **Per-round change tags**: whatever this round's state block changed in the panel data is listed as chips at the end
  of the round — "Characters +1", "Relations +3", "World +1", "Items +4", or a specific place / date that was touched —
  so it is obvious what the model actually did.
- **Context injection and call monitor**: tapping the context watermark in the project header (or the menu item with
  the same name) opens the monitor: the current context is broken down into system rules and premise, structured state
  injection, past summaries, active story rounds and the pending input, with a button to compress the oldest 65% of the
  story by hand. Below it is every model call this project made — continuation, tool lookup, compression, backfill,
  format self-correction, rewrite, rule check, colour meaning — with its duration, speed and token counts.
- **Panel data can be edited by hand**: the diary, items, characters and world-building tabs can add entries from their
  header, and every entry can be edited or deleted, so changing one line does not require steering the model into it.
  Relations and places can be connected, disconnected and re-described on the graph; the date tab can edit date notes
  and colour meanings; the body tab stays read-only. The
  "Items / Characters / Places / World" chips above the input box insert a reference to that kind of entity at the cursor.
- **Quick jumps**: opening a project lands on the latest round immediately, and two small round buttons at the
  bottom-right jump to the start or the end of the *current* round — the round at the top of the screen. Each appears only
  when that round is not already fully in view, and it never jumps somewhere else in the project.
- **Backfill data from the prose**: the project menu item asks the model for a state block only, filling in
  calendar / date / body / item / diary entries that the story already mentions but the structured data is missing.
  It only fills gaps: nothing existing is rewritten or removed, and the next-round suggestions are left alone.
  The "Backfill" button in the panel header lets you pick the model (from the current service, or typed by hand) and the
  types to fill, so only the selected categories are written.
- **Specify a calendar and refill colour meanings**: the backfill dialog can name the calendar to generate
  (name, description, months per year, days per month). Once a calendar is named, its shape is yours — the model
  cannot change it — but any *other* calendar the model reports under `calendars` is created as well instead of being
  swallowed by the named one: a story may have several calendars, each with its own purpose.
  You can also limit the generated dates to a range (`41-1-1` ~ `41-6-30`); dates outside it
  are not created. With "Refill color meanings" on, the meanings the model writes overwrite the same colour while colours
  it does not mention are kept. The range is a filter, not a demand to list every single day in it: one backfill writes at
  most 40 dates, preferring the days the prose actually mentions. If the model output is cut off by the length limit,
  the entries that were written completely are still parsed and saved instead of the whole block being dropped.
- **Automatic calendar updates**: the model can attach a rule to a calendar (`rule`); the app then works out those days
  itself, so the model no longer has to regenerate the same dates every round. Three kinds are supported: `cycle`
  (every n days), `monthly` (fixed days of each month) and `note` (a written rule only). The date panel shows the rule,
  and calendars that carry one are marked with a ↻ in the calendar switcher; `"rule": null` cancels it. When a backfill
  limits the date range, rule-generated dates stay inside it as well.
- **Rule checks on a virtual date**: a rule is only useful if it lands on the right days, so the model can test it
  before trusting it. Writing `calendarProbe` into the state block —
  `{"calendar": "name", "year": 41, "month": 6, "day": 1, "rule": {…}}` — makes the app work that rule out for the
  given virtual date and report the result back to the model, which then corrects the rule and tries again. The probed
  days are never written into the project's date list, and the calendar keeps its own rule until the model confirms it
  with `"calendarProbe": null`. The date panel shows the latest check report next to the rule, and the report stays
  there after the model confirms the rule. If the model does not answer within three minutes the check gives up
  instead of leaving the interface stuck on "asking the model to check the rule".
- **A rule change only drops empty automatic dates**: when the model rewrites a rule, the days the app had generated
  from the old rule are recomputed — but only the ones that are still empty. A day the model wrote a note, a passage
  or a body record on is never deleted, and its label follows the new rule.
- **Colour meanings have to mean something**: a meaning that is only a hex code (`#3c6b8a`) counts as no meaning at
  all. The colour is kept, the code is not stored as a description. The panel used to stop at "Unnamed colour"; now the app
  asks the model for the missing description, handing over the days that use each colour as context, and the model writes a
  real meaning back into the `colors` of that calendar. Only the colours are touched — the rule, the calendar shape and
  existing dates are left alone. At most two rounds are asked; if the model still refuses, that colour is remembered and
  never asked about again, so no tokens are burned on it every round.
- **Calendars bound to characters**: writing a calendar name into a character's `tags` binds that calendar to the
  character — their time is counted in that reckoning. Tags are listed on the character card, and a tag that names a
  calendar is drawn in the calendar style with a calendar icon. `tags` replaces the whole set each time;
  use `tagsRemove` to drop a single tag.
- **World building**: the model keeps a set of named notes (name + description) about places, factions, rules and
  history. A new setting in the story becomes a new note; an existing setting is rewritten under the same name.
  They have their own panel tab, and "World" can be picked as a backfill type as well.
- **Model tool calls**: while continuing the story the model may call tools to look up project data and write from it.
  Four read-only tools are built in: `get_character_status` (where a character is, overall state, organs, relations,
  tags), `get_calendar_dates` (the shape of every calendar and the dates it holds, optionally filtered by a range),
  `get_world_info` (world-building notes, places with the characters in them, item states and origins — filterable by
  category and keyword) and `get_story_records` (full diary text, body history snapshots and past summaries).
  The prompt only carries summaries and recent data relevant to the current scene; the model looks up exact details
  itself when it needs them.
  Tools are optional — switch them off in settings — and a service that does not accept the `tools` parameter falls
  back to a plain request with one notice. A single round makes at most 4 tool rounds; what the model looked up and got
  back is shown live as "model is looking things up (n/4)" and stays with that round for later reading.
- **Characters / relations / places**: a project can hold many characters, each with a card carrying its
  role, overall state and organs. The relations tab draws a character graph, and the places tab draws every
  environment together with the characters that appear in it. Both graphs support dragging, pinch-zoom and tapping a node
  for details; node chips keep a fixed size and never overlap, and relation labels step aside to avoid nodes.
  Legacy "body data" is not turned into characters by itself: the model may claim it with `claim` while backfilling, and
  unclaimed organs show up as "unassigned" in the body tab.
- **Self-correcting structured output**: the state block, the backfill block and a rewritten passage are checked
  against the format before anything is saved. When a block does not fit — malformed JSON, a field the app cannot
  parse, a colour that is not a hex code — the original output, the reason and the rules are sent back to the model and
  it is asked to fix its own mistake; the round is then re-checked. The loop repeats until the output is valid and has
  no round limit. Two things keep it finite: it stops when the model hands back the very same broken output again, and
  the request can always be stopped by hand. The story text itself is never touched by this loop.
- **Token accounting and output speed**: the project list shows how many tokens each project has used and the total
  for all of them; inside a project the header shows the speed of the last reply in tokens per second.
- **Output prompt**: the project menu item "Output prompt" holds a system prompt for this project only; it is
  appended on every continuation so you can pin down style, pacing and point of view. Leave it blank for none.
- **Several model providers**: settings can keep several providers (name, address, protocol, model) and switch
  between them freely. Each provider may carry its own key, which is preferred while that provider is active; leave it
  empty to fall back to the shared key in settings. After switching, "Fetch model list" and the backfill dialog both
  talk to the new address.
- **Automatic retry**: when a round fails with a transient error (network, broken stream, server 5xx / 429)
  it is retried up to twice; partial text is cleared before each attempt and the UI shows "retrying (n/2)".
  The same retry covers the backfill, the rewrite and the model's own self-correction — a broken stream no
  longer ends those at once. If the story does not fit in the model's context, the backfill compresses the
  oldest part first and tries again.
- **Context usage and automatic compression**: the limit and per-round usage reported by the model are authoritative;
  once the reserved output no longer fits, the oldest 65% of the story is compressed into a summary.
- **Import / export**: a JSON file shaped as `{ format: 'novel-demo-projects', version: 1, exportedAt, projects: [...] }`.
  Importing replaces projects with the same id and keeps the rest.

## New in V3

- **Only you move the date**: the model may create the very first date of a project and nothing more. Any later date it
  writes has no effect and only leaves a suggestion for you to accept or dismiss. "Next day" applies at once;
  "jump to another date" opens a preview first — the date records filled in for every skipped day, the character states
  on that day (the UI says so plainly when there is no history and the current state is reused), and whatever the
  calendar rules work out for that day. Confirming jumps and then has the model write the diary for the skipped days
  (not for the day you land on). Once eight or more rounds are written on one day, the app suggests moving on.
- **Create characters / places / background by chat**: the character, place and world-building tabs each have a
  "Create by chat" button that opens a full-screen conversation. As soon as the model settles one entry it is saved to
  the project and to the library immediately, instead of being batched to the end. The page only adds; it never deletes.
- **Plugins**: everything the model may rewrite in the panels can be handed to a plugin script. The plugin tab imports
  plugin files, asks the model to write one, toggles and runs them, and shows the permission list and the run log.
  Scripts run in a sandbox (no files, no network, no Java classes, with an instruction budget and a timeout) and the host
  checks the result entry by entry afterwards: only the panels and fields the plugin declares, no deletions unless it
  declared them, new entries need a non-empty id, at most `maxChangesPerRound` changes per round, and **a plugin can
  never move the current date**. Plugins the model creates start disabled; when the model rewrites an *imported* plugin
  the change is kept as a pending revision until you compare before / after and approve it.
- **Bundled plugins**: `plugins/` ships three ready-to-import plugins.
  - "生理期追踪" (cycle tracking) keeps the cycle of every character tagged `生理期` — cycle day, menstrual / follicular /
    ovulation / luteal phase, fertile window, hormone and discharge changes — and writes the next 30 days of schedule into
    the date notes, creating the missing days. The first time a character is bound, the plugin draws that character's own
    parameters (cycle length 21–35 days, period length, luteal length, secretion factors) and a random cycle day to start
    on; the draw happens once and is kept from then on. Ovulation follows "cycle length − luteal length" instead of a fixed
    day 14; tag a character `周期28` to pin the cycle length yourself.
  - "消化系统" (digestive system) tracks thirst / hunger / bladder / bowel urgency for characters tagged `消化系统`;
    bladder and bowel urgency at the top cause an accident and reset, thirst or hunger at the top kills;
    the tags `饮水` / `进食` / `排尿` / `排便` clear the matching one.
  - "生理系统" (physiology) turns the cycle into a full physiological state for characters tagged `生理系统` or
    `生理期`. It keeps five cards per character — reproductive cycle (phase, cycle mode, contraception, cramps,
    hormones, menstrual flow and its instant surge, uterus, lesions, accompanying whole-body signs), vaginal
    environment (solid and liquid foreign objects with position, viscosity and temperature, retention time, mixed
    body fluids, drug residue and its form, irritation, discharge, Skene's gland, residual urine, internal pressure,
    overflow, mucosal integrity, microflora and pH, smell, wall temperature, urethral state and swelling, sampling
    marks), vaginal shape (length, tightness, dilation, motion, depth reached, cervix contact versus entry, cervical
    dilation and fixed dilation, uterine cavity objects, hymen, mucosal congestion, pelvic-floor fatigue),
    sensation (pleasure, pain, fullness, burning, soreness, spasm, dragging, numbness, itching, urge to urinate,
    foreign-body awareness, cool-warm sensation, refractory period, uterine pressure, urethral irritation, lesion
    discomfort, overall state) and the vulva (protective product with wear time, panty and outer-garment pressure,
    dampness, friction, swelling, clitoral / perineal / skin / pubic-hair state, deposits). Every number is a 0–100
    relative scale plus a short phrase — a writing aid, not a measurement. Names and amounts of foreign objects are
    decided by the model; actions written into the story (taking something out, washing, douching, sampling, applying
    a drug) are picked up by the plugin itself, with negated sentences ignored. Retention, arousal, friction and drugs
    feed back into each other. The plugin's own ledger (baselines, retention hours, absorption caps, overflow totals,
    aphrodisiac and refractory timers, death flag) lives on a separate organ: it is not shown on the panel but it
    still drives the state.
    - The model and the plugin split the fields in two layers: the model only fills the *event-driven* items
      (foreign objects, drugs, depths, garments, overt sensation changes), while the *derived* items — microflora and
      pH, smell, wall temperature, congestion, pelvic-floor fatigue, accompanying signs, dragging / itching / numbness
      / urgency / foreign-body / cool-warm sensation, refractory period, instant flow — are computed by the plugin
      itself from the other values, and the model may override one only when the story explicitly describes it.
    - The plugin reads the story sentence by sentence and attributes each clause to a character, so actions like
      "the doctor swabbed *her*" count even when the name only appears mid-sentence; when the prose name does not
      match the character at all (a story writing 林岚 for a character tagged `Lin Lan`) a single bound character
      still gets the whole text. Events found in the prose override what the model answered.
    - Fields that are usually empty or zero (urethral object, sampling marks, douching, lesions, most medical and
      extreme items) are hidden from the card until something actually happens; the ledger keeps every number either way.
    - If the story says a character dies (or the digestion plugin reports it), her cycle numbers are kept and the card
      ends with "已死亡" instead of being wiped; the death is remembered in the ledger, so she does not come back
      next round.
    - At most two characters are processed per round: the ones who show up in the prose first — and one slot is always
      left for somebody who did not, so two regulars cannot starve the rest. The others take turns.
      The sandbox gives each panel one million instructions per round and handling one character costs roughly three
      hundred thousand, so without this cap a project with many tagged characters would blow the budget and the whole
      round would be wasted. Elapsed time is computed from the last processed round, so a character who was skipped
      catches up the next time (up to four rounds of short-term decay).
    - Only the last thousand characters of the prose are read: the host hands over at most four thousand per round and
      the events of a round are written in its later part — the older text was already counted last round, and scanning
      all of it is far too expensive for the sandbox's regex engine.
- **Plugin hints**: a plugin file may carry `hints` (at most 8 lines, 200 characters each). Once you enable that plugin the
  hints are appended to the system prompt so the model knows how to cooperate (for example: when a character drinks in the
  story, tag them `饮水`); a disabled plugin injects nothing, and the injected block says plainly that these are the
  plugin's own notes, not host requirements. Rewriting an *imported* plugin never changes its `hints` — only
  re-importing the file does.
- **The graph can be edited**: besides dragging, pinching and tapping nodes, the relation and place graphs can connect,
  disconnect and re-describe. In connect mode two taps on two nodes draw a line; a node that is already selected
  becomes the starting point, so after tapping Connect you only tap the other character. The next step is written
  on the line above the graph, never over a node. A selected line can be renamed, re-described or cut, and both
  the new-relation and edit dialogs name the two ends first. Only the description on the line changes — the
  character and place names at both ends stay put.
  Relation names are drawn on the line whenever there is room; in a crowded graph only the names on the node or line you
  selected are drawn, so character names never get covered.
- **Background images**: settings can set a background for the home page and the project menu can set one per project
  (the project's own wins, otherwise the home one is used). The picture is copied into the app's own directory and
  scaled to a long side of 1600.
- **Profile page and GitHub sign-in**: the second bottom tab is the profile page. Signing in is optional and uses the
  device-code flow; the authorisation page can open inside the app and closes by itself once you confirm. Once signed in,
  everything is backed up automatically to a private repository under your own account and can be merged back from the cloud.
- **Library**: characters, background entries, places and plugins can be stored in the library and copied into any other
  project (a copy — the two sides never affect each other afterwards); the library can also be exported and imported.
- **Text fade-in**: newly streamed story text fades in over a very short transition.

## Changes after V3

- **Automatic backup of everything**: once signed in you no longer have to press anything. What goes into the repository is a
  chain of versions (the index `auralore/manifest.json.gz` plus one `auralore/versions/<id>.json.gz` per version), holding
  projects (with their plugins and every panel), the library, settings and background images.
  - When it runs: at launch, when the app comes to the foreground, when it leaves the foreground, every 10 minutes while it
    stays open, plus a system-scheduled job (every 30 minutes, network required) for when the app is closed.
  - Queued saves are flushed first, so the backup is the latest version.
  - Nothing is uploaded again when nothing changed (decided by a content fingerprint); "Back up now" always uploads.
  - After writing, the file is read back and the fingerprint compared; a mismatch is a failed backup. Only then are the
    old `projects.json.gz` / `projects.json` files removed.
  - **Keys never go into a backup** (neither the global key nor per-provider keys); restoring keeps the keys already on
    the device.
  - Writing is refused if the repository is not private.
  - The profile page has an "Automatic backup" switch; a failed automatic backup only shows one line of reason there and
    never interrupts what you are writing.
- **Restore never deletes what is already on the device**: projects and library items take the newer version by
  timestamp, background images are only added when missing, and provider entries that exist only on the device are kept.
  If any background image in the bundle cannot be decoded, nothing on the device is touched at all. When only an
  old-format backup exists, restore falls back to projects only.
- **Plugin import**: the file picker no longer filters by type (file managers report wildly different types for `.json`,
  and filtering greys the plugin file out). An unreadable file, an empty file, something that is not JSON, JSON of
  another format and JSON missing `name` / `script` now each get their own message, with the file name. The old case of
  "the project was not found yet the import still reported success" is fixed too. **Plugin files can also be imported
  straight into the library** (the library already has a "Plugins" kind): handing a plugin file to the project import
  now says "this is a plugin file, import it from the plugin page of a project" instead of a bare "wrong format".
- **New projects start with a setup guide**: a new project does not open the writing screen. It goes through four steps in
  a fixed order — characters → environments (scenes) → worldview → plugins. Each step is a discussion with the AI and
  **everything is written by the AI**: one character is written the moment it is settled, one scene is written the moment
  it is settled, and each is also saved to the library. You press "this step is done" to move on (no minimum count); on the
  plugin step you may decide "no plugins needed" after discussing it. Writing opens only after all four steps. Closing the
  app mid-way resumes at the same step, and steps you have already walked can be revisited. The gate applies to new
  projects only; projects saved earlier open as before. Each step only accepts its own category: a worldview or
  environment the model writes while you are discussing characters is dropped. Plugins written during the guide are
  disabled by default until you turn them on.
- **Backups are a version chain, not an overwrite**: the cloud no longer keeps a single "latest state" but a chain of
  versions. The index `auralore/manifest.json.gz` lists them, and every version lives in its own file
  `auralore/versions/<id>.json.gz` holding only what that version changed (the first one is a full baseline, later ones
  carry just the changes and deletions). **Old versions are never overwritten**; a version only disappears when you
  explicitly delete it in the cloud data page.
  - A backup only appends one version at the end of the chain; nothing changed means no empty version is produced
    (you are told "nothing changed, no new version").
  - The "cloud data" page lists every version: which one, how many entries changed, how big it is, and how many projects /
    library items / background images it holds; opening one shows the entries it contains.
  - Restoring can go back to any version: the chain is replayed up to that version, and nothing already on the device is
    deleted.
  - Deleting a version: deleting the newest one shortens the chain by one; deleting a version in the middle merges its
    changes into the next one and **saves them as a new version** (no existing version file is overwritten, nothing is lost);
    the first version is the baseline and cannot be deleted.
  - Deleting a single entry (a project or a library item) is a version of its own (a deletion record); earlier versions
    still contain that entry.
- **Plugins know who they are in charge of**: a plugin file can declare `bindings` (by tag `tag`, by character `character`,
  all of them `all`) and `panels` (panels the plugin declares itself).
  - The plugin card states "bound characters: ..." directly; a plugin that declares no binding says "the plugin picks people
    in its own script", one that matches nobody says "not bound to anyone yet".
  - The host enforces the declaration: a plugin touching a character it is not bound to is rejected, and the run log says why
    (for example "plugin 消化系统 is not bound to 旁观者, that change was rejected").
  - A panel declared by a plugin gets its own tab in the right-hand drawer (titled with the panel): one row per bound
    character, showing the entries that plugin left on them. A panel can use `items` to show only its own entries, so
    organs owned by other plugins never mix in.
  - Panel states are laid out by value / description / key-value pair / component: the number in `口渴 62/100｜明显口渴`
    becomes a progress bar (green when low, amber in the middle, red when high); a key-value pair written as
    `分泌物：29/100 透明稀薄` (with a number) becomes a small progress bar plus its description; plain ones such as
    `阶段：卵泡期` become small chips; a key written as `占总分泌物.黏液：45/59` ("group.item") is grouped as a set of
    components, each drawn as "how much of what" with its percentage (45 of 59 = 76%).
  - The bundled cycle plugin writes it that way: total discharge is recorded on a vaginal-space scale (100 = full),
    then split into blood, shed tissue, mucus and leucorrhea, each with its share of the total
    (illustrative values, not measured data). The panel also shows the character's own cycle parameters
    (cycle length, period length, luteal length, ovulation day, secretion factors, parameter seed).
  - Re-importing a plugin file with the same name asks first: replace it (its id, enabled state and run history stay),
    keep both copies, or cancel — a script you edited yourself is never overwritten silently.
  - Writing `bindings` as a string is the short form of "bind by this tag".
- **What a plugin writes on a character reaches the model**: the state a plugin records on a character (thirst 12/100, which
  day of the cycle, ...) goes into the system prompt as a "state left by plugins on characters" section, marked "do not
  ignore and do not rewrite"; before the model writes a turn, the app waits for running plugins to finish, so the model sees
  what the plugin just wrote. Plugins that are off, and plugins bound to nobody, contribute nothing.
- **A story that slips into the next day is pulled back**: when the model writes the plot into the next day on its own
  ("the next morning, ...") while the calendar still sits on the old day, the prose and the calendar no longer match. There
  are now two lines of defence:
  - The prompt states that the prose must happen on the current date; if time has to pass, the model suggests it with
    `dateAdvice` and only writes about the next day after you press "next day" in the date panel.
  - If it happens anyway, the host's date-drift detection recognises the time jump in the prose (the next day / the next
    morning / the day after / the third day, ...; what characters say in quotes does not count) and **automatically hands
    that passage to the model to rewrite, pulling the timeline back onto the current date**; the rewrite prompt carries the
    current date and insists that the time of the passage matches it. A line below the prose then says: "the prose had
    slipped into the next day (翌日); it was rewritten back onto the current date (风暴洗刷之晨)", and the original stays
    available under undo. The result is checked once more: if the passage still slips, it is rewritten a second time with
    a stricter instruction, and if it still slips the app says so honestly ("the rewritten prose still says 翌日 … you
    can select that passage and rewrite it by hand") instead of claiming success. The date itself is still yours to
    change.
- **The model can see the days you skipped**: after you move the date forward, the model used to see only "today is
  such and such a day" — it could not see the gap and simply carried on from the previous round. The state block now
  spells it out: which day the last round was written on, how many days were left empty, which days those were
  (including the diaries the app had written for them), and it tells the model to show the passage of time
  (people get hungry and tired, the season and the light move on).
- **The model can no longer wipe the plugin's ledger**: what a plugin records on a character (which day of the cycle,
  the random seed, how thirsty they are) is the plugin's own bookkeeping. When the model rewrites a character entry:
  - the organs the plugin wrote are neither overwritten nor removed by `remove`;
  - the tags a plugin binds by (such as `生理期` or `消化系统`) survive a wholesale `tags` replacement and are not
    dropped by `tagsRemove` either — unbinding happens in the plugin panel, not through a state block.
  Characters that are not bound stay fully editable, and nothing is protected while the plugin is switched off.
- **Plugin values really follow the date**: after the date moves (next day, or a jump), the plugins run immediately and
  the per-day values (thirst, hunger, cycle day) catch up on the spot. The plugins also run after every round of prose,
  so the next round starts from the values they have just written (this run used to be skipped while generation was
  still in flight, which left the plugins effectively never running).
- **Plugins adjust their values to what the round actually describes**: the host hands the plugin the prose it has just
  written (`input.storyText`), and the bundled plugins read it:
  - "Digestion" recognises who drinks, who eats and who goes to the toilet — that value is cleared right away, so
    forgetting the `饮水` tag no longer lets thirst climb forever; another character's business is not charged to you.
  - "Cycle tracking" recognises who starts her period (that day counts as the menstrual phase, so blood, mucus and
    discharge follow) and who has cramps ("痛经" goes into her marker so the model can write the reaction).
  - "Physiology" recognises a much longer list — sampling, douching, applying or removing a drug, swapping pads and
    underwear, cervix contact versus entry, death — and its own events win over whatever the model answered.
  A manual "run" carries no prose, so the previous round's plot is not counted twice.

## Interactive section, plot discussion, transitions

- **Interactive section**: the bottom navigation has a third tab, "Interact". It is an app-level
  section that belongs to no project.
  - The list is **named after the characters**, with "project · place" underneath. Pick someone and
    you talk to them; everyone else in that place is present too, however many there are, and they
    all face you.
  - Opening someone gives you a **full-screen page of its own**, like the normal project page:
    a back arrow, the name, the place, the current time and the context usage up top, and the
    **same panel drawer as the project page** (diary / body / characters / relations / places /
    worldview / dates / items / plugins plus every plugin-declared panel). You can read the state
    a plugin wrote down, or add a plugin, without leaving the conversation.
  - "My relation to them" and "the relation between two of them" are both yours to set; relations
    already in the project are the fallback, and anything you write for the same pair wins.
  - **Plugins, diary and dates share one set of data with the main project**: the interactive page
    opens that very project, and after each turn the plugins enabled in the project run over that
    text, so the next round sees the state they just wrote.
  - **Time is precise to the minute**: the header has a clock bar (+5m / +15m / +1h / jump to…),
    and "jump to…" takes `23:45` directly. The prompt carries that time, and every turn remembers
    the minute it happened.
  - The model only answers the one action you just took: it does not push the plot on, act for you,
    or skip ahead in time.
- **Plot discussion**: inside a project, the conversation has "Story" and "Discuss plot" tabs.
  - The assistant can call the read-only tools itself (character state, dates, worldview, story
    records) with exactly the access you have.
  - Discussing writes no story and changes no structured data. When you are happy, "Finalize
    prompt" turns the conclusion into one prompt, and "Generate with this prompt" is what sends it
    back to the story page.
- **Transition segments**: moving to another date or entering the next day makes the model write a
  short connecting passage first, placed in the story flow (without a state block). The next round
  continues from it instead of jumping, and it stays in the context no matter how many rounds
  have gone by.
- **Loading hints**: every call to the model has one (writing / rewriting / compressing / filling
  data / running plugins / creating / guided setup / writing diaries / writing transitions /
  discussing / interacting), and it disappears as soon as the output is done.

## New plugin abilities

- **Plugins can ask the model themselves**: a plugin declares the questions it wants answered, the host asks the
  model before running the plugin and puts the answers in `input.answers`, so the plugin updates state on its own
  even when the model forgot to write a state block. The plugin page has a "Model Q&A" switch, off by default —
  asking the model spends the user's own quota.
- **Plugins can talk to each other**: a plugin publishes to the channels it declared, and plugins subscribed to that
  channel read the messages from `input.messages`. The host orders plugins by dependency, publishers first.
  The bundled plugins work this way: the digestion plugin reports who died and who emptied their bladder; the
  physiology plugin then stops advancing a dead character's cycle and clears her residual urine, and the cycle
  tracker stops tracking the dead too.

## Docs

- [Plugin authoring guide](docs/插件制作.md) (Chinese): file format, script contract, sandbox limits, host constraints,
  panel layout, import flow, plus a ready-to-import example plugin (`plugins/示例-疲劳.auralore-plugin.json`).

## Layout

```text
android/app/src/main/java/com/novel/demo/
  data/                     models, backup, local storage, settings
  llm/                      model client (both protocols, streaming, tool calls)
  novel/                    state block parsing, prompts, context compression, project tools
  ui/                       Compose UI (full-screen story + right-hand drawer)
```

## License

[MIT](LICENSE), inherited from the upstream chat-demo project.
