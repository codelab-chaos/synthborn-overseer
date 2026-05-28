# UI Recipes

> **What this file is**: a curated cookbook of Custom UI patterns we use in this mod. Each recipe is *capability → minimal-working code → gotchas*. When you reach for a UI feature, look here first.
>
> **What this file is NOT**: an introduction to Hytale modding (use [`this-is-hytale.md`](../../this-is-hytale.md)), a tutorial (use the modding handbook in `_references/hytale-api-handbooks/hytale-modding-handbook/docs/`), or an authoritative element catalog (use `_references/hytale-modding-site/content/docs/en/official-documentation/custom-ui/type-documentation/`).
>
> **Primary references that back this file**:
> - `_references/hytale-api-handbooks/hytale-docs/src/content/docs/gui/` — five files: `index.md`, `pages.md`, `hud.md`, `builders.md`, `windows.md`. **Read all five**, not just `pages.md`.
> - `_references/hytale-modding-site/content/docs/en/official-documentation/custom-ui/` — definitive element/property/enum reference.
> - `_references/sample-mods/` — real working mods we crib patterns from.
> - [`customui-learnings.md`](customui-learnings.md) — chronological lab notebook of failed experiments + dated discoveries. Cross-referenced from recipes here.
>
> **Working reference implementation** (every recipe below is exercised here):
> - `src/main/resources/Common/UI/Custom/OverseerPromptPage.ui`
> - `src/main/java/com/codelabchaos/synthoverseer/ui/OverseerPromptPage.java`
> - `src/main/java/com/codelabchaos/synthoverseer/ui/OverseerPromptData.java`

---

## The four UI surfaces — decision tree

Hytale gives you four distinct surfaces. Picking the wrong one for the use case is the most common architectural mistake. Use this table.

| Surface | Interactive? | Blocks gameplay? | Good for |
|---|---|---|---|
| **Notification** (`NotificationUtil`) | No (click-capable but not custom-handled) | No | Quick status pings: "Quest accepted", "Recipe unlocked", error toasts. Has `Default`/`Success`/`Warning`/`Danger` styles + optional item icon. |
| **Event title** (`EventTitleUtil`) | No | No | Cinematic / dramatic announcements: "Wave 5 incoming!", "Zone Discovered". Fades in and out, has duration knobs. |
| **Custom HUD** (`CustomUIHud`) | **No event handling** | No | Persistent overlays: boss HP bar, minigame scoreboard, status panel. Supports `update(false, builder)` for incremental updates. **Multiple HUDs per player are native since Hytale 0.5.0** — stack independent HUDs for badges + status + item-icon strips, no library required. |
| **Custom Page** (`CustomUIPage` / `InteractiveCustomUIPage<T>`) | **Yes — full event handling** | **Yes — captures all input** | Forms, shops, dialogs, settings, anything requiring user input. Modal — every `CustomPageLifetime` value controls *dismissal*, not modality; there is no non-modal Page mode in any documented API or community library (HyUI included). |

**Rule of thumb**: reach for the lightest surface that does the job. A status update is a notification, not a page. A quest objective tracker is a HUD, not a page. Only use a Page when you actually need keyboard/mouse input.

### Architectural walls worth knowing (so you don't re-derive them)

These keep coming back. Three audits, two web searches, and a HyUI doc dive later, they hold:

- **Buttons require a Page.** Event handling is gated by `UIEventBuilder`, which only `CustomUIPage.build()` receives. `CustomUIHud.build()` only gets `UICommandBuilder` — no event seam. Display-only is the contract, not a missing feature.
- **Pages are always modal.** Opening one captures all world input until close. No documented or community-library mode flips this. A small drawer-anchored Page is still modal when open — visual size doesn't change input semantics.
- **You can't add a tab to Hytale's built-in chat console.** Chat is hard-coded Noesis XAML in the client binary; it doesn't ship as an asset. `Message` builder gives `.color/.bold/.italic/.link` and nothing else — no icons, no hover, no tooltip, no per-tab channels.
- **Modifier+letter keybinds (Ctrl+I, F-keys) never reach the server.** Client-side combos. The only protocol-visible "free" keys are `Ability1`/`Ability2`/`Ability3` via `PacketWatcher` on `SyncInteractionChains` (packet 290). See `customui-learnings.md`.
- **HyUI ([curseforge](https://www.curseforge.com/hytale/mods/hyui), [docs](https://hyui.gitbook.io/docs)) does not break these walls.** It adds HTML/CSS-like markup (HYUIML), fluent builders, software-tab builders, and once-useful multi-HUD stacking (now native). Its own docs only show `addEventListener` on Pages, never HUDs. Treat HyUI as ergonomics + tabs, not new primitives.

The wall is architectural. If you want clickable always-visible UI, the path is **either** software-tabs inside a modal page **or** a world-anchored entity (sign / NPC) that opens a page on F-interact. Nothing else in the stock SDK or community lib changes this.

---

# Recipes

## A. Player-facing output

### A1. Plain chat message

```java
context.sendMessage(Message.raw("Hello, world").color(Color.CYAN));
```

For multi-line / formatted output, send several `Message.raw(...)` calls. Hytale chat doesn't support spans — markdown markers leak through if the model emits them, so strip them first (see Recipe G8).

### A2. Toast notification

```java
import com.hypixel.hytale.server.core.util.NotificationUtil;
import com.hypixel.hytale.protocol.packets.interface_.NotificationStyle;

PacketHandler conn = player.getPlayerConnection();
NotificationUtil.sendNotification(conn,
    Message.raw("Achievement Unlocked"),  // primary
    Message.raw("First Hatchet"),          // secondary (nullable)
    "ui/icons/hatchet.png",                // icon (nullable)
    null,                                  // ItemWithAllMetadata (nullable)
    NotificationStyle.Success);            // Default | Danger | Warning | Success
```

Six overloads exist; simplest is `sendNotification(conn, "Quest completed!")`. World/universe broadcasts: `sendNotificationToWorld(...)`, `sendNotificationToUniverse(...)`.

**Gotcha**: requires `PacketHandler`. Acquire via `Player.getPlayerConnection()` (Player component from store).

### A3. Cinematic title (Event Title)

```java
EventTitleUtil.showEventTitleToPlayer(
    playerRef,
    Message.raw("Zone Discovered"),           // primary
    Message.raw("Welcome to the Dark Forest"), // secondary
    true,                                      // isMajor (large display)
    "ui/icons/forest.png",                    // icon (nullable)
    4.0f,                                      // duration seconds
    1.5f,                                      // fade in
    1.5f);                                     // fade out
```

`hideEventTitleFromPlayer(playerRef, 0.5f)` cancels with fade. `showEventTitleToWorld(...)` and `showEventTitleToUniverse(...)` broadcast.

**Use over notification when**: the announcement is the main thing happening (phase transitions, zone entry, victory). Use notifications for ambient status updates that shouldn't interrupt.

### A4. Kill feed message

```java
KillFeedMessage msg = new KillFeedMessage(
    Message.raw("Player1").getFormattedMessage(),  // killer (nullable)
    Message.raw("Player2").getFormattedMessage(),  // victim (nullable)
    "ui/icons/sword.png");                          // icon (nullable)
playerRef.getPacketHandler().writeNoCache(msg);
```

---

## B. Pages (modal interactive UI)

### B1. Open a Custom UI Page

```java
// In a command handler with CommandContext on the world thread:
Ref<EntityStore> senderRef = context.senderAsPlayerRef();
Player player = store.getComponent(senderRef, Player.getComponentType());
PageManager pages = player.getPageManager();
PlayerRef playerRefComponent = store.getComponent(senderRef, PlayerRef.getComponentType());

MyPage page = new MyPage(playerRefComponent, /* deps */);
pages.openCustomPage(senderRef, store, page);
```

**Gotcha**: must be on the world thread. `pages.openCustomPage` and `Player.getPageManager` both touch store state.

### B2. Page lifetime

```java
public MyPage(PlayerRef playerRef) {
    super(playerRef, CustomPageLifetime.CanDismiss, MyEventData.CODEC);
}
```

| Value | Behavior |
|---|---|
| `CantClose` | Player cannot close at all. Use for death screens, forced choices. Code must call `close()`. |
| `CanDismiss` | ESC closes. Standard for menus. |
| `CanDismissOrCloseThroughInteraction` | ESC + clicking outside the panel closes. Use for docked drawers / panels that don't fill the screen. |

### B3. Bind a click event

```java
// In build():
EventData payload = EventData.of("Action", "accept_quest");
events.addEventBinding(
    CustomUIEventBindingType.Activating,  // click
    "#AcceptButton",                       // # prefix REQUIRED
    payload,
    false);                                // locksInterface
```

```java
// In handleDataEvent():
if ("accept_quest".equals(data.action)) {
    questService.accept(playerRef, data.questId);
    close();
}
```

**Gotchas**:
- `#`-prefixed selector (no `#` → client crashes; see [`customui-learnings.md`](customui-learnings.md) §3).
- Event type is the enum, never a string. `Activating` for click, not `"Click"`.
- `locksInterface=true` blocks UI input until server responds. Use `false` for fast-feedback events.

### B4. Submit on Enter (text field)

```java
events.addEventBinding(
    CustomUIEventBindingType.Validating,    // Enter key while field focused
    "#PromptField",
    EventData.of("Action", "send").append("@Prompt", "#PromptField.Value"),
    false);
```

The `Validating` event fires when the player presses Enter while the field has focus. Bind it to the same payload as your Send button for click-OR-Enter behavior.

### B5. Live filter (ValueChanged, non-locking)

```java
// Slider, search input, etc. — fires on every change without blocking UI
events.addEventBinding(
    CustomUIEventBindingType.ValueChanged,
    "#SearchInput",
    EventData.of("Action", "search").append("@Query", "#SearchInput.Value"),
    false);  // CRUCIAL: non-locking so UI doesn't freeze per-keystroke
```

The fourth arg `locksInterface=false` is essential here. Default `true` would freeze the UI between every keystroke and the server's reply.

### B6. Read live element value (`@`-prefixed reference keys)

The most-bitten gotcha in this codebase. Two key conventions when defining `EventData`:

| Key prefix | Treatment | Use for |
|---|---|---|
| Static (uppercase letter, no `@`) | Literal string value passed through verbatim | `"Action"`, `"Index"`, fixed discriminators |
| `@`-prefixed (`@Prompt`, `@Value`) | Framework resolves `selector.Value` at event time, populates with live element value | Reading TextField contents, Slider values, etc. |

```java
// WRONG: ships the literal string "PromptField.Value" — does not resolve
EventData.of("Prompt", "PromptField.Value")

// RIGHT: framework reads the live text at event fire
EventData.of("@Prompt", "#PromptField.Value")
```

The matching codec entry in your data class must use the same `@`-prefixed name:

```java
.append(new KeyedCodec<>("@Prompt", Codec.STRING), (d, v) -> d.prompt = v, d -> d.prompt).add()
```

The element property is `.Value`, NOT `.Text`. So `#MyField.Value`.

See [`customui-learnings.md`](customui-learnings.md) §4 for the full debugging story.

### B7. Refresh page after state changes

```java
// Full re-render: re-runs build()
rebuild();

// Partial update: push specific commands
UICommandBuilder update = new UICommandBuilder();
update.set("#Status.Text", "Done!");
update.set("#SendButton.Disabled", false);
sendUpdate(update);
```

**Gotcha**: both `rebuild()` and `sendUpdate()` **must run on the world thread**. If you're in an async callback (e.g. after an HTTP call), use `world.execute(() -> rebuild())` to hop back. Direct calls from a non-world thread throw `IllegalStateException: Assert not in thread`. See [`customui-learnings.md`](customui-learnings.md) §7.

### B8. Async work without freezing (LLM, HTTP, expensive computation)

```java
@Override
public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, MyData data) {
    // 1. Snapshot what we need while still on world thread
    World world = store.getExternalData().getWorld();
    String prompt = data.prompt;

    // 2. Mutate page state + show "working" indicator + rebuild()
    synchronized (lock) {
        thinking = true;
        statusText = "Thinking…";
    }
    rebuild();

    // 3. Submit the heavy work off-thread
    plugin.executor().submit(() -> {
        ChatResponse resp = plugin.llmClient().chat(req);  // blocks ~3-10s; OK off-thread

        // 4. Mutate state under lock (state is plain Java fields)
        synchronized (lock) {
            history.add(...);
            thinking = false;
            statusText = "";
        }

        // 5. Hop BACK to the world thread for the UI refresh
        world.execute(() -> rebuild());
    });
}
```

This is the canonical async pattern. See `OverseerPromptPage` for a fully wired example.

### B9. Close the page programmatically

```java
close();
```

Available on the page subclass. Honors the player's lifetime; calls work even on `CantClose`.

---

## C. HUDs (persistent overlay, no input)

### C1. Custom HUD with `build()`

```java
public class BossHealthHud extends CustomUIHud {
    private String bossName;
    private float healthPercent = 1.0f;

    public BossHealthHud(PlayerRef playerRef, String bossName) {
        super(playerRef);
        this.bossName = bossName;
    }

    @Override
    protected void build(UICommandBuilder builder) {
        builder.append("ui/custom/boss_health.ui");
        builder.set("#boss-name", bossName);
        builder.set("#health-bar-fill", healthPercent);
    }
}

// Show:
hudManager.setCustomHud(playerRef, new BossHealthHud(playerRef, "Dragon Lord"));
// Remove:
hudManager.setCustomHud(playerRef, null);
```

### C2. Incremental HUD updates

```java
public void updateHealth(float percent) {
    this.healthPercent = percent;
    UICommandBuilder builder = new UICommandBuilder();
    builder.set("#health-bar-fill", healthPercent);
    update(false, builder);  // false = keep existing HUD, just patch in updates
}
```

`update(true, builder)` clears first. Use `false` for cheap per-frame updates without rebuilding the whole tree.

### C3. Hide built-in HUD components (cinematic / focus mode)

```java
HudManager hudManager = playerComponent.getHudManager();

// Show only the chat (cinematic mode)
hudManager.setVisibleHudComponents(playerRef, HudComponent.Chat);

// Or selectively hide
hudManager.hideHudComponents(playerRef,
    HudComponent.Compass,
    HudComponent.ObjectivePanel,
    HudComponent.KillFeed);

// Restore defaults
hudManager.resetHud(playerRef);
```

24 built-in components available (`Hotbar`, `Health`, `Reticle`, `Compass`, `ObjectivePanel`, `Notifications`, `KillFeed`, `Stamina`, `Mana`, `Oxygen`, etc.). Full list: `hud.md` lines 99-128.

### C4. Boss-fight setup combining all three output surfaces

```java
public void startBossFight(PlayerRef playerRef, HudManager hudManager, String bossName) {
    hudManager.setCustomHud(playerRef, new BossHealthHud(playerRef, bossName));      // HUD
    EventTitleUtil.showEventTitleToPlayer(playerRef,                                  // Title
        Message.raw("BOSS FIGHT"), Message.raw(bossName),
        true, "ui/icons/skull.png", 3.0f, 0.5f, 0.5f);
    NotificationUtil.sendNotification(playerRef.getPacketHandler(),                   // Toast
        Message.raw("A powerful enemy approaches!"),
        NotificationStyle.Danger);
}
```

---

## D. Layout patterns

### D1. Centered modal panel

```hytale
Group {
    LayoutMode: Center;
    Group #Panel {
        Anchor: (Width: 720, Height: 480);
        Background: (Color: #1a1a2e);
        LayoutMode: Top;
        Padding: (Full: 20);
    }
}
```

### D2. Right-docked drawer

```hytale
Group {
    LayoutMode: Full;
    Group #Drawer {
        Anchor: (Right: 0, Top: 0, Bottom: 0, Width: 420);
        Background: (Color: #1a1a2e(0.97));
        LayoutMode: Top;
        Padding: (Full: 20);
    }
}
```

Pair with `CustomPageLifetime.CanDismissOrCloseThroughInteraction` so a click on the visible world (outside the drawer) closes it.

### D3. Scrollable list with FlexWeight

```hytale
Group #Panel {
    LayoutMode: Top;

    Label #Title { Anchor: (Height: 28); ... }

    Group #MessageList {
        FlexWeight: 1;             // takes all remaining vertical space
        LayoutMode: BottomScrolling;
        AutoScrollDown: true;      // new content auto-scrolls; respects manual scroll-up
        Background: (Color: #0d0d1c);
        Padding: (Horizontal: 12, Vertical: 12);
    }

    Group #Composer {
        Anchor: (Height: 40);
        LayoutMode: Left;
        TextField #Input { FlexWeight: 1; Anchor: (Right: 10, Height: 40); }
        TextButton #Send { Anchor: (Width: 100, Height: 40); }
    }
}
```

`BottomScrolling` stacks rows from the bottom up — chat-natural. `TopScrolling` for traditional lists. `AutoScrollDown: true` follows the latest entry but won't yank the player back if they manually scrolled up.

### D4. Chat-bubble alignment (asymmetric L/R inside a row)

Each row is a full-width container; the bubble inside is anchored to one side with a fixed width:

```java
String bubbleAnchor = isSystem
        ? "(Left: 0, Right: 0, Top: 0, Bottom: 0)"
        : (isUser ? "(Right: 0, Width: 300, Top: 0, Bottom: 0)"
                  : "(Left: 0, Width: 300, Top: 0, Bottom: 0)");

String row = "Group { Anchor: (Height: 100, Bottom: 16); LayoutMode: Full;"
        + "Group { Anchor: " + bubbleAnchor + "; Padding: (Horizontal: 12, Vertical: 8); LayoutMode: Top;"
        + "Background: (Color: " + bubbleBg + ");"
        + "Label { ... }"   // author
        + "Label { ... }"   // body
        + "}}";
cmd.appendInline("#MessageList", row);
```

Outer row needs `LayoutMode: Full` so the inner bubble's absolute anchor takes effect.

### D5. Multi-line text wrapping

```hytale
Label {
    Anchor: (Top: 4, Bottom: 0);
    Style: (FontSize: 13, TextColor: #e8e8ec, Wrap: true);  // Wrap on LabelStyle
    Text: "...long text that may wrap...";
}
```

`Wrap: true` on `LabelStyle` enables word-wrap inside the label's allotted area.

**Gotcha**: `InputFieldStyle` (used by `TextField` / `MultilineTextField`) does **NOT** have `Wrap`, `HorizontalAlignment`, or `VerticalAlignment`. Putting them in an InputFieldStyle Style block crashes the client. See [`customui-learnings.md`](customui-learnings.md) §1.

### D6. Vertical-center text in a button

```hytale
TextButton #SendButton {
    Anchor: (Width: 100, Height: 40);
    Style: (
        Default: (
            Background: (Color: #0f3460),
            LabelStyle: (FontSize: 14, TextColor: #ffffff,
                         HorizontalAlignment: Center, VerticalAlignment: Center)
        ),
        Hovered: (...),
        Disabled: (...)
    );
    Text: "Send";
}
```

`LabelAlignment` enum values are **`Start` / `Center` / `End`** — not `Left` / `Right`. See [`customui-learnings.md`](customui-learnings.md) §1.

### D7. Why Groups don't auto-grow + workarounds

Hytale has **no** `AutoSize` / `FitContent` mode on `Group`. Confirmed by web search across hytalejs.com, hytale.limetta.dev, and the official docs. Container height = explicit `Anchor`, never sum-of-children.

The only auto-grow primitive in the catalog is `MultilineTextField.AutoGrow: true` — and it grows the field's content within its allocated space, doesn't push the parent. Verified in-game; doesn't solve the bubble-fit problem.

Workarounds:
1. **Over-provision + Wrap** (current SynthOverseer approach): row Height: 100, `Wrap: true` on the body Label. Long messages still clip at the bubble bottom.
2. **Server-side line estimation** (planned): compute Height per message from `ceil(charCount / charsPerLine) × lineHeight + padding`. Bounded by proportional-font imprecision but eliminates clipping.
3. **HyUI library** (queued spike 2.X.3): community library that bridges raw protocol; may expose fit-to-content primitives Hytale's documented API hides.

---

## E. Markup specifics

### E1. Inline markup with `appendInline` + escaping

```java
cmd.clear("#List");
for (Item item : items) {
    cmd.appendInline("#List",
        "Group { Anchor: (Height: 56, Bottom: 8); Padding: (Horizontal: 12, Vertical: 8); LayoutMode: Top;"
        + "Label { Anchor: (Height: 24); Style: (FontSize: 16); Text: \"" + escape(item.name()) + "\"; }"
        + "}");
}
```

Always escape:
- `"` → `\"`
- `\` → `\\`
- `\n` / `\r` → space (or skip)

Without escaping, a player typing a quote in a text input breaks the markup → "Failed to parse or resolve document" → client disconnect.

### E2. `.ui` file in resources (asset pack)

1. `manifest.json` includes `"IncludesAssetPack": true`
2. File goes in `src/main/resources/Common/UI/Custom/<Name>.ui`
3. Reference from Java: `cmd.append("MyPanel.ui");` (no `Common/UI/Custom/` prefix needed)

For complex UIs (textures, sub-templates, custom panels), prefer `.ui` files over inline markup. The server doesn't validate inline markup; the client does and disconnects on parse failure.

### E3. Import `Common.ui` shared styles

```hytale
// At the top of your .ui file
$Common = "Common.ui";  // if your file lives in Common/UI/Custom/
// $Common = "../Common.ui";  // if in a subfolder

// Use shared styles
$Common.@TextButton #AcceptButton { @Text = "Accept"; }
Group #List {
    ScrollbarStyle: $Common.@DefaultScrollbar;
}
```

Use these for visual consistency with the base game. Run `/ui-gallery` in-game to see the catalog.

### E4. Cross-document value reference

```java
import com.hypixel.hytale.server.core.ui.Value;

builder.set("#button.Style", Value.ref("Common.ui", "DefaultButtonStyle"));
builder.set("#panel.Theme",  Value.ref("Themes.ui",  "DarkTheme.Colors"));
```

Use when you want to apply a style/theme from another `.ui` file at runtime.

### E5. Translation keys via `%` prefix

```hytale
Label { Text: %customUI.noItems; }   // resolves from the lang file at render time
```

Lang keys live in `Server/Languages/<locale>/server.lang` as `<key> = <translated text>`.

### E6. Texture / background via `PatchStyle`

```hytale
$Common = "Common.ui";
@MyTex = PatchStyle(TexturePath: "MyBackground.png");

Group #Panel {
    Background: @MyTex;
    Anchor: (Width: 800, Height: 1000);
}
```

Texture path is **relative to the `.ui` file**. Put `.png` files alongside the `.ui` for simplest paths.

---

## F. Diagnostics

### F1. Where errors land

Custom UI parse / event-binding errors land **only in the client log**, never the server log. Path:
- Windows: `%APPDATA%/Hytale/UserData/Logs/<latest>_client.log`
- Grep for: `CustomUI`, `Disconnecting with error`, the selector name in question

The server log shows tool/pipeline activity, but a UI crash is silent on the server side.

### F2. Three canonical CustomUI error messages

| Message | Cause |
|---|---|
| `Failed to parse file <X>.ui (line:col) – Could not resolve expression for property <P> to type <T>` | Markup syntax / type mismatch at that location in a static `.ui` file. Server log has the line:col. |
| `Failed to apply CustomUI event bindings ... Target element ... was not found. Selector: <X>` | `addEventBinding` got a selector that doesn't match any parsed element. Re-check the `#` prefix and that the ID exists. |
| `Failed to parse or resolve document for Custom UI AppendInline command. Selector: <X>` | Runtime `appendInline` string is malformed (bad enum value, missing semicolon, wrong property name). No line:col — bisect by reducing the inline string. |

---

## G. Anti-patterns we've burned hours on

Each links to the entry in [`customui-learnings.md`](customui-learnings.md) where the discovery is documented.

| Wrong | Right | Why |
|---|---|---|
| `TextInput` | `TextField` / `MultilineTextField` | No `TextInput` element exists. |
| `Button` | `TextButton` | Bare `Button` doesn't exist as markup. |
| `Placeholder: "…"` | `PlaceholderText: "…"` + `PlaceholderStyle: (…)` | Property name. |
| `#Btn.Enabled = false` | `#Btn.Disabled = true` | Disabled is the property; Enabled doesn't exist. |
| `HorizontalAlignment: Left` / `Right` | `Start` / `End` | `LabelAlignment` enum is `Start \| Center \| End`. |
| `"Click"` event string | `CustomUIEventBindingType.Activating` | Event type is an enum. |
| `"Submit"` event string | `CustomUIEventBindingType.Validating` | Validating fires on Enter inside text fields. |
| Bare selector `"SendButton"` | `"#SendButton"` | Selectors are `#`-prefixed CSS-style. Client disconnects without the `#`. |
| Static key `"Prompt"` with `"PromptField.Value"` | `@`-key `"@Prompt"` with `"#PromptField.Value"` | `@` marks the key as a reference the framework resolves at event time. |
| `Element.Text` for input value | `Element.Value` | Live input value lives in `.Value`. |
| `Style: (HorizontalAlignment: …)` on `MultilineTextField` | move to the parent Anchor OR use a Label | `InputFieldStyle` ≠ `LabelStyle`. Crashes on append. |
| `pages.openCustomPage(...)` to refresh | `rebuild()` | Re-running open is heavy and stutters. `rebuild()` re-invokes build() in place. |
| `rebuild()` from off-world-thread | `world.execute(() -> rebuild())` | Throws `Store.assertThread`. |
| `ui.append(sel, tmpl, row -> row.set(...))` callback form | `cmd.appendInline(sel, markupString)` | The callback API doesn't exist. Build the markup as a string and inline-append. |
| Bundling Hytale asset catalogs in our jar | Read live via the asset event (e.g. `AllNPCsLoadedEvent`) | Static bundles drift on patches AND miss modded entries. See `overseer-discoveries.md` "Data-source principle". |
| Inline markdown markers leaking to player | `MarkdownRenderer.strip(content)` before display | Hytale UI doesn't render `**bold**` / `` `code` `` markers; they show as literal characters. |
| Inline `\_` escapes from the LLM appearing in output | Unescape `\_` → `_` before label resolution | Some models defensively escape underscores in id-like strings. |

---

## H. Asset-derived helpers we use

These aren't UI proper but are required to render UI correctly:

| Helper | What | Source |
|---|---|---|
| `LabelResolver` | Substitutes `Tool_Hatchet_Crude` → "Crude Hatchet" in any text via regex match against the items lang table. | `mods/SynthOverseer/src/main/java/com/codelabchaos/synthoverseer/lang/LabelResolver.java` |
| `MarkdownRenderer.strip` | Removes `**`, `*`, `` ` ``, `# `, `- ` markers from text destined for plain-text surfaces (chat, Label.Text). | `mods/SynthOverseer/src/main/java/com/codelabchaos/synthoverseer/format/MarkdownRenderer.java` |
| `PromptPipeline.withResolvedLabels` | Runs `LabelResolver.resolve(...)` on every LLM response before the player sees it. | `mods/SynthOverseer/src/main/java/com/codelabchaos/synthoverseer/llm/PromptPipeline.java` |

---

## Adding to this file

When you discover a new pattern that's worth re-using:
1. Pick the section it belongs in (A–G).
2. Write it as **intent → minimal code → gotchas**. Keep code blocks runnable.
3. Cross-link the failed-experiment entry in `customui-learnings.md` if there's a relevant one.
4. If it's a brand-new section (e.g. "Inventory windows"), add it with a one-line header and at least one recipe.

Recipes should stay tight. If you find yourself writing prose about *why*, the why belongs in `customui-learnings.md`; the recipe just shows *what works*.
