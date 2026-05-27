> **Primary references (local mirrors — read these before changing UI):**
> - `_references/hytale-modding-site/content/docs/en/official-documentation/custom-ui/` — authoritative `.ui` markup, layout, common styling, and per-element type docs (Label, TextField, TextButton, MultilineTextField, …). Mirror of `hytalemodding.dev`, which is Cloudflare-blocked for us.
> - `_references/hytale-api-handbooks/hytale-docs/src/content/docs/gui/pages.md` — Java side: `CustomUIPage` / `InteractiveCustomUIPage<T>`, `UICommandBuilder`, `UIEventBuilder`, `sendUpdate()` vs `rebuild()`, event codecs.
> - `_references/sample-mods/hytale-rpgmobs/.../ui/RPGMobsAdminPage.java` — large-scale real-world `InteractiveCustomUIPage` for an admin console.
>
> Web links inside this file (hytalemodding.dev URLs) are kept for citation only.

> **Working reference implementation**: the chat prompt page we actually ship lives at
> - `src/main/resources/Common/UI/Custom/OverseerPromptPage.ui`
> - `src/main/java/com/ccnef/synthoverseer/ui/OverseerPromptPage.java`
> - `src/main/java/com/ccnef/synthoverseer/ui/OverseerPromptData.java`
>
> When in doubt, look at those — they exercise every real API discussed below. The **"Lessons from shipping the Overseer chat page"** section at the bottom collects the gotchas that cost us debugging time.

Hytale UI modding is **server-driven custom UI**, not client-side UI modding. The built-in client UI such as inventory, hotbar, character creation, main menu, and default chat is not directly moddable, but plugins can create **Custom Pages** and **Custom HUDs** using `.ui` asset files plus Java/server-side event handling. Custom Pages are interactive overlays; Custom HUDs are persistent, display-only overlays. Hytale’s current public modding state is still uneven, so treat API examples as design patterns that may need small adaptation against the exact SDK version you are using. ([Hytale Modding][1])

## Mental model

Think of Hytale custom UI like this:

```text
.ui file = reusable visual layout / templates
Java plugin = state, events, data binding, commands
Client = renders the element tree and sends interactions back
```

The official Custom UI docs describe this as command-based: your Java code builds commands, the client applies them to a `.ui` element tree, the user interacts, and events are sent back to server code. You target elements by selectors like `#Button`, `#List[0]`, or `#Label.TextColor`. ([Hytale Modding][1])

The layout system is familiar if you have used web/game UI: elements have anchors, padding, layout modes, scrollable containers, flex-like weights, visibility, and reusable templates. ([Hytale Modding][2])

---

# Basic UI components worth mastering first

## 1. Label / text block

Use this for titles, descriptions, NPC dialog, status text, quest steps, etc.

```hytale
Label #Title {
  Anchor: (Top: 20, Left: 20, Width: 400, Height: 40);
  Text: "Village Notice Board";
  Style: (FontSize: 24, FontName: "Secondary");
}
```

Good uses:

```text
Quest title
NPC name
Tooltip text
Warning message
Small HUD counter
```

The markup docs show basic `Label` declarations, named IDs like `#MyLabel`, text, styles, and font names such as `Default`, `Secondary`, and `Mono`. ([Hytale Modding][3])

---

## 2. Button

Buttons are your first real interaction point. The element name is `TextButton` (there is no plain `Button`). You can hand-style it via its `Style` block, or import the shared `Common.ui` template:

```hytale
// Import path is relative to your .ui file's location within Common/UI/Custom/.
// If your file sits directly in Common/UI/Custom/ (like OverseerPromptPage.ui), use:
$Common = "Common.ui";
// If it lives in a subfolder of Common/UI/Custom/, use "../Common.ui", etc.

$Common.@TextButton #AcceptButton {
  @Text = "Accept Quest";
}
```

Common patterns:

```text
Accept / Decline
Buy / Sell
Next / Back
Teleport
Spawn NPC
Open admin tool
```

Hytale provides a shared `Common.ui` styling library, and the docs recommend using those shared styles for a cohesive game-like UI. ([Hytale Modding][4])

Server-side handler (typed data class + `UIEventBuilder` / `UICommandBuilder`):

```java
public final class AcceptQuestData {
    public String action;
    public static final BuilderCodec<AcceptQuestData> CODEC = BuilderCodec
        .builder(AcceptQuestData.class, AcceptQuestData::new)
        .append(new KeyedCodec<>("Action", Codec.STRING),
            (d, v) -> d.action = v, d -> d.action).add()
        .build();
}

public final class QuestDialogPage extends InteractiveCustomUIPage<AcceptQuestData> {
    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder cmd,
                      UIEventBuilder events, Store<EntityStore> store) {
        cmd.append("QuestDialog.ui");
        events.addEventBinding(
            CustomUIEventBindingType.Activating,
            "#AcceptButton",
            EventData.of("Action", "accept_quest"),
            false);
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store,
                                AcceptQuestData data) {
        if ("accept_quest".equals(data.action)) {
            questService.acceptQuest(playerRef, /* questId from a captured field */);
            UICommandBuilder update = new UICommandBuilder();
            update.set("#Status.Text", "Quest accepted!");
            update.set("#AcceptButton.Visible", false);
            sendUpdate(update);
        }
    }
}
```

---

## 3. Panel / container

This is the backbone of most UIs. Use groups/containers to create windows, cards, rows, columns, sidebars, and overlays.

```hytale
Group #Window {
  Anchor: (Width: 720, Height: 480);
  Padding: (Full: 20);
  LayoutMode: Top;

  Label #Title {
    Anchor: (Height: 40);
    Text: "Merchant";
    Style: (FontSize: 24);
  }

  Group #Content {
    FlexWeight: 1;
    LayoutMode: TopScrolling;
  }
}
```

Important pattern: make your **outer window fixed**, your **content area flexible**, and your **buttons fixed height**. The layout docs describe vertical `Top`, horizontal `Left`, scroll modes like `TopScrolling`, and `FlexWeight` for distributing remaining space. ([Hytale Modding][2])

---

## 4. List / scrolling list

Use this for inventories, message history, quest logs, NPC rosters, command results, and shop items.

```hytale
Group #QuestList {
  Anchor: (Full: 0);
  LayoutMode: TopScrolling;
  ScrollbarStyle: $Common.@DefaultScrollbar;
}
```

Dynamic rows: there is no `UICommandBuilder.append(selector, templateName, callback)` method — the templates-with-callback pattern from older tutorials is not implemented. The shipping pattern is to build each row's markup as a string and `appendInline`:

```java
cmd.clear("#QuestList");

for (Quest quest : quests) {
    cmd.appendInline("#QuestList",
        "Group { Anchor: (Height: 56, Bottom: 8); Padding: (Horizontal: 12, Vertical: 8); LayoutMode: Top;"
        + "Label { Anchor: (Height: 24); Style: (FontSize: 16); Text: \"" + escape(quest.title()) + "\"; }"
        + "Label { Anchor: (Height: 24); Style: (FontSize: 14, TextColor: #aaaaaa); Text: \"" + escape(quest.statusText()) + "\"; }"
        + "}");
}
```

Always escape user-supplied strings (`"` → `\"`, `\` → `\\`, `\n`/`\r` → space) before splicing them into the inline markup, or a player typing a quote will break your UI. See lessons §6 for the helper and lessons §1 for `TextField`/`TextButton` element naming.

Per-row event bindings (e.g. a "View" button on each quest row) need stable IDs — `appendInline` row markup with `#Btn0`, `#Btn1`, … plus a matching counter in your loop. The selector you bind must exist after the inline document is appended, so build IDs deterministically.

The markup docs do describe reusable named templates (`@QuestRow = Group { ... }`) for use **within a single static document**; what doesn't exist is the runtime "instantiate this template with these field values" callback API. ([Hytale Modding][3])

---

# Intermediate components

## 5. Two-pane admin menu

This is a great shape for game-master / overseer tooling.

```text
┌─────────────────────────────────────────────┐
│ Admin Console                               │
├───────────────┬─────────────────────────────┤
│ NPCs          │ Selected NPC Details         │
│ Quests        │                             │
│ Weather       │ Name: Farmer Bram            │
│ Prefabs       │ State: Planting wheat        │
│ World Tools   │ [Teleport] [Inspect] [Delete]│
└───────────────┴─────────────────────────────┘
```

`.ui` sketch:

```hytale
Group #AdminPage {
  Anchor: (Full: 0);
  Padding: (Full: 24);
  LayoutMode: CenterMiddle;

  Group #Window {
    Anchor: (Width: 900, Height: 560);
    LayoutMode: Top;
    Padding: (Full: 16);

    Label #Title {
      Anchor: (Height: 40);
      Text: "Overseer Console";
      Style: (FontSize: 26, FontName: "Secondary");
    }

    Group #Body {
      FlexWeight: 1;
      LayoutMode: Left;

      Group #Sidebar {
        Anchor: (Width: 180, Right: 12);
        LayoutMode: Top;
      }

      Group #MainPanel {
        FlexWeight: 1;
        LayoutMode: Top;
      }
    }
  }
}
```

Good MVP actions:

```text
Select NPC
Inspect current behavior state
Teleport to entity
Spawn prefab
Run server command
Show nearby entities
Show recent world events
```

---

## 6. Quest dialog page

This is a clean bridge between NPC systems and UI.

```text
NPC Portrait / Name
Dialogue text
Quest objective
Rewards
[Accept] [Ask More] [Decline]
```

```hytale
Group #QuestDialog {
  Anchor: (Width: 720, Height: 420);
  LayoutMode: Top;
  Padding: (Full: 20);

  Label #NpcName {
    Anchor: (Height: 36);
    Text: "Edda the Tanner";
    Style: (FontSize: 22, FontName: "Secondary");
  }

  Label #Dialogue {
    Anchor: (Height: 120, Bottom: 16);
    Text: "Wolves have been circling the western road again...";
    Style: (FontSize: 16);
  }

  Group #Rewards {
    Anchor: (Height: 80, Bottom: 16);
    LayoutMode: Top;
  }

  Group #Actions {
    Anchor: (Height: 48);
    LayoutMode: Right;

    $Common.@TextButton #DeclineButton { @Text = "Decline"; }
    $Common.@TextButton #AskButton { @Text = "Ask More"; }
    $Common.@TextButton #AcceptButton { @Text = "Accept"; }
  }
}
```

Server side (route on the `action` field of your typed data class; the page calls its own `close()` / `sendUpdate(...)`):

```java
@Override
public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, QuestDialogData data) {
    switch (data.action) {
        case "quest_accept" -> {
            questService.accept(playerRef, data.questId);
            close();
        }
        case "quest_ask_more" -> {
            String extra = npcDialogueService.expandQuestPitch(playerRef, data.npcId);
            UICommandBuilder update = new UICommandBuilder();
            update.set("#Dialogue.Text", extra);
            sendUpdate(update);
        }
    }
}
```

---

# Chat / messenger / prompt interface example

This is a strong example because it combines:

```text
scrolling history
message rows
input field
send button
server-side events
dynamic appending
stateful conversation
```

A few notes: the default built-in chat is part of the client UI and is not directly moddable, but you can create your own custom page that behaves like a messenger/prompt interface. Custom Pages capture input and are good for dialogs, menus, forms, and other interactive screens. ([Hytale Modding][1])

## UI shape

```text
┌──────────────────────────────────────────────┐
│ Overseer Messenger                           │
├──────────────────────────────────────────────┤
│ Bram: I found wheat near the old mill.       │
│ You: Plant half, store the rest.             │
│ Bram: Understood. I’ll mark the field.       │
│                                              │
├──────────────────────────────────────────────┤
│ [Type command or message...]       [Send]    │
└──────────────────────────────────────────────┘
```

## Working implementation

This shape is what `OverseerPromptPage` already implements. Rather than reproduce the source here (and let it drift), read the files directly:

- **`src/main/resources/Common/UI/Custom/OverseerPromptPage.ui`** — panel, `#MessageList` (`FlexWeight: 1` + `LayoutMode: BottomScrolling`), composer with `TextField #PromptField` (`AutoFocus`, `MaxLength`) and `TextButton #SendButton` (`Disabled` sub-style), `#Status` label.
- **`src/main/java/com/ccnef/synthoverseer/ui/OverseerPromptPage.java`** — `InteractiveCustomUIPage<OverseerPromptData>`. `build()` snapshots history under a lock then appends each row via `appendInline`. Binds `#SendButton.Activating` + `#PromptField.Validating` to the same `Action=send / @Prompt=#PromptField.Value` payload (the `@`-prefix is what makes the framework resolve the live input value). `handleDataEvent` echoes the user message via `rebuild()`, then hands the prompt to `plugin.executor().submit(...)` and `rebuild()`s again from the executor thread when the LLM response lands. Spam guard via a `thinking` flag.
- **`src/main/java/com/ccnef/synthoverseer/ui/OverseerPromptData.java`** — typed POJO + `BuilderCodec`. Note the key conventions: static keys start uppercase (`"Action"`); reference keys start with `@` (`"@Prompt"`) and their codec entry must match.

Key layout decisions inherited from the chat shape above:

```text
Outer panel uses LayoutMode: Top.
MessageList uses FlexWeight: 1 so it consumes remaining height.
MessageList uses BottomScrolling so new messages enter at the bottom.
Composer uses LayoutMode: Left.
Input uses FlexWeight: 1; Send button has fixed width.
Status label sits between MessageList and Composer.
```

Hytale's layout docs list `BottomScrolling`, `TopScrolling`, `Left`, `Top`, `FlexWeight`, anchors, padding, and visibility as core layout tools. ([Hytale Modding][2])

## What this enables in-game

Now the “chat UI” can become several different systems:

```text
NPC Messenger
Talk to a specific NPC or party member.

Town Overseer Console
Ask the village what it needs, review events, assign jobs.

Admin Prompt
Type natural-language admin commands that resolve into server actions.

Quest Authoring Assistant
“Create a goblin cave quest near the old bridge.”

Debug Inspector
Ask: “Why is Bram idle?” and show memory/FSM state.

Companion Interface
A familiar IM-style layer for your LLM-backed NPC or robot-like helper.
```

---

# Useful component progression

For your Hytale NPC/Overseer work, I’d build UI components in this order:

| Level        | Component                | Why it matters                         |
| ------------ | ------------------------ | -------------------------------------- |
| Basic        | Label, Button, Container | Core building blocks                   |
| Basic        | Modal page               | Quest dialogs, confirmations           |
| Basic        | HUD text panel           | Status, objectives, town alerts        |
| Intermediate | Scroll list              | Messages, quests, NPCs, logs           |
| Intermediate | Row templates            | Reusable item cards                    |
| Intermediate | Input + button           | Prompt/command/chat UIs                |
| Intermediate | Tabs/sidebar             | Admin tools, NPC manager               |
| Advanced     | Inspector panel          | Entity state, memories, behavior tree  |
| Advanced     | Command palette          | Natural language admin actions         |
| Advanced     | Live dashboard HUD       | Town health, threat level, active jobs |

---

# Design advice for an MVP

Start with **three UI surfaces**:

**1. NPC Interaction Page**
A modal page with NPC name, current mood/state, dialog text, and action buttons.

**2. Overseer Messenger**
The chat/prompt interface above. This becomes your LLM bridge.

**3. World/Town HUD**
A lightweight display-only HUD showing active objective, town status, threat level, or current selected NPC. HUDs are intended for persistent non-interactive overlays. ([Hytale Modding][1])

A strong first milestone would be:

```text
/player opens Overseer Messenger
/player types: "What does the village need?"
server queries town state
LLM or rules engine summarizes needs
UI appends response
response includes action buttons:
[Assign Farmers] [Build Storage] [Show Threats]
```

That gives you the base loop for game-master tools, NPC interaction, and LLM-driven admin controls without needing a huge UI framework first.

[1]: https://hytalemodding.dev/en/docs/official-documentation/custom-ui "Custom UI"
[2]: https://hytalemodding.dev/en/docs/official-documentation/custom-ui/layout "Layout"
[3]: https://hytalemodding.dev/en/docs/official-documentation/custom-ui/markup "Markup"
[4]: https://hytalemodding.dev/en/docs/official-documentation/custom-ui/common-styling "Common Styling"

---

# Lessons from shipping the Overseer chat page

Everything below was learned the hard way (each item cost a client-side crash, a player disconnect, a wrong-thread bug, or a "why is my UI showing the literal string `PromptField.Value`?" moment). Treat this as the load-bearing section of this file — the conceptual prose above is just framing.

## 1. Element-tree element names

The official `type-documentation/elements/` directory is canonical. Names we initially guessed wrong:

- It is `TextField`, not `TextInput`. Multi-line variant is `MultilineTextField`.
- It is `TextButton`, not `Button`. (`Button` does not exist as a markup element on its own; `TextButton` is the standard one.)
- The placeholder property on `TextField` is `PlaceholderText: "…"` and the placeholder style is `PlaceholderStyle: (…)`. There is no `Placeholder:` property.
- `LabelAlignment` enum values are **`Start` / `Center` / `End`** — not `Left` / `Right` / `Center`. Using `Right` makes the client throw `Failed to parse or resolve document` at append time. Use `End` for right-aligned text (e.g. user bubbles in a chat), `Start` for left-aligned.

## 2. To grey out a button, set `Disabled: true` — not `Enabled: false`

```java
cmd.set("#SendButton.Disabled", true);   // ✓ greys out
cmd.set("#SendButton.Enabled", false);   // ✗ no such property
```

The `Style` block on `TextButton` likewise uses a `Disabled` sub-style alongside `Default`/`Hovered`/`Pressed` (see `_references/.../property-types/textbuttonstyle.md`).

## 3. The real event-binding API is `UIEventBuilder.addEventBinding`

```java
events.addEventBinding(
    CustomUIEventBindingType.Activating,    // not "Click"
    "#SendButton",                          // # prefix REQUIRED on the selector
    EventData.of("Action", "send"),
    false                                   // locksInterface
);
```

Things to internalize:

- Selectors passed here are `#`-prefixed CSS-style IDs. **Drop the `#` and the client raises `Target element in CustomUI event binding was not found. Selector: SendButton` and disconnects the player with `Crash - Crash`.** No server exception is logged — diagnose from the client log at `%APPDATA%/Hytale/UserData/Logs/`.
- Event type is the enum `CustomUIEventBindingType.Activating` (button click), **not** the string `"Click"`. Other useful ones: `Validating` (Enter key on a focused text input), `ValueChanged`, `MouseEntered`/`MouseExited`, `RightClicking`.
- For Enter-to-send on a TextField: bind `Validating` on the same field. Bind both `#SendButton.Activating` and `#PromptField.Validating` to the same payload and you get click-OR-Enter for free.

## 4. Reference keys (`@`-prefixed) vs static keys

This was the single most confusing bug. `EventData.of("Action", "send").append("Prompt", "PromptField.Value")` shipped the literal string `"PromptField.Value"` into our chat history instead of the typed text. Reason:

- A key whose name does **not** start with `@` is a **static** key. Its value is sent through as a literal string.
- A key prefixed with `@` is a **reference** key. The framework resolves the value at event-fire time by reading the element value the selector points at.

Working pattern (matches rpgmobs):

```java
EventData.of("Action", "send")            // static literal: data.action = "send"
    .append("@Prompt", "#PromptField.Value")  // reference: framework reads the live text
```

The codec entry in your data class **must** use the same `@`-prefixed name or the resolved value won't bind to the field:

```java
public final class OverseerPromptData {
    public String action;
    public String prompt;

    public static final BuilderCodec<OverseerPromptData> CODEC = BuilderCodec
        .builder(OverseerPromptData.class, OverseerPromptData::new)
        .append(new KeyedCodec<>("Action", Codec.STRING),
            (d, v) -> d.action = v, d -> d.action).add()
        .append(new KeyedCodec<>("@Prompt", Codec.STRING),
            (d, v) -> d.prompt = v, d -> d.prompt).add()
        .build();
}
```

Static keys must start with an uppercase letter (`KeyedCodec` enforces); `@`-prefixed reference keys are allowed regardless.

For reading text input value: use `Element.Value`, not `Element.Text`. So `"#PromptField.Value"`.

## 5. To refresh a page, call `rebuild()` — never re-open it

`InteractiveCustomUIPage` exposes (protected, accessible from your subclass):

```java
protected void rebuild();                                  // re-runs build() and re-renders
protected void sendUpdate(@Nullable UICommandBuilder cb);  // push specific commands only
protected void close();
```

Spike v1 of this page called `PageManager.openCustomPage(...)` from inside `handleDataEvent` to "refresh." That works but resubmits the whole page lifecycle and stutters visibly. `rebuild()` is the right answer — it re-invokes `build()` against the existing page instance.

## 6. Template-with-callback (`ui.append("#X", "@Row", row -> …)`) is documentation fiction

The hytalemodding.dev tutorial style uses `ui.append("#List", "@MessageRow", row -> row.set("@Author", …))`. That callback form **does not exist** on `UICommandBuilder`. The real `append(selector, documentPath)` only takes a document path — it doesn't accept a setter callback, and per-row IDs in an appended sub-document collide on repeat.

What actually works for dynamic rows: build the row markup as a string and use `appendInline`:

```java
cmd.clear("#MessageList");
for (ChatMsg msg : snapshot) {
    cmd.appendInline("#MessageList",
        "Group { Anchor: (Bottom: 6); Padding: (Horizontal: 10, Vertical: 6); LayoutMode: Top;"
        + "Background: (Color: " + bgColorFor(msg) + ");"
        + "Label { ... Text: \"" + escape(msg.author()) + "\"; }"
        + "Label { ... Text: \"" + escape(msg.text()) + "\"; }"
        + "}");
}
```

Comes with one obligation: **escape** user-supplied strings (`"` → `\"`, `\` → `\\`, drop or replace `\n`/`\r`). Otherwise a player can break your UI by typing a quote. We escape in a small `escape(String)` helper next to `buildRow`.

## 7. Threading: `handleDataEvent` is on the event/world thread; LLM HTTP must hop off it

`handleDataEvent(ref, store, data)` is invoked synchronously. Don't block it on network IO — the player's client times out and disconnects. The pattern:

```java
@Override
public void handleDataEvent(...) {
    appendUserMessage(...);
    thinking = true;
    statusText = "Thinking…";
    rebuild();                          // immediate echo of user's prompt + greyed button

    plugin.executor().submit(() -> {    // single-thread daemon, NOT the world thread
        ChatResponse resp = plugin.llmClient().chat(req);
        synchronized (lock) {
            appendAssistantMessage(resp);
            thinking = false;
            statusText = "";
        }
        rebuild();                      // called from executor thread — works in practice
    });
}
```

State mutated from both threads (the `history` list, `thinking`, `statusText`) goes through a `synchronized (lock)` block. `build()` takes a snapshot under the lock before rendering, so it doesn't hold the lock while constructing UI command strings.

**`rebuild()` MUST run on the world thread.** Calling it from the executor throws `IllegalStateException: Assert not in thread!` from `Store.assertThread` (the page silently fails to refresh — your async result is invisible to the player even though state updated correctly). Capture a `World` reference inside `handleDataEvent` (still on the world thread) and hop back:

```java
World world = store.getExternalData().getWorld();   // EntityStore.getWorld()
plugin.executor().submit(() -> {
    ChatResponse resp = plugin.llmClient().chat(req);  // off-thread, free to block
    synchronized (lock) { /* mutate page state */ }    // safe from any thread
    world.execute(() -> rebuild());                    // hop back for the UI refresh
});
```

The same rule applies to `sendUpdate(UICommandBuilder)`. Anything that touches the page or its store needs the world thread.

Spam guard: gate `handleDataEvent` on the `thinking` flag so repeated Enter while a request is in flight is a no-op (matches the visually-disabled button state).

## 8. `Common.ui` location and import path

Per the official common-styling docs: `Common.ui` lives at `Common/UI/Custom/Common.ui` within the Hytale pack. From a custom `.ui` document sitting in `Common/UI/Custom/` (our `OverseerPromptPage.ui` does), the import is:

```
$Common = "Common.ui";
```

We are not yet importing it. Once we do, prefer `$Common.@TextButton`, `$Common.@DefaultScrollbar`, etc. over hand-rolled styles — keeps the look consistent with the rest of the game.

## 9. Layout: `BottomScrolling` + `FlexWeight: 1` is the chat shape

The Overseer panel uses:

```
Group #OverseerPanel {
    Anchor: (Width: 760, Height: 540);
    LayoutMode: Top;
    Padding: (Full: 24);

    Label #Title { Anchor: (Height: 28); … }
    Label #Subtitle { Anchor: (Top: 2, Height: 14, Bottom: 14); … }

    Group #MessageList {
        FlexWeight: 1;                  // takes all remaining vertical space
        LayoutMode: BottomScrolling;    // new rows enter at the bottom (chat feel)
        Background: (Color: #0d0d1c);
        Padding: (Horizontal: 12, Vertical: 12);
    }

    Label #Status { Anchor: (Top: 8, Height: 14); … }

    Group #Composer {
        Anchor: (Top: 6, Height: 40);
        LayoutMode: Left;

        TextField #PromptField {
            FlexWeight: 1;              // takes all remaining horizontal space
            Anchor: (Right: 10, Height: 40);
            AutoFocus: true;            // focus on open — no extra click
            MaxLength: 500;
            PlaceholderText: "Ask the Overseer... (Enter to send)";
        }
        TextButton #SendButton { Anchor: (Width: 100, Height: 40); … }
    }
}
```

Useful properties we initially didn't reach for:

- `TextField.AutoFocus: true` — auto-focuses the input on page open. UX win.
- `TextField.MaxLength: 500` — cap input length client-side. Defense against accidental novel-pasting.
- `LayoutMode: BottomScrolling` on the list (not `TopScrolling`) — messages stack from the bottom upward, which matches every chat UI ever.

## 10. Where to look when the page won't render

Client-side parse and binding failures surface **only in the client log**, never the server log. When `/os ui` immediately disconnects with `Crash - Crash`, read the most recent file in `%APPDATA%/Hytale/UserData/Logs/` and grep for `CustomUI`, `Disconnecting with error`, or your selector names. Typical messages and their cause:

- `Failed to parse file <X>.ui (line:col) – Could not resolve expression for property <P> to type <T>` — markup syntax/type mismatch at that location.
- `Failed to apply CustomUI event bindings ... Target element ... was not found. Selector: <X>` — `addEventBinding` got a selector that doesn't match a parsed element. Re-check the `#` prefix and that the element ID in the `.ui` actually exists.
- A literal value like `PromptField.Value` appearing as user-visible text — reference-key bug, see section 4.
