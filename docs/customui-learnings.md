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
| `MultilineTextField { Style: (HorizontalAlignment: …) }` | put alignment on the parent Anchor, OR use a Label instead | `InputFieldStyle` (what `TextField` / `MultilineTextField` use) only has `FontName`, `FontSize`, `TextColor`, `RenderUppercase`, `RenderBold`, `RenderItalics`. **No `HorizontalAlignment`, `VerticalAlignment`, `Wrap`, `LetterSpacing`, or `Alignment`.** Adding any of those throws `Failed to parse or resolve document for Custom UI AppendInline command`. `InputFieldStyle` ≠ `LabelStyle`. |

**Rule:** when in doubt, the canonical name list is `_references/hytale-modding-site/content/docs/en/official-documentation/custom-ui/type-documentation/`. Trust that over any tutorial. **Specifically: each element's `Style` property points to a specific style class (LabelStyle, InputFieldStyle, TextButtonStyle, etc.) — read THAT style's property doc; don't assume LabelStyle properties carry over.**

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

**Verified via web search 2026-05-28** (hytalejs.com and hytale.limetta.dev, independently): no `AutoSize`, `FitContent`, `FitToContent`, `ContentHeight`, or intrinsic-sizing property exists on Group. The ONLY auto-grow primitive in the entire Custom UI catalog is `MultilineTextField.AutoGrow: true`, and it's leaf-level — grows the text field itself, doesn't push the parent container's height.

**Workarounds, ranked**:

1. **Server-side line estimation** (next iteration): set the row's `Height` per message based on `ceil(charCount / charsPerLine) × lineHeight + padding`. Bounded by proportional-font imprecision (`i` vs `W` aren't equal) but eliminates clipping. Sprint story queued.
2. ~~**MultilineTextField as the bubble body**~~ **— TESTED 2026-05-28, doesn't help.** Replacing the body Label with `MultilineTextField { IsReadOnly: true, AutoGrow: true, MaxLines: 0 }` made it worse: MTF stayed bounded by its parent Anchor (same constraint as the Label), and instead of wrapping cleanly it rendered a vertical scrollbar nub inside the bubble and clipped to a SINGLE visible line. `AutoGrow` apparently only grows the field's *internal* layout up to its Anchor-allocated space, not beyond it — the field's outer height is still pinned by the parent. Not a win. Reverted.
3. **HyUI** (queued story 2.X.1): the library's HYUIML claims higher-level abstractions over the raw protocol that may include a fit-to-content primitive Hytale's documented API hides.

**Current state**: chat bubble uses fixed-height `Group { Anchor: (Height: 100, ...) }` + body `Label { Wrap: true, Anchor: (Top: 4, Bottom: 0) }`. Best result of the three options on actual screenshots. Long messages still clip at the bubble bottom edge — known limit until option 1 ships.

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

## 2026-05-28 — RETRACTION: interactive HUDs ARE possible (just not via the documented Java API)

An earlier spike across the local doc mirrors (`_references/hytale-modding-site`, `_references/hytale-api-handbooks`, `docs/sdk-reference`, `_references/sample-mods/*`) concluded that Hytale's UI primitives form a hard binary: `CustomUIPage` (modal, captures all input) vs `CustomUIHud` (non-modal, **zero event handling**). The api-handbook even has an explicit comparison table that says `CustomUIHud` "does NOT support event handling. The `build()` method only receives `UICommandBuilder`, not `UIEventBuilder`."

**That conclusion is wrong.** The official documented Java wrapper is display-only, but the **underlying Hytale UI protocol does carry events from HUD elements** — the documented `CustomUIHud` class just doesn't expose the surface. A community library called **[HyUI](https://hyui.gitbook.io/docs)** ([CurseForge](https://www.curseforge.com/hytale/mods/hyui)) taps the raw protocol to provide interactive HUDs:

```java
HudBuilder.hudForPlayer(playerRef)
    .fromHtml(...)
    .addEventListener("myBtn", CustomUIEventBindingType.Activating, ctx -> { /* clicked */ })
    .show(store);
```

HyUI's own docs describe it as "bridging Hytale's raw UI protocol with high-level abstractions." It also includes a "Multi-HUD System" that multiplexes multiple logical HUDs onto Hytale's single HUD protocol slot — meaning you can stack independent HUDs without them stomping each other.

**Practical implications for SynthOverseer:**

- An always-visible clickable "O" drawer-tab IS possible — either depending on HyUI, or by writing the raw-protocol equivalent ourselves (HyUI's `UICommandBuilder` "escape hatch" implies the API exists).
- The 2.X "modal drawer" we shipped is still a valid first cut, but the *real* drawer is achievable. Queued as a sprint story.
- The Hytale "official Java API" surface is materially smaller than what the underlying protocol supports. **Treat the documented Java classes as a floor, not a ceiling.**

---

## 2026-05-28 — Custom hotkeys: `PacketWatcher` on `SyncInteractionChains` (packet 290)

The natural pair to the interactive-HUD finding above: how does the player *open* the drawer with a keystroke? Hytale servers don't see raw keyboard — the client interprets keys locally and sends interaction-typed packets. A plugin intercepts those via `PacketListener implements PacketWatcher`, watching `SyncInteractionChains` (packet ID `290`):

```java
public final class OverseerKeyListener implements PacketWatcher {
    @Override
    public void accept(PacketHandler packetHandler, Packet packet) {
        if (packet.getId() != 290) return;
        SyncInteractionChains chains = (SyncInteractionChains) packet;
        for (SyncInteractionChain item : chains.updates) {
            if (item.interactionType == InteractionType.Ability2) {
                // open the Overseer drawer (or toggle it)
            }
        }
    }
}
```

**Available `InteractionType` values** to hijack: `Primary` (left-click), `Secondary` (right-click), `Use`, `Ability1` (Q), `Ability2`, `Ability3`, `Pick`, `Pickup`, plus collision/projectile/equipment/dodge/game-mode-swap events. **`Ability2` and `Ability3` are particularly attractive** — both exist in the enum but have no default keybind and nothing in the base game references them, so binding one of them is effectively a free seldom-used key.

**Caveat**: hijacking an interaction type that already has a default mapping overrides the default behavior unless you forward the original action. Pick an unused type (`Ability2`/`Ability3`) and you avoid that trap.

**Real-world reference**: the [Okey 2.0 mod on CurseForge](https://www.curseforge.com/hytale/mods/okey) ("`O` or Alt Press → custom command") implements this exact pattern.

(This entry lives here, not in `overseer-discoveries.md`, because in practice keybind work always pairs with the UI flow it opens — keeping them adjacent saves a doc hop.)

---

## 2026-06-02 — VERIFIED: hotbar slot 9 can toggle `/os ui`

We tried the appealing "bind a client key to Ability2" route first. The listener registered,
but pressing likely controls such as E / "Resize Stack" produced no `Ability2` packet in the
server log. The controls UI labels are not a reliable map to protocol `InteractionType`s, and
some keys are client/UI-local.

The reliable route is hijacking a gameplay action that definitely reaches the server. Pressing
hotbar key `9` sends a `SyncInteractionChains` packet like:

```
[overseer-keybind] inbound interactions player=Gigantomancer chains=SwapFrom(initial=true,active=2,target=8,entity=-1)
```

Slot indexes are zero-based, so `target=8` means hotbar slot 9. `OverseerKeybindListener`
now registers a `PlayerPacketFilter`, detects `InteractionType.SwapFrom && targetSlot == 8`,
removes that chain from the packet (or blocks the packet if it was the only chain), then on
the world thread:

1. sends `CancelInteractionChain(chainId, forkedId)` so the client stops predicting the slot
   switch,
2. calls `player.getInventory().setActiveHotbarSlot(ref, previousSlot, store)`,
3. sends `SetActiveSlot(InventoryComponent.HOTBAR_SECTION_ID, previousSlot)`, and
4. opens/closes the existing `OverseerPromptPage` — exactly the same chat dialog as `/os ui`.

**Rule:** for custom single-key UI launch in v0, use hotbar `9`, not `Ability2`. This is a
deliberate hijack: players effectively give up normal slot-9 switching while SynthOverseer is
installed. If that feels too costly later, make the hijacked slot configurable or move to a
proper client-side keybind once Hytale exposes one.

---

## 2026-05-28 — Meta: check the community ecosystem before declaring something impossible

The previous entry's wrong conclusion came from searching only the local doc mirrors and sample mods I already had cloned. A 30-second web search for `Hytale mod button on screen` would have surfaced HyUI, MultipleHUD, and the Okey keybind mod immediately. **Rule for future spikes: always run at least one web query before writing a "this is not possible in Hytale" entry.**

Specifically check:
- **CurseForge** (`curseforge.com/hytale/mods`) — what mods of similar shape have shipped, and what tricks they use
- **GitHub** topic `hytale` / `hytale-mod` — open-source plugins that show the raw-protocol patterns
- The community-maintained docs that mirror but extend hytalemodding.dev: `hytale-docs.pages.dev`, `nevesb.github.io/hytale-modding-docs`, `doc.hytaledev.fr`
- The unofficial `hytale-docs.com` and the `hyui.gitbook.io` library docs

The official `hytalemodding.dev` docs describe the *minimum* API surface; the community has reverse-engineered substantially more.

---

## 2026-05-28 — `Label.TextSpans` dynamic rendering: tried, crashes, deferred

**Attempt**: replace `Label.Text` with `Label.TextSpans` in dynamically-built `appendInline` row markup so LLM-emitted markdown (`**bold**`, `*italic*`, `` `mono` ``) renders via `IsBold` / `IsItalics` / `IsMonospace` flags on `LabelSpan` instead of leaking literal markers.

**Generated markup looked like**:
```
Label { Anchor: (Top: 4, Bottom: 0); Style: (FontSize: 13, TextColor: #e8e8ec, HorizontalAlignment: Center, Wrap: true); TextSpans: [(Text: "Connected to Overseer.")]; }
```

Matches the example in markup.mdx: `TextSpans: [(Text: "Hi", IsBold: true)]`. Still crashed the client with `Failed to parse or resolve document for Custom UI AppendInline command. Selector: #MessageList` on the first row append.

**Status**: deferred. The exact `TextSpans` markup grammar Hytale's parser actually accepts in an `appendInline` context is unclear — could be incompatibility with `Wrap: true`, with `HorizontalAlignment` in the parent Style, with the way `LabelSpan` type inference works inline, or something else. The truncated client-side error gives no line:col.

**Workaround in place**: body Label uses plain `Text: "..."` with markdown markers stripped via `MarkdownRenderer.strip(...)`. Player sees clean text — no `**`, no backticks, no leading `#`/`-` — just plain English. No real bold/italic rendering, but no crashes either.

**Next-time investigation plan**:
1. Build a static `.ui` test file containing the TextSpans variant. Parse errors in static `.ui` files appear in the **server** log with line:col (unlike runtime `appendInline` errors, which only get the useless client-side "failed to parse" message).
2. Bisect the failing markup: start with the minimal `TextSpans: [(Text: "hi")]`, add `IsBold`, add `Wrap`, add `HorizontalAlignment` until it breaks. The break-point is the gotcha.
3. Once we know the syntax, re-attempt dynamic rendering with the working pattern.

Lesson: dynamic `appendInline` markup with unfamiliar property combinations is risky because the failure mode is "client disconnect, no useful diagnostic." Prove syntax via static `.ui` first.

---

## 2026-05-27 — Deeper audit: the modal/events wall IS real; multi-HUD is native since 0.5.0

Follow-up to the 2026-05-28 retraction below. A user push-back ("this UI feels very limited, are we missing something?") triggered a deeper audit combining local doc reread + targeted web searches. Updated picture:

### The modal/events wall is architectural — even HyUI doesn't break it

The retraction entry below claimed HyUI "taps the raw protocol to provide interactive HUDs." That was based on HyUI's marketing copy ("bridging Hytale's raw UI protocol with high-level abstractions"). When we actually read HyUI's own docs (`hyui.gitbook.io/docs/llms-full.txt`), we found:

- HyUI's HUD section covers display markup, refresh rate, `.hide()`/`.unhide()` — and **no example of an `addEventListener` on a HUD anywhere**.
- HyUI's clear interactive example (`addEventListener("myBtn", Activating, ctx -> ...)`) is on a **Page**, not a HUD.
- HyUI's `PageOverlayBuilder` is described as a "full-screen overlay container" — still a Page, still modal.

So the wall stands: **events require a `CustomUIPage` (modal); HUDs are display-only by design, even via community libraries.** The official `ui-api.md:1238-1245` comparison table is correct. We just got over-excited reading HyUI's marketing.

### What HyUI actually adds (vs. stock SDK)

- **HYUIML** — declarative HTML/CSS-like markup syntax. Cleaner than hand-built `Group { Anchor: ...; LayoutMode: ...; ... }` trees.
- **Fluent Java builders** — `PageBuilder.pageForPlayer(ref).fromHtml(...).addEventListener(...).open(store)`.
- **Specialized builders** for Buttons, Input Fields, Progress Bars, Item Icons, Containers, **TabNavigationBuilder + TabContentBuilder** (software-tabs within a Page).
- **Multi-HUD stacking** (redundant since 0.5.0 — see below).
- It does NOT unlock clickable HUDs, non-modal Pages, custom chat tabs, or any keybind that isn't already exposed via `InteractionType`.

CurseForge: <https://www.curseforge.com/hytale/mods/hyui> (63K+ downloads). GitHub: <https://github.com/Elliesaur/HyUI>. Docs: <https://hyui.gitbook.io/docs>.

### Multi-HUD is native since Hytale 0.5.0 — previously missed

The `MultipleHUD` mod on CurseForge (<https://www.curseforge.com/hytale/mods/multiplehud>) self-deprecates with this line:

> "THIS MOD IS NO LONGER NEEDED AFTER HYTALE UPDATE 0.5.0"

We run 0.5.2 (`Implementation-Version: 0.5.2`, Revision `8b2f3de9…`). **Multiple `CustomUIHud` instances per player are now natively supported** — `HudManager.setCustomHud(playerRef, hud)` was historically single-slot, and after 0.5.0 you can stack them. This is the single biggest capability we were missing.

Concrete implications:

- A status badge HUD + a recent-items icon strip HUD + an Overseer-token overlay can all coexist on screen, each managed independently, no library required.
- The earlier "Multi-HUD System" feature in HyUI is now table-stakes — HyUI just gives it nicer ergonomics.

### Confirmed walls (these are NOT going away without first-party engine changes)

| Want | Possible? |
|---|---|
| Clickable button visible during gameplay (no input lock) | **No.** Events require modal Pages; HUDs cannot bind events. Confirmed in both local docs and HyUI docs. |
| Custom tab added to the built-in chat console | **No.** Chat console is hard-coded in the client (Noesis XAML), not in any asset pack. |
| Page that displays without pausing gameplay | **No.** All `CustomPageLifetime` values control dismissal, not modality. Pages are always full-screen modal. |
| Modifier+letter keybinds (Ctrl+I, etc.) | **No.** Client-side combos never reach the server. |
| `Ability1`/`Ability2`/`Ability3` keybinds | **Yes** via `PacketWatcher` on `SyncInteractionChains` (packet 290) — see entry below. |
| Multiple simultaneous HUDs | **Yes** — native since 0.5.0. |
| Software tabs within a modal Page (Chat / History / Settings) | **Yes** — RPGMobsAdminPage shows the hand-rolled pattern; HyUI's TabNavigationBuilder is the library version. |
| Item icons inline in chat messages | **No.** `Message` builder only exposes `.color/.bold/.italic/.link`. Icons live in `CustomUIPage`/`CustomUIHud` markup via `ItemGridSlot`. |
| Item icons inline inside `/os ui` chat bubbles | **Yes** — same `ItemGridSlot` element. Slotted into the bubble's row markup. |

### Process rule reinforced

The 2026-05-28 retraction got us 80% of the way out of the prior false wall, but it stopped at marketing copy instead of reading HyUI's actual docs. **Future audits**: read the docs, not the README. CurseForge descriptions + GitHub README + GitBook "intro" pages oversell consistently. Find the concrete code examples and event-listener docs; if a community lib does X, X will be shown in their own quickstart.

### Sources (so the next audit doesn't reinvent the trail)

- HyUI on CurseForge: <https://www.curseforge.com/hytale/mods/hyui>
- HyUI documentation: <https://hyui.gitbook.io/docs>
- HyUI on GitHub: <https://github.com/Elliesaur/HyUI>
- MultipleHUD (deprecated, useful for the version note): <https://www.curseforge.com/hytale/mods/multiplehud>
- Hytale Server Docs (Unofficial), HUD section: <https://hytale-docs.pages.dev/gui/hud/>
- Hytale Server Docs (Unofficial), GUI overview: <https://hytale-docs.pages.dev/gui/>
- Plugin UI guide (hytalemodding.dev): <https://hytalemodding.dev/en/docs/guides/plugin/ui>
- TroubleDev — Getting Started with Custom UIs: <https://www.troubledev.com/blog/getting-started-with-custom-uis-in-hytale>

---

## 2026-05-27 — Where to look when the page won't render

Client-side parse and binding failures surface **only in the client log** (`%APPDATA%/Hytale/UserData/Logs/<date>_client.log`), never the server log. When `/os ui` immediately disconnects with `Crash - Crash`, grep that log for `CustomUI`, `Disconnecting with error`, or your selector names. Three canonical messages we've hit:

- `Failed to parse file <X>.ui (line:col) – Could not resolve expression for property <P> to type <T>` — markup syntax / type mismatch at that location.
- `Failed to apply CustomUI event bindings ... Target element ... was not found. Selector: <X>` — `addEventBinding` got a selector that doesn't match a parsed element. Re-check `#` prefix and that the element ID in the `.ui` actually exists.
- `Failed to parse or resolve document for Custom UI AppendInline command. Selector: <X>` — your `appendInline` string is malformed (typo in an enum value, missing semicolon, unbalanced braces).

When in doubt, paste the offending markup into a minimal `.ui` file in `_references/.../examples/` and try it standalone — easier to bisect than chasing it inside a 5000-line page.

## 2026-06-04 - Slot 1 is a dev prefab-ghost visual probe

`OverseerKeybindListener` also hijacks hotbar slot `1` (`SwapFrom targetSlot=0`) as a
manual visual-tech test. Pressing `1` cancels/resyncs the predicted slot switch, raycasts from
the cached true client camera pitch, and stores a pending `PrefabPreviewStore` preview for
`Monuments/Encounter/City_Ruins/Lampposts/Farm/Encounter_City_Ruins_001` at the block the
player is looking at. It renders the current reversible block-shell ghost only; no LLM and no
sonar are involved.

The preview remains compatible with the normal command path: `/os-prefab-place confirm`,
`/os-prefab-place cancel`, and `/os-prefab-place left|right|forward|back|up|down [blocks]`
operate on the slot-1 preview. This is intentionally a throwaway probe for deciding which
ghost/hologram visual technique is viable before implementing the generalized M6
`manifest_ghost` / `dismiss_ghost` tool family.

---
