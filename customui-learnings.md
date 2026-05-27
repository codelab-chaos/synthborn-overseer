# CustomUI Learnings

Running log of layout, interaction, and rendering findings discovered by shipping real Hytale Custom UI pages. Append-only; oldest entries at the top so the file stays diff-friendly. Each entry: short title, what we observed, the rule we extracted, and a code snippet small enough to copy-paste.

This file is **layout-focused**. For the foundational tutorial / element catalog read `ui-basics.md`. For SDK-wide gotchas unrelated to UI read `overseer-discoveries.md`.

Working reference implementation we keep tightening these against:
- `src/main/resources/Common/UI/Custom/OverseerPromptPage.ui`
- `src/main/java/com/ccnef/synthoverseer/ui/OverseerPromptPage.java`
- `src/main/java/com/ccnef/synthoverseer/ui/OverseerPromptData.java`

---

## 2026-05-27 — Element / property name traps

A handful of names are not what tutorials suggest. These all surface as `Failed to parse or resolve document` from the client at append time, with no useful line/col detail:

| Wrong | Right | Notes |
|---|---|---|
| `TextInput` | `TextField` (single line) / `MultilineTextField` | |
| `Button` | `TextButton` | No bare `Button` element exists in markup. |
| `Placeholder: "…"` | `PlaceholderText: "…"` + `PlaceholderStyle: (…)` | |
| `#Btn.Enabled = false` | `#Btn.Disabled = true` | Both as property set AND as `Style.Disabled` sub-style. |
| `HorizontalAlignment: Left/Right` | `Start` / `End` (enum `LabelAlignment`) | Hytale's enum is `Start \| Center \| End`. |
| Event type string `"Click"` / `"Submit"` | `CustomUIEventBindingType.Activating` / `Validating` | Java side; Enter on a focused TextField fires `Validating`. |

**Rule:** when in doubt, the canonical name list is `_references/hytale-modding-site/content/docs/en/official-documentation/custom-ui/type-documentation/`. Trust that over any tutorial.

---

## 2026-05-27 — `#`-prefixed selectors everywhere

`UIEventBuilder.addEventBinding(…, selector, …)` and `UICommandBuilder.set/append/clear(selector, …)` both want **`#`-prefixed** CSS-style IDs. Dropping the `#` produces `Target element in CustomUI event binding was not found. Selector: <bareName>` and the client disconnects with `Crash - Crash` (no server-side exception logged — only the client log shows it).

The exception: value references **inside** `EventData` payloads do NOT use `#` for the *key*, but DO use `#` for the *element selector* in the value. The key gets a `@` prefix instead, marking it as a reference key the framework should resolve at event-fire time:

```java
EventData.of("Action", "send")                       // static literal key, no @ no #
    .append("@Prompt", "#PromptField.Value")         // reference key (@), selector value (#)
```

Match the codec entry in your data class:

```java
.append(new KeyedCodec<>("@Prompt", Codec.STRING),
        (d, v) -> d.prompt = v, d -> d.prompt).add()
```

If the key isn't `@`-prefixed, the framework treats the value as a literal — you'll see the string `"#PromptField.Value"` rendered into your UI instead of the live typed text. Symptom looks like a rendering bug but it's a key-naming bug.

---

## 2026-05-27 — Threading: `rebuild()` and `sendUpdate()` require the world thread

`handleDataEvent(ref, store, data)` runs on the world thread. Any HTTP / IO call from inside it must be moved off-thread (the player's client times out and disconnects).

But calling `rebuild()` or `sendUpdate(…)` from the off-thread executor throws:

```
IllegalStateException: Assert not in thread!
  Thread[#120,WorldThread - default] but was in Thread[#166,Overseer-LLM]
    at Store.assertThread(...)
    at CustomUIPage.rebuild(...)
```

Symptom: page state updates correctly but the UI never refreshes — the player sees "Thinking…" forever even though your handler ran to completion.

**Rule:** capture the `World` reference while still on the world thread, then hop back for any UI mutation:

```java
World world = store.getExternalData().getWorld();   // EntityStore.getWorld()
plugin.executor().submit(() -> {
    ChatResponse resp = plugin.llmClient().chat(req);  // OK off-thread (blocks for ~3s)
    synchronized (lock) { /* mutate plain Java state */ }   // OK from any thread
    world.execute(() -> rebuild());                    // hop back BEFORE touching the page
});
```

---

## 2026-05-27 — Template-with-callback API doesn't exist; use `appendInline`

Older Hytale tutorials show:

```java
ui.append("#List", "@MessageRow", row -> row.set("@Author", "Bram"));
```

That callback overload does **not** exist on `UICommandBuilder`. The real `append(selector, documentPath)` takes only a string path and offers no per-instance setter. Per-row IDs in an appended sub-doc collide on repeat anyway.

For dynamic rows: build the markup as a string and `appendInline`:

```java
cmd.clear("#MessageList");
for (ChatMsg msg : snapshot) {
    cmd.appendInline("#MessageList",
        "Group { Anchor: (Height: 100, Bottom: 16); LayoutMode: Full;"
        + "Group { ... bubble markup ... }"
        + "}");
}
```

Obligation: **escape** user-supplied text (`"` → `\"`, `\` → `\\`, drop `\n`/`\r`). A player typing a quote will otherwise break your UI.

---

## 2026-05-27 — Chat bubbles: alignment via inner anchored Group

Goal: `You` messages right-aligned, `Overseer` left-aligned, `System` banner full-width. Each row is a full-width container; the bubble inside it is anchored to one side with a fixed width:

```java
String bubbleAnchor = isSystem
        ? "(Left: 0, Right: 0, Top: 0, Bottom: 0)"
        : (isUser
            ? "(Right: 0, Width: 400, Top: 0, Bottom: 0)"
            : "(Left: 0, Width: 400, Top: 0, Bottom: 0)");
```

Outer row needs `LayoutMode: Full` so the inner bubble's absolute anchor is honored (not stacked).

```
Group { Anchor: (Height: 100, Bottom: 16); LayoutMode: Full;
  Group { Anchor: <bubbleAnchor>; Padding: (Horizontal: 12, Vertical: 8); LayoutMode: Top;
    Background: (Color: <roleColor>);
    Label #Author { ... HorizontalAlignment: <Start|Center|End> }
    Label #Body   { ... Wrap: true }
  }
}
```

---

## 2026-05-27 — Text wrapping: `Wrap: true` on `LabelStyle`

`LabelStyle.Wrap: true` enables soft-wrapping inside the Label's allotted area. Without it, long text gets truncated mid-word and silently appended with `…` (the original Overseer chat bubbles showed `"How can I heL..."`).

```
Label {
    Anchor: (Top: 4, Bottom: 0);                            // unfixed height
    Style: (FontSize: 13, TextColor: #e8e8ec, Wrap: true);
    Text: "...";
}
```

Combine `Wrap: true` with `Anchor: (Top: T, Bottom: B)` (no explicit Height) so the Label fills the bubble's interior and the text wraps to fit.

---

## 2026-05-27 — Vertical text centering: `LabelStyle.VerticalAlignment`

Button text was rendering slightly above the visual center of the button, baselined to the top edge. Fix: add `VerticalAlignment: Center` to the LabelStyle in every state of the button's `Style` block:

```
TextButton #SendButton {
    Anchor: (Width: 100, Height: 40);
    Style: (
        Default: (
            Background: (Color: #0f3460),
            LabelStyle: (FontSize: 14, TextColor: #ffffff,
                         HorizontalAlignment: Center, VerticalAlignment: Center)
        ),
        ...
    );
}
```

`LabelAlignment` values are `Start | Center | End` (NOT `Top/Middle/Bottom`).

---

## 2026-05-27 — Groups don't auto-grow from children; size is explicit

There is no `AutoSize` / `FitToContent` mode on Group. A parent's height comes from its own `Anchor`, not from the sum of its children's heights. This means:

- Chat bubbles can't "grow to fit" content out of the box — you over-provision row height (we use 100px) and rely on `Wrap: true` to keep wrapped text inside the box.
- If you under-provision, content is clipped silently. Errors? None — just visual clipping.
- If you over-provision, the bubble looks comically tall on short messages. Mitigation: `LabelStyle.VerticalAlignment: Center` so the text floats in the middle rather than hugging the top edge.

Longer-term TODO: measure text width / line-count server-side and compute row height per message before append. Or experiment with `MultilineTextField` (with `IsReadOnly: true`) which the docs say has `AutoGrow`.

---

## 2026-05-27 — Page positioning: `LayoutMode: Center` is fixed; draggable pages need redesign

`Group { LayoutMode: Center; Group #Panel { Anchor: (Width: W, Height: H); ... } }` centers the panel on every redraw — players can't drag it around. To make a panel draggable would require:

1. Drop the outer `LayoutMode: Center`; use `LayoutMode: Full` so children use absolute positioning.
2. Track panel x/y as page state. Render the panel with `Anchor: (Left: x, Top: y, Width: W, Height: H)`.
3. Add a "title bar" Group inside the panel with mouse-down + mouse-move event bindings (event types: `MouseEntered`, `MouseExited`, and likely `MouseButtonReleased` plus drag-completed events from the Custom UI event enum). Compute new x/y on each move and `sendUpdate` to push the new `Anchor`.

The pieces exist (drag-related event types are in `CustomUIEventBindingType`), but the loop is invasive: every mouse-move triggers a server round-trip. Acceptable for occasional drags; not a fluid 60Hz drag. **Status: deferred** — not worth doing until we have a use case where the modal blocks game interaction the player needs to see.

Workaround for now: ESC closes the page; `/os ui` reopens it. Quick enough for a chat-style page.

---

## 2026-05-27 — Scroll-to-bottom on new content: `Group.AutoScrollDown: true`

A scrolling container (any `Group` with `LayoutMode: *Scrolling`) accepts `AutoScrollDown: true` to keep itself pinned to the latest entry as children are added. Crucially the framework respects a manual scroll-up — once the player has scrolled away from the bottom, new content does not yank them back. Exactly the chat-app behaviour we want with zero state-tracking on our side.

```
Group #MessageList {
    FlexWeight: 1;
    LayoutMode: BottomScrolling;
    AutoScrollDown: true;
    ...
}
```

Sister property: `KeepScrollPosition: true` preserves scroll position across `unmount`. Useful for tabbed pages where you switch away and back.

---

## 2026-05-27 — Where to look when the page won't render

Client-side parse and binding failures surface **only in the client log** (`%APPDATA%/Hytale/UserData/Logs/<date>_client.log`), never the server log. When `/os ui` immediately disconnects with `Crash - Crash`, grep that log for `CustomUI`, `Disconnecting with error`, or your selector names. Three canonical messages we've hit:

- `Failed to parse file <X>.ui (line:col) – Could not resolve expression for property <P> to type <T>` — markup syntax / type mismatch at that location.
- `Failed to apply CustomUI event bindings ... Target element ... was not found. Selector: <X>` — `addEventBinding` got a selector that doesn't match a parsed element. Re-check `#` prefix and that the element ID in the `.ui` actually exists.
- `Failed to parse or resolve document for Custom UI AppendInline command. Selector: <X>` — your `appendInline` string is malformed (typo in an enum value, missing semicolon, unbalanced braces).

When in doubt, paste the offending markup into a minimal `.ui` file in `_references/.../examples/` and try it standalone — easier to bisect than chasing it inside a 5000-line page.
