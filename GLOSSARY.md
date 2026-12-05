# Ferngeist

## Language

**Fence**:
An `openui` fenced block in assistant text; the interpreter validates it against the **Catalogue** and the **Renderer table** draws the result.

**Catalogue**:
`library.json`'s declared components and props, which the interpreter validates a **Fence** against.

**Renderer table**:
`genUiRenderers`, one row per **Catalogue** component mapping its name to a drawing; a row without a drawing is child-only and can never be the fence's entry.

**Chart**:
The Ferngeist-owned OpenUI component with `kind`, `title`, `series` and `unit`; its limits are owned by `ChartData`.

**Session hint**:
The body text supplied by `SessionHintProvider`; `SessionHint.wrap` and `SessionHint.strip` own the tags that frame it, it is sent once on the first prompt, and it is stripped from echoed user text.
