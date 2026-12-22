# Ferngeist

## Language

**Fence**:
An `openui` fenced block in assistant text; the interpreter validates it against the **Catalogue** and the **Renderer table** draws the result. Only the chat transcript draws it; a file preview or tool call's details show it as a code block.

**Catalogue**:
`library.json`'s declared components and props, which the interpreter validates a **Fence** against.

**Renderer table**:
`genUiRenderers`, one row per **Catalogue** component mapping its name to its drawing; every row draws, so any declared component can be the fence's entry.

**Architecture map**:
The Ferngeist-owned OpenUI component with `title`, `nodes` and `edges`; `ArchMapData` owns its limits and path check, `ArchMapLayout` turns node ids into deterministic layers, and a tap opens the node's why and, when a path survives, its code through `LocalGenUiFileOpener`.

**Chart**:
The Ferngeist-owned OpenUI component with `kind`, `title`, `series` and `unit`; its limits are owned by `ChartData`.

**Suggested replies**:
The Ferngeist-owned OpenUI component with `options`; a tap fills the composer draft instead of sending, and its limits are owned by `ReplyData`.

**Session hint**:
The body text supplied by `SessionHintProvider`; `SessionHint.wrap` and `SessionHint.strip` own the tags that frame it, it is sent once, with the first prompt that is not a slash command, and it is stripped from echoed user text.
