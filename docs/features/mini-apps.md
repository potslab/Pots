# Mini-apps (the Interactive UI studio)

**Last verified:** 2026-12-19

Interactive UI mode is also a small app studio. The agent designs the screens; the
user saves the result as a **mini-app** with its own persistent data, version
history and toolbar icon. Saved apps run on their own — no chat scroll, no
network call for the local parts — and can be edited, exported, imported and
shared.

## Concepts

### Saving a mini-app

In Interactive UI the top bar has three studio controls to the right of the title:
**New**, **Save** and **My mini-apps**. New starts a clean interactive session.
Save gathers every distinct `pots-ui` screen the session produced, the data
collections the agent declared, the records written while building, and the
source conversation, then stores them as one app. The last screen is the one the
app opens on; earlier screens stay available as tabs in the runner.

The same save is reachable from the main chat: with Dynamic UI enabled the agent
has the `mini_app_data` tool, and its `save` action stores the app (name, icon,
the `pots-ui` screen, or a web entry declared with `set_entry`) so it appears in
the library and on the toolbar immediately. The editor's Save button is unchanged
and remains the way to save a session that has several screens.

The save dialog previews what will be linked to the app: the number of screens
plus the backend (declared collections, records, files), or a note that the app
keeps only its screens when there is none. For a new app it also offers a
checkbox to add the app to the home mini-app panel right away (on by default);
saving an existing app appends a version and keeps its current pin.

The first save asks for a name, a description and an emoji icon; later saves of
the same app append a new version without asking again.

### Where an app lives

The app **is its folder** — `mini-apps/<slug>-<id>/` — with `app.json`,
`data.json`, `versions/`, `README.md`, and every file the app uses: `web/` for a
web app (HTML, CSS, JS, images, scripts), `user/` for files and notes the app
reads and writes. Drafts live under `mini-apps/.drafts/<id>/` and are moved into
the app folder by Save. On Android the root is the app's external files
directory (visible over USB/MTP); on desktop it is `~/.pots/mini-apps/`; on iOS
it is Documents.

SQLite is the live index and record store: one row per app, one row per version,
one row per record keyed `(app, collection, record)`. The folder's `data.json` is
the portable dump written on every save; the live per-app slice of SQLite is what
the settings database browser edits. The **version tree** is append-only: edits,
restores and re-saves all add nodes.

Files can be binary (images, fonts, WASM) as well as text. The export bundle
carries them as base64, so an app shared with another Pots install arrives with
its web pages, scripts and graphics intact.

### Web apps

An app whose manifest says `kind: web` is served from its folder and opened in
the device browser. The agent builds it with `mini_app_data`'s file actions
(`write_file`, `write_file_base64`, `list_files`, `read_file`, `delete_file`) and
`set_entry` (`entry_point: "web/index.html"`). The browser app talks to the same
records, files, notes and calendar through the [built-in server](mini-app-server.md).
Web apps do not use the LLM unless their own JavaScript explicitly calls one.
The bundled `mini-app-authoring` skill is available in the skills list and its
instructions are included automatically in interactive mode. Saving
does not automatically rewrite agent callbacks into local actions.
The browser-hosted and iOS builds do not currently provide the loopback server;
they show an explanation instead of opening an unavailable address.

Native apps can reach the same host services without the browser through the
`host_call` action (`calendar.*`, `files.*`, `notes.*`), which writes the result
into a collection for a `records` node to display.

### The data model

The agent designs the app's data with the `mini_app_data` tool. It can declare a
collection and its fields, insert/query/delete/clear records, inspect existing
collections, declare automations and record capabilities. Fields are advisory —
the store keeps each record as a JSON document — which keeps it cheap for small
models to use and still gives the UI a schema to render.

The UI reaches the same store through two `pots-ui` additions:

- the `records` node renders a collection, with an optional per-record action;
- `store_put` and `store_delete` actions write and delete without an AI
  round-trip; `navigate` switches to another saved screen.

While the user is still building, records and schemas are written under the
current conversation id. The interactive renderer can also write to its own
draft. Saving combines their declared collections, records and files into the
app, so the user does not have to copy them by hand.
Existing app files are preserved when new draft files are saved or the app is
renamed; new draft files with the same path replace the previous copies.

### The library

**My mini-apps** is a sheet, reachable from the interactive top bar and from the
chat's glass toolbar. It lists saved apps and provides:

- **Open** — run the app;
- **Open in editor** — seed a fresh interactive session with the app's final
  screen and an independent draft copy of its schema, records and files; saving
  creates a separate app without changing the original;
- **Edit** — change the name and description (also a versioned save);
- **Version history** — the tree, with a Restore button on every node;
- **Export** — one `.json` bundle containing the app, its records and its
  history;
- **Import** — pick such a bundle; a colliding id gets a new one, so importing
  your own export adds a copy rather than overwriting the original;
- **Delete** — asks first, names the app, and removes the database rows, records
  and the storage folder. It also cascade-deletes every scheduled task the app's
  automations registered, so a deleted app never keeps running checks in the
  background.

The star on each row pins the app to the chat toolbar.

### The chat toolbar

The button to the right of the chat's top bar opens a glass strip under it. The
strip always starts with an icon-only plus circle that enters the studio; with
apps saved it also shows the pinned ones as icons. Tapping one opens it, and the
tune chip reopens the library to change the selection. The selection is
remembered across restarts.

### Running an app

Saved apps open full-screen in the runner. Launching from the library or the
toolbar always opens the **newest saved version** (`MiniAppRepository.launchTarget`
takes the screens and files from the top of the version tree, never from a
draft), and the runner makes no model call: it renders the saved screen with the
ordinary `pots-ui` renderer and wires local actions to the app's SQLite store, so
records written there survive a restart. App-level metadata — name, icon,
description, collections, automations, capabilities — is read from the app row,
because the agent edits it in place without appending a version; that is what
keeps the "needs the agent" banner honest after a declaration made in the chat.

Run mode, the editor and the preview share one toolbar, `MiniAppTopBar`: left is
back and close with the app's icon and name, right is **Edit**, **Reload** and an
overflow with **Version history**, **Export** and **Delete**. Back first walks the
screens the user visited, while close leaves the mini-app at once; close stays
enabled even while the editor is waiting for a response, because the toolbar is
the only way out on desktop. Only an empty screen stack makes back close the app —
the system back gesture does the same. Text truncates and every action is a 48 dp
target, so the bar holds up on a narrow window. Leaving the runner disposes the
session, so no store work or subscription outlives the screen.

Actions that need the agent — a plain `callback`, an automation, a declared `llm`
capability — are stated plainly: a banner inside the runner says the app needs
the agent and offers **Open in editor**, and pressing such an action opens a
dialog with **Open in editor** / **Send to the agent** instead of firing a
request silently. Automations keep their explicit **Run** button.

Automations with a cron expression are registered as ordinary scheduled tasks
when the app is saved (and re-registered on every save, replacing the app's
previous tasks). They carry a `Mini-app <app id>:` description prefix, which is
what the delete cascade matches, and they stay individually visible and
deletable in Settings → Agent → Scheduled tasks. They therefore ride the
existing scheduling switch, heartbeat conversation and daemon.

### Capabilities

Apps can declare what they intend to use: calendar, notes, files, notifications,
scheduling. The declaration is a manifest fact used by the editor prompt and the
UI. Actual access still goes through the agent and the same tools and runtime
permissions as the main chat — an app cannot grant itself anything the app does
not already have.

## Behaviour

- Saving needs at least one rendered `pots-ui` screen; otherwise the app says so
  and nothing is written.
- A new screen is added to the app's screen list only when it differs from the
  ones already there, so re-saving an unchanged session does not duplicate tabs.
- `store_put`, `store_delete`, `navigate` and `host_call` work offline in a saved
  app; a `callback` needs the agent and is offered through the editor instead of
  being sent silently.
- The library, the toolbar and the runner all resolve an app id through
  `launchTarget`: screens and files come from the newest saved version, app-level
  declarations (name, icon, description, collections, automations, capabilities)
  from the app row, so a save or a declaration from the editor or from the chat is
  launchable at once.
- Restoring a version writes a new node on top of the history and keeps the app's
  current visibility and creation time; the restored content becomes the newest
  version, which is what a launch opens.
- On save, native screens are inspected for callbacks and unknown host actions.
  Apps with agent automations, web apps and screens that cannot be checked are
  not marked standalone-ready. The save message warns when offline operation is
  unverified; host permissions and external resources can still affect an app.
- A delete action with an explicit record id that resolves to an empty value does
  nothing. Deleting the whole collection requires omitting the record id.
- The runner has no chat input of its own; **Edit** is how the user asks for a
  change, which keeps one conversation per app edit and makes the version tree
  readable.
- Exports are self-contained JSON and contain no credentials; imported records
  keep their ids inside the new app, and imported files are written back into the
  app folder.
- A web app is launched through the built-in server, so the server has to be
  running (it is started on demand when the user picks the app). Native apps do
  not need the server unless they use `host_call`.

## Limitations

- The data store is a document store on SQLite, not an arbitrary SQL engine:
  collections are named sets of JSON records, not tables with joins.
- Automations run through the chat agent; an app cannot execute its own compiled
  backend. A cron task's prompt is what the agent receives, so it should carry
  the app id and say what to do with the records.
- Capabilities are declarative. A capability the host app does not expose (for
  example a calendar on a platform without calendar tools) is inert.
- The Pots browser build uses settings storage rather than SQLite and does not
  provide the local web-app server. Web mini-apps require Android or desktop.
- Restoring an old version creates a new version; there is no destructive
  rollback.

## Key Files

| File | Purpose |
|------|---------|
| `composeApp/.../data/miniapp/MiniApp.kt` | App, screen, collection, record, bundle, version and summary models |
| `composeApp/.../data/miniapp/MiniAppPersistence.kt` | SQLite-backed store and the settings fallback for web |
| `composeApp/.../data/miniapp/MiniAppRepository.kt` | Save/version/delete/export/import, records, toolbar selection, storage folder |
| `composeApp/.../data/miniapp/MiniAppStandaloneValidator.kt` | Checks saved native-screen actions for agent dependencies |
| `composeApp/src/commonMain/sqldelight/.../miniapp.sq` | The three tables and their queries; `1.sqm` is the migration |
| `composeApp/.../ui/miniapp/MiniAppsSheet.kt` | Library, CRUD, version tree, export/import |
| `composeApp/.../ui/miniapp/MiniAppsGlassToolbar.kt` | The chat's glass strip of pinned app icons |
| `composeApp/.../ui/miniapp/MiniAppRunner.kt` | Full-screen saved-app runner: launch target, back stack, agent-needed state |
| `composeApp/.../ui/miniapp/MiniAppTopBar.kt` | The one toolbar shared by the runner, the editor and the preview |
| `composeApp/.../ui/miniapp/MiniAppBackStack.kt` | The screen history behind the toolbar's back button |
| `composeApp/.../ui/miniapp/MiniAppAgentNeed.kt` | What cannot run offline: callbacks, automations, the `llm` capability |
| `composeApp/.../ui/miniapp/MiniAppSession.kt` | Local action engine: records, store writes, screen navigation |
| `composeApp/.../ui/dynamicui/MiniAppRuntime.kt` | The renderer's runtime seam and `LocalMiniAppRuntime` |
| `composeApp/.../ui/dynamicui/PotsUiNode.kt` | `RecordsNode` |
| `composeApp/.../ui/dynamicui/UiAction.kt` | `StorePutAction`, `StoreDeleteAction`, `NavigateAction` |
| `composeApp/.../tools/MiniAppDbTool.kt` | The agent's `mini_app_data` tool |
| `composeApp/.../ui/chat/ChatScreen.kt` | Studio top bar, save dialog, library, runner branch, glass toolbar |
| `composeApp/.../ui/chat/ChatViewModel.kt` | Draft/save/edit flows, automation registration, mini-app seeding |
| `composeApp/.../data/ChatSystemPromptBuilder.kt` | Persistent-data instructions and the new component/action catalog |
| `composeApp/.../skills/SkillManager.kt` | Loads the bundled authoring skill |
| `composeApp/src/commonMain/composeResources/files/skills/mini-app-authoring/SKILL.md` | Built-in mini-app authoring guidance and API examples |
