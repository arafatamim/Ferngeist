# Ferngeist

## Language

**Fence**:
Unless called a **Chart fence**, an `openui` fenced block in assistant text; the interpreter validates it against the **Catalogue**, whose components draw the result. Only the chat transcript draws it; a file preview or tool call's details show it as a code block.

**Catalogue**:
`ChatGenUiLibrary`, the list of components generated from the `@OpenUIComponent` declarations in `GenUiComponents.kt`: the components and props the interpreter validates a **Fence** against. Every declared component can be a fence's entry. A component draws whole or not at all: nested lists reach the app's parsers as raw values because the generated decoder silently drops malformed items, and the parser refuses the component; a valid sibling in the same `Card` still draws.

**Architecture map**:
The Ferngeist-owned OpenUI component with `title`, `nodes` and `edges`; `ArchMapData` owns its limits and path check, `ArchMapLayout` turns node ids into deterministic layers, and a tap opens the node's why and, when a path survives, its code through `LocalGenUiFileOpener`. A refusal logs `archmap_invalid: <reason>` under `FerngeistArchMap`.

**Chart**:
The numbers of a markdown table drawn as bars inside it, or as bars or lines below it. `readChart` decides whether a table has one and of which kind; the table itself always stays. Only the chat transcript draws it.

**Chart fence**:
A `chart` fenced block holding one markdown table, with an optional kind (`line` or `bar`) and quoted title after the word `chart`. It draws as that table with its **Chart**; with any other body it is a code block. It does not go through the **Catalogue**.

**Suggested replies**:
The Ferngeist-owned OpenUI component with `options`; a tap fills the composer draft instead of sending, and its limits are owned by `ReplyData`. A refusal logs `replies_invalid: <reason>` under `FerngeistReplies`.

**Session hint**:
The body text supplied by `SessionHintProvider`; `SessionHint.wrap` and `SessionHint.strip` own the tags that frame it, it is sent once, with the first prompt that is not a slash command, and it is stripped from echoed user text and refused as a chat title.
