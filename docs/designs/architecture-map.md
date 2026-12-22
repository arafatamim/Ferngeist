# Architecture map

*   **Author:** Tamim Arafat
*   **Status:** Implemented (Stages 1-2)
*   **Date:** 2026-12-06

--------------------------------------------------------------------------------

## Overview

An agent can draw a small architecture map inline with its answer: which modules or
services a change touches, and which one calls which. The map is a fenced `openui` block
using the existing `genui/` interpreter and the `GenUiBlock` renderer, the same delivery,
ordering, replay and persistence as a chart. `GenUiBlock` re-interprets every streamed
chunk (`GenUiBlock.kt:35-53`), so the map appears as soon as its one statement parses and
needs no new message kind or saved field.

The map is a **layered outline**, not a drawn 2D graph. Pure Kotlin groups the nodes into
layers with a cycle-safe longest-path pass; plain Compose draws each layer as a wrapping
row of 48dp node chips, with each node's outgoing relations as text. A tap opens a bottom
sheet with the node's why, its relations, and, when the agent supplied a valid path, an
Open action that uses the app's existing file opener.

**Recommendation:** ship the outline (the "smallest viable version" below). The drawn
graph is a later version with its own design, not a hidden extra in this one.

## Decisions

1.  Component name `ArchMap`; entry form `root = ArchMap(title, nodes, edges)`. Props bind
    positionally in catalogue key order (`GenUiLibrary.kt:30-31`, `Evaluation.kt:293-301`),
    so the order is fixed: title, nodes, edges.
2.  A node is `{id, label, note, path}`: `id` is a short string key, `label` is the display
    name, `note` is why the node matters, `path` is an optional repo-relative file. An
    edge is `{from, to, label}` with node ids; `label` is optional.
3.  Edges reference nodes by **string id**, not by language references. The interpreter
    does resolve value references (`Evaluation.kt:146-151`), and it *drops* an array
    element whose reference has not parsed yet (`Evaluation.kt:153-160`); inline objects
    and ids avoid that partial-array behaviour and are easier for a model to stream.
4.  Cut every field not needed for the stated job: no `kind`, `changed`, group/layer field,
    coordinates, URLs or arbitrary evidence. Layers are computed, not authored.
5.  The map is one component call, so it draws whole, like a chart, and only when the whole
    call parses. It is not a `Card` child in the hint, and invalid or over-limit input draws
    nothing; the message text still stands.
6.  Limits are enforced by `ArchMapData`, the same split as `ChartData`: the catalogue
    checks top-level prop kinds, the Kotlin parser enforces everything nested
    (`GenUiLibrary.kt:121-136` does not inspect object keys). Limits in the table below.
7.  Layout is pure Kotlin in `feature/chat/.../genui/map/`, not a library and not Compose.
    No graph-layout alias exists in `gradle/libs.versions.toml`; adding one for at most 8
    nodes is a dependency for a few dozen lines (AGENTS.md, smallest complete change).
8.  The renderer is plain Compose (a `Column` of `FlowRow`s of node chips), not a Canvas.
    No overlap can occur, 48dp targets come from `Surface`/`heightIn`, and the node list is
    the accessibility form. There is no parallel picture semantics.
9.  A tap opens a `ModalBottomSheet` following the chart's Values sheet
    (`ChartBlock.kt:197-216`), with label, relations, note and an optional Open action.
    Open calls the one existing opener, `localFileOpener` (`FileReferences.kt:81`), which
    `ChatScreenScaffold` already provides at both hosts (`ChatScreenScaffold.kt:289`,
    `:373`) and which prose file chips already use (`rememberFileChips`,
    `FileReferences.kt:101-107`). A map path opens exactly what a prose chip for the same
    path opens. No second file opener.
10. A path from an agent is untrusted. It must pass a shape check (relative, no scheme, no
    query/fragment, no `..`, under 120 chars) before it reaches the opener; an invalid path
    is dropped from the node, not fatal to the map. Existence is left to the existing
    loader, which already reports "No gateway workspace" or a read error. No URL, intent or
    `OpenUrl` path is added.
11. The hint stays one file, delivered on the first prompt. The map section is added and
    the card-wrapped chart example is removed to stay under 3.2 KiB (section 7).
12. No persistence, Room, `GatewayProtocol` or saved-state change: the fence is already part
    of the stored assistant text. No animation beyond `GenUiBlock`'s atomic reveal.

## The problem

The chart design deferred architecture maps because "a map needs a graph layout and a
tap-to-open-code action path that `GenUiBlock` does not have"
(`proactive-inline-charts.md`, Alternatives). The action path now exists: `localFileOpener`
is a composition local over `ChatIntent.OpenFile` (`FileReferences.kt:78-81`,
`ChatScreenScaffold.kt:198-212`). The remaining cost is layout, and a phone is the hard
case: the reading measure is 420dp at most (`MarkdownTheme.kt:23-24`) and a real phone is
about 360dp of content. A 2D graph of eight modules at that width is either cramped or
horizontally scrolled, and a horizontal scroll hides the relations the component exists to
show.

The research doc's first-release scope is "see which services a change touches; tap a node
to see why it matters and open the relevant code or evidence". That is node discovery plus
a why plus a path, not a pixel-accurate graph. The outline delivers those three and keeps
the relations in text, so the answer still stands without the component.

## Goals

*   An agent can show, unprompted, which modules a change touches and how they relate.
*   Nodes are tappable at 48dp; a sheet explains why a node matters and opens its real file
    through the existing sheet when a path is present.
*   Layout is deterministic and testable without Compose: layering, cycle handling, order.
*   The map is readable by TalkBack as an ordered list of nodes, each announcing its
    relations; the visual layer grouping is not the only carrier of meaning.
*   Invalid or over-limit content draws nothing. An unknown path never opens anything
    outside the workspace.

## Non-goals

*   A drawn node/edge picture, coordinates, curved edges, pan/zoom, or barycenter ordering.
*   A graph-layout dependency.
*   Node kinds, icons, severity, changed/unchanged flags, groups or manual layers.
*   Evidence other than a file path (command output, diffs, URLs). A diff is already a
    native ACP view.
*   Persisting tap state, node selection or a "visited" mark.
*   Replacing the native diff, approval or input flows.
*   Pre-checking that a path exists; the file loader is the one authority on that.

## Open questions

*   **Does the outline read as a "map"?** This is the main product risk, not a technical
    one. The validation plan measures whether maps get used and whether their relations are
    faithful; the drawn version is justified only if the outline's relations are unreadable.
*   **Gateway confinement.** The gateway repository was not reviewed. The client rejects
    `..` before the round trip, but `[INFERENCE]` the gateway is the actual boundary that
    confines a relative path to the checkout. This plan does not add a gateway change.
*   **Cycles.** Allowed and displayed; layering ignores back edges. A real dependency cycle
    can therefore put the two nodes at arbitrary relative depths. Accepted for a change
    map whose job is "touched + why", not a build graph.
*   **Hint growth.** The file is at 2451 bytes today. The proposed wording is 3206 bytes;
    a fourth component should split the hint or move to the MCP tool, not keep growing
    this file.

## Technical plan

### Data flow

```mermaid
flowchart LR
    F[openui fence] --> G[GenUiBlock]
    G --> R["GenUiComponents: ArchMap"]
    R --> B[ArchMapBlock]
    B --> D[ArchMapData: parse + limits]
    B --> L[ArchMapLayout: layers + relations]
    B -- tap --> S[ArchMapSheet]
    S -- Open --> O["localFileOpener(paths, null)"]
    O --> I[ChatIntent.OpenFile]
    I --> V[GitFileLoader / file sheet]
```

### 1. Shape

```openui
root = ArchMap("Checkout change", [
  {id: "app", label: "app", note: "hosts the new checkout entry", path: "app/build.gradle.kts"},
  {id: "chat", label: "feature/chat", note: "owns the new checkout sheet", path: "feature/chat/src/main/kotlin/com/tamimarafat/ferngeist/feature/chat/ui/ChatScreen.kt"},
  {id: "bridge", label: "acp-bridge", note: "carries the new event", path: "acp-bridge/src/main/kotlin/com/tamimarafat/ferngeist/acp/bridge/session/SessionBridge.kt"}
], [
  {from: "app", to: "chat", label: "hosts"},
  {from: "chat", to: "bridge", label: "calls"}
])
```

Catalogue entry in `GenUiComponents.kt`: add one `@OpenUIComponent ArchMap` declaration with
props in this order; `ChatGenUiLibrary` lists its generated handle:

| Prop | Kind | Required | Notes |
| - | - | - | - |
| `title` | string | yes | one line |
| `nodes` | array of object | yes | `id`, `label`, `note`, optional `path` |
| `edges` | array of object | no | `from`, `to`, optional `label` |

`nodes` and `edges` arrive as raw `List<OpenUIValue>`, so the parser sees every malformed
item instead of the generated decoder silently dropping it; the nested required keys and
lengths are `ArchMapData`'s job, exactly as `ChartData` owns the chart's series rules. The
parser refuses the map; a valid sibling in the same `Card` still draws.

Direction: `from` → `to` means "from calls/depends on to"; the renderer shows
`→ target (label)` under the source chip. A map with no edges is legal (one touched module
or several unrelated ones); the hint discourages it for trivial answers.

### 2. Limits and failure rules

Starting values; changed only with validation evidence. Justification is a phone screen and
the worst-case fence fitting under the 4 KiB fence cap.

| Limit | Value | Why |
| - | -: | - |
| Fence source | 4 KiB | one cap for every fence, checked by `GenUiBlock`; worst-case map below is ~3.7 KiB |
| Nodes | 8 | a change map is 3-6; eight 48dp chips + relation lines is about 1.5 phone screens |
| Edges | 12 | enough for 8 nodes without a hairball |
| Title | 60 chars | one line at 360dp |
| Node id | 24 chars | edge key; short |
| Node label | 32 chars | displayed once, must not wrap |
| Node note | 80 chars | one clause, fits the sheet without scrolling |
| Edge label | 24 chars | inline under the chip |
| Path | 120 chars | real repo-relative Kotlin paths fit; longer is an invitation to truncation |

Worst case: 8 nodes × (24 + 32 + 80 + 120 + ~44 syntax) + 12 edges × (~30 + 24 + 24 + 24)
+ title ≈ 3.7 KiB, under 4 KiB.

Failure rules, in order:

| Case | Result |
| - | - |
| Fence over 4 KiB | the whole fence draws nothing |
| No nodes, over node/edge cap | reject whole map |
| Title or any declared field over its cap | reject whole map |
| Node missing/blank/non-string `id`, `label` or `note` | reject whole map |
| Duplicate node id | reject whole map (ambiguous edges) |
| Edge missing/blank/non-string `from` or `to` | reject whole map |
| Edge endpoint is not a declared node | reject whole map (a broken edge must not be silently dropped) |
| Self-loop (`from == to`) | drop that edge; no information |
| Duplicate edge (`from`, `to`, `label` identical) | drop the later one |
| Cycle | keep all edges; layering ignores back edges |
| `path` fails the shape check | drop the path, keep the node; no Open action |
| `path` shape-valid but the file is absent | Open uses the existing loader, which shows its error |

Rejecting a dangling edge is deliberate: dropping it would draw a map that is subtly wrong.
The reply text must still state the key relations (hint rule), so a rejected map costs the
reader decoration, not the answer.

`ArchMapParse` returns a named failure (`too-many-nodes`, `too-many-edges`,
`field-too-long`, `malformed`, `duplicate-id`, `unknown-endpoint`, `empty`) and logs exactly
one line under `FerngeistArchMap`: `archmap_ok` or `archmap_invalid: <reason>` such as
`archmap_invalid: malformed`, from a `LaunchedEffect` like `ChartBlock.kt:57-62`.

### 3. Layout

Pure Kotlin, `ArchMapLayout.kt`, no Compose, no Android imports.

**Choice: (c) the non-spatial fallback, with (a)'s longest-path layering as its grouping
function.** The renderer is a grouped outline, not a drawing; the layering pass decides the
groups and the order, so the same stable algorithm can later feed the drawn version.

Input: ordered nodes and edges from `ArchMapData` (dangling/self/duplicate edges already
handled). Output: `layers: List<List<ArchNode>>`, `outgoing` and `incoming` by id.

1.  **Cycle-safe layering.** DFS from nodes in input order over outgoing edges, colours
    white/grey/black; an edge to a grey node is a back edge and is excluded from the
    layering graph only. Every node is still displayed, and back edges still show in
    `outgoing`.
2.  **Longest path.** Kahn's algorithm on the remaining DAG; sources start at layer 0;
    `layer(to) = max(layer(to), layer(from) + 1)`. Ties and the zero-indegree queue are
    ordered by the node's input index, so the result is deterministic.
3.  **Order within a layer is input order.** No barycenter: barycenter only reduces edge
    crossings in a 2D drawing, and this renderer has no 2D edges. Adding it would be code
    nobody can see.
4.  **Disconnected components** are legal; each source starts at layer 0 and components
    interleave by input order. No component grouping.
5.  **Wide layers** wrap. A `FlowRow` puts as many chips as fit and wraps the rest; there is
    no horizontal scroll. The markdown table scrolls horizontally (`MarkdownTable.kt:83`),
    but hiding a map's relations off-screen defeats the component; vertical wrapping keeps
    them visible and vertical drags still scroll the chat.

1 node = one chip; 2 nodes = one or two layers depending on the edge; 8 nodes = about 1.5
screens. Cycles terminate because the layering graph is a DAG; the test asserts every node
appears exactly once.

### 4. Rendering and accessibility

`ArchMapBlock` (Compose, `genui/map/`) follows `ChartBlock`'s shape: parse with `remember`,
log once, draw nothing on failure, otherwise draw.

*   Title: `titleSmall` semibold, `onSurface`.
*   One `FlowRow` per layer, 8dp horizontal and vertical gaps, a short mute connector
    between layers (decorative, no semantics). Node chips are `Surface(onClick)` with
    `surfaceContainerHighest` / `onSurface` and `RoundedCornerShape(10.dp)`, `heightIn(min =
    48.dp)`, 10dp padding. Label is `labelLarge` semibold, one line, ellipsis. The relation
    line is `labelSmall`, `onSurfaceVariant`, at most 2 lines, e.g.
    `→ feature/chat (hosts), acp-bridge (calls)`.
*   Tokens only: `MaterialTheme.colorScheme`; no hard-coded colours or dark/light branch.
*   No Canvas. A `Canvas` graph would need text measurement, node hit-testing and a parallel
    semantics tree; composables with drawn edges would need a custom `Layout` plus a draw pass
    that knows every child's position. Both are more code than the relations are worth here.
    The visual is a list; TalkBack reads the chips in layer order. Each chip is a
    button whose merged semantics node contains the label and its relation line; the sheet is
    the detailed form. The decorative connector has no semantics. This is the accessible map:
    "app, → feature/chat (hosts), button", then the next node; "double tap" opens the why.
    No separate picture description is shipped, because there is no picture.
*   No animation beyond `GenUiBlock`'s atomic reveal (`rememberAtomicRevealAlpha`,
    `GenUiBlock.kt:41-47`). The chart adds none of its own; the map does not either.
*   Streaming: `ArchMap` is one statement, so `root` appears only when the whole call parses;
    before that `GenUiBlock` shows "Building a view..." (`GenUiBlock.kt:49-53`). There is no
    partial node reveal. That matches the chart's arrival, not `Card`'s child-by-child growth.

### 5. Tap, sheet and opening a file

Tap a node → `ModalBottomSheet` (the chart's pattern, `ChartBlock.kt:197-216`):

1.  Label (`titleLarge`).
2.  "Uses: …" and "Used by: …" from `outgoing` / `incoming`, each `→ target (label)`; omit an
    empty direction. This is the full relation list the chip truncates.
3.  Note (`bodyLarge`, `onSurfaceVariant`). It is the reason the node matters.
4.  When `path` survives the shape check: the path in `bodySmall` and an "Open file" button
    (`heightIn(min = 48.dp)`) that calls `localFileOpener.current?.invoke(listOf(path), null)`.
    When the composition local is null (no gateway workspace), the button is absent; the note
    and relations still draw. Outside the transcript the fence is a code block, not a map.

The callback is the existing one: `ChatScreenScaffold` provides `openFile`
(`ChatScreenScaffold.kt:198-212, 289`), which dispatches `ChatIntent.OpenFile`
(`ChatIntent.kt:105-112`), resolved by `GitFileLoader.open` (`GitFileLoader.kt:58-80`).
No new intent, no second reader, no URL.

**Path validation** (pure, in `ArchMapData`): accept only a non-blank string ≤ 120 chars that
is not absolute (`/`, `~`, drive root), carries no URI scheme
(`^[A-Za-z][A-Za-z0-9+.-]+:`), no `?` or `#`, no backslash, and no `..` path segment. This is
stricter than `String.relativeTo` (`GitFileLoader.kt:170-177`), which accepts `..` and relies
on the gateway; it mirrors the `fileLink` checks (`FileMatching.kt:58-79`) and adds the
segment check. A rejected path is removed before it is ever shown as openable, so a
hallucinated or hostile path cannot reach the opener. A path that passes the shape but does
not exist is the loader's problem: the file sheet shows its own error, and the map still
stands. That is also how a relative prose path with no match behaves today
(`FileReferences.kt:44`); the difference is that this one never pre-checks the workspace
file list, which is keyed by name and refreshed only on git-status changes
(`ChatViewModel.kt:489-498`) and would wrongly reject untouched files.

Evidence other than a path is out of scope (§Non-goals). If the agent wants to justify a node
with something else, the note carries one clause; the reply text carries the rest.

### 6. Layering and modules

*   `openui` is an external dependency (`com.openui` KSP + Compose artifacts), so the map's
    parse and layout live in `feature/chat`, not in a library module.
*   New package `feature/chat/.../genui/map/` with four files: `ArchMapData.kt` (parse,
    limits, path check), `ArchMapLayout.kt` (pure layering/relations), `ArchMapBlock.kt`
    (outline, chip, tap state) and `ArchMapSheet.kt` (sheet and Open action, split to keep
    every function inside the house limit). Four files, under the 7-file limit.
*   `GenUiComponents.kt` gains one `@OpenUIComponent ArchMap` declaration; KSP generates
    `ArchMapComponent` and `ChatGenUiLibrary` lists it. `GenUiBlock.kt` is untouched.
*   `GenUiComponents.kt` is the one place a name becomes a drawing; `ChatGenUiLibrary` lists
    the generated handles, and the catalogue test (`ChatGenUiCatalogTest.kt`) then holds once the
    declaration lands.
*   The interpreter's catalogue sees `nodes` and `edges` as arrays of raw values
    (`List<OpenUIValue>`); the nested object shape is `ArchMapData`'s, because the generated
    decoder would silently drop a malformed object from a typed list instead of rejecting
    the map. The parser refuses the map; a valid sibling in the same `Card` still draws.
*   Konsist: `features.dependsOn(model, common, git, gateway, acp)` allows this
    (`ArchitectureTest.kt:15-28`); no new module, no layer raise.
*   `feature/chat`'s flat pile is untouched: the change lands in `genui/map/`. The renderer
    does reach `ui.localFileOpener` (`FileReferences.kt`), but that is the existing
    convention (`ReplyChips` reaches `selection.localReplyDraft`), not a new layer.

**Smells named**

*   *Nested validation in Kotlin that the catalogue cannot express.* Deliberate, exactly as
    `ChartData` does it today; the catalogue's `$ref` narrowing is not enforced for object
    arrays (`GenUiLibrary.kt:121-136`). One owner: `ArchMapData`.
*   *The hint is one growing file.* At 3.2 KiB it is near the point where the agent pays
    more attention to the catalogue than to the answer. If a fourth component arrives, split
    the body per component in resources and concatenate in `GenUiHintProvider`, or move the
    catalogue to the MCP tool.
*   *The outline is a deliberate reduction of "map".* The maintainer should accept that
    word or rename the component (`ArchOutline`), because a user who reads "map" may expect
    drawn edges.

**Pushback on scope**

The drawn 2D graph is the wrong first version for this client. The content width is 360-420dp
(`MarkdownTheme.kt:23-24`, `MessageBubble.kt:288`); there is no graph-layout library in the
version catalogue (`gradle/libs.versions.toml` has Vico for charts and nothing for graphs);
and the chart decision explicitly used a library to avoid hand-writing axes, labels and hit
testing (`proactive-inline-charts.md`, decision 7). Hand-writing coordinates, edge paths,
node hit-testing and a parallel accessibility tree is the largest renderer in the catalogue
for a marginal gain over an outline that is complete, testable and readable. Ship the
outline; let validation decide whether the picture is owed.

### 7. Hint

(superseded: `genui_hint.md` now holds `%CONSTANT%` placeholders that `GenUiHintProvider` fills
from the enforced limits, so the hint cannot drift; `GenUiHintLimitsTest` is gone.)

`genui_hint.md` is 2451 bytes today. The proposed body is **3206 bytes** (under 3.2 KiB by
about 70 bytes), so the total stays inside the stated budget. The trims: delete the
card-wrapped chart example, hoist the 4 KiB cap into the intro so it is stated once, and
change "two interactive components" to three. Map wording, exactly:

> Architecture map: when the answer explains which modules a change touches or how they
> relate, add one fence whose entry is `root = ArchMap(title, nodes, edges)`. A node is
> `{id, label, note, path}`: `id` is a short key edges use, `label` names it, `note` says why
> it matters, and `path` is an optional repo-relative file you have seen. An edge is
> `{from, to, label}` using node ids. Use only paths you have seen, and state the key
> relations in the text too. Not for a trivial one-file answer or a text-only request.
>
> ```openui
> root = ArchMap("Checkout change", [{id: "app", label: "app", note: "hosts the new checkout", path: "app/build.gradle.kts"}, {id: "chat", label: "feature/chat", note: "owns the new sheet"}, {id: "bridge", label: "acp-bridge", note: "carries the event"}], [{from: "app", to: "chat", label: "hosts"}, {from: "chat", to: "bridge", label: "calls"}])
> ```
>
> At most 8 nodes and 12 edges; labels under 32 chars, notes under 80 chars, paths under 120 chars.

The full proposed file (all three components) is reproducible by replacing the intro and
inserting this section after the chart paragraph; it is not reproduced here to keep this
design terse.

`GenUiHintLimitsTest` must change: `statedLimit("characters")` uses `.single()`, and the map
sentence uses "chars" three times. Add `statedLimit("nodes")`, `statedLimit("edges")`, and
phrase-anchored assertions for labels/notes/paths (`Regex("labels under (\\d+) chars")`,
etc.). `statedLimit("KB")` still finds one "4 KB" after the hoist. The hint test is the guard
that the numbers the agent reads are the ones `ArchMapData` enforces.

Delivery is unchanged: `GenUiHintProvider` reads the same file once and fills the placeholders
to return the final hint text; `SessionBridge` prepends it on the first prompt. The added text
is about 200 tokens (bytes / 4 estimate) per session, on every agent, whether or not it draws
a map.

## Alternatives considered

### Drawn 2D graph (deferred full version)

Layered top-to-bottom with longest-path layering + barycenter ordering, nodes as fixed
120×48dp boxes positioned by a custom `Layout`, edges in a `Canvas` behind, horizontal scroll
for wide layers, a parallel semantics list for TalkBack, and a `getUnclippedBoundsInRoot`
test for overlap. It is the literal "map". Rejected for this version: it is the largest code
in the component set, the 360dp canvas makes crossing edges likely, horizontal scroll hides
relations, and the a11y tree must be kept in sync with a picture that cannot be read. Build it
only if validation shows users cannot follow the outline's relations.

### A graph-layout library

No candidate is in `gradle/libs.versions.toml`. `[INFERENCE]` a JVM graph library (ELK,
JGraphT layered) would also add Android packaging and size for a graph of at most 8 nodes;
this was not evaluated. Rejected by the dependency policy and the small input.

### Reference edges (`Edge(a, b)` with node variables)

The language supports `a = {...}` references, but an unresolved reference is dropped from an
array (`Evaluation.kt:153-160`), and edges would then need a second catalogue component whose
props are component slots. String ids are simpler, survive streaming, and leave the graph
semantics in Kotlin. Rejected.

### Node `kind`, `changed`, groups, manual layers

Each adds a field the renderer must style and the layout must reason about. The map's job is
"these modules, why, where"; layers are computed. Cut.

### Deriving a map from prose or tool calls

Not rejected as a future alternative, but not this design. A tool-call file set says which
files changed, not which modules call which; the agent's own explanation is the only source
of relations. No Stage 0-style derivation arm.

### MCP `render_visual`

Not needed: the fence already gives persistence, ordering, replay and restart recovery, the
same reasoning as the chart design. Revisit only if fences prove unreliable.

## Detailed implementation

### Stages

*   **Stage 1 (data, layout, outline):** catalogue entry, `ArchMapData`, `ArchMapLayout`,
    the renderer row, the outline UI (no sheet), the hint and the pure tests. A tap does
    nothing yet.
*   **Stage 2 (sheet and open):** sheet, relation list, path validation, Open through
    `localFileOpener`, strings, Compose test.
*   **Stage 3 (validation):** the fixed prompt set, the opt-in score tool, the run and the
    decision. No code change unless the decision is to build the drawn version.

### Files

Data and rendering

1.  `feature/chat/src/main/kotlin/.../genui/GenUiComponents.kt` (modify): the
    `@OpenUIComponent ArchMap` declaration; prop order title, nodes, edges; its
    generated handle is listed in `ChatGenUiLibrary`.
2.  `feature/chat/src/main/kotlin/.../genui/map/ArchMapData.kt` (new): parse a validated
    `ArchMap` component, apply the limits and failure rules, validate/drop paths, expose the
    parse outcome and log label.
3.  `feature/chat/src/main/kotlin/.../genui/map/ArchMapLayout.kt` (new): pure cycle-safe
    longest-path layering plus `outgoing`/`incoming`.
4.  `feature/chat/src/main/kotlin/.../genui/map/ArchMapBlock.kt` (new): Compose outline,
    node chip, relation line, layer connector.
5.  `feature/chat/src/main/kotlin/.../genui/map/ArchMapSheet.kt` (new): the tap sheet, its
    relations and the Open action.
6.  `feature/chat/src/main/kotlin/.../genui/GenUiComponents.kt` (modify): one
    `@OpenUIComponent ArchMap` declaration, plus `ChatGenUiLibrary.kt` registering its
    generated handle. There is no `GenUiNodes.kt`; KSP generates the renderer.
7.  `feature/chat/src/main/res/values*/strings.xml` (modify, six files): "Open file",
    "Uses" and "Used by"; node text comes from the component.

Hint and docs

8.  `feature/chat/src/main/resources/genui/genui_hint.md` (modify): the map section, the
    three-component intro, the hoisted 4 KiB rule, the card-chart example removed; limits stay
    as `%CONSTANT%` placeholders filled by `GenUiHintProvider`.
9.  `docs/designs/architecture-map.md` (this file).
10. `docs/validation/openui-map.md` (new): the fixed prompts, run record, metrics and
    results table.
11. `GLOSSARY.md` (modify): add **Architecture map** — the Ferngeist-owned OpenUI component
    with `title`, `nodes` and `edges`; `ArchMapData` owns its limits and `ArchMapLayout` turns
    ids into deterministic layers; a tap opens the node's why and, when a path is present,
    its code through `localFileOpener`.

Tests

12. `feature/chat/src/test/kotlin/.../genui/map/ArchMapDataTest.kt` (new): every limit and
    failure reason, dangling/duplicate/self edge decisions, path shape, both the valid and
    invalid forms, and a catalogue round trip.
13. `feature/chat/src/test/kotlin/.../genui/map/ArchMapLayoutTest.kt` (new): chain, diamond,
    disconnected components, a 2-cycle, a self-loop already removed, determinism, every node
    exactly once.
14. `feature/chat/src/test/kotlin/.../genui/map/ArchMapBlockTest.kt` (new): render a map; tap
    a node; the sheet shows label, note and relations; Open calls the provided
    `localFileOpener` with `[path]` and null line; an invalid path has no Open; no opener
    hides Open but keeps the note.
15. `feature/chat/src/test/kotlin/.../genui/GenUiHintLimitsTest.kt` (superseded: removed;
    `GenUiHintProvider` fills the placeholders from the enforced limits).
16. `feature/chat/src/test/kotlin/.../genui/map/ArchMapTranscriptScoreTest.kt` (new, opt-in):
    reads `-Dmap.transcripts=<dir>`, validates fences with the app's interpreter +
    catalogue + `ArchMapData`, checks paths exist in the checkout, writes
    `build/reports/map-score.md`; skips when the property is absent.

### Tests and the three questions

| Test | Behaviour it guards | Credible regression |
| - | - | - |
| `ArchMapDataTest` | limits and failure classes; dangling/duplicate/self decisions; path sanitization | a limit or rule drifts, or a hostile/short path reaches the opener |
| `ArchMapLayoutTest` | deterministic layering, cycle termination, one layer per node | a cycle hangs or a node is dropped/duplicated; tie-break changes |
| `ArchMapBlockTest` | tap → sheet content, Open callback arguments, no-opener host | the tap stops opening, the wrong path is passed, or a chat with no workspace offers a dead action |
| `GenUiHintLimitsTest` | (superseded: removed; `GenUiHintProvider` fills the placeholders from the enforced limits) | a limit changes and the agent is told the old one |
| `ArchMapTranscriptScoreTest` | not a unit test; opt-in measurement only | n/a (never gates the build) |

No test asserts styling, colours, previews, or that a composable exists. No overlap test: the
renderer is a `Column`/`FlowRow`, so overlap is structurally impossible; asserting the
platform's layout is not a behaviour test. The pure layout test asserts one layer per node,
which is the meaningful invariant.

### Validation plan

`docs/validation/openui-map.md` fixes the prompt set before any run. Categories and counts;
the fixed IDs live in that file, these are representative:

| Category | Prompts | Map expected | Examples |
| - | -: | - | - |
| Component-worthy (which modules a change touches, or how they relate; never says map, diagram or visual) | 12 | yes | "If I change how chat messages are persisted, which modules are involved?"; "Explain how a prompt gets from the composer to the agent, including the modules on the way." |
| Single-value | 4 | no | "Which module contains `ChatScreen.kt`?"; "What does `gradle/libs.versions.toml` pin for Kotlin?" |
| Missing data | 4 | no | "Which modules does the payments service touch?" (no payments service); "Show the architecture of the auth gateway." |
| Text-only | 4 | no | "In prose only, where does a prompt go?"; "Without visuals, explain the chat data flow." |

Protocol: Claude, Codex and OpenCode at recorded model versions; 3 runs per prompt per
version; arm A without the hint, arm B with `feature/chat/build/reports/genui-hint.txt`
(written by the scoring test, already wrapped) as the first prompt's leading block; save each
reply verbatim with the chart's run-record fields (`docs/validation/openui-chart.md`).

Metrics per agent/model:

| Metric | Definition | Reference |
| - | - | - |
| Fence rate (B) | component-worthy runs with a fence containing `ArchMap` | at least 50% |
| Bad payload (B) | `ArchMap` fences failing `ArchMapData` or the catalogue, over fences | under 10% |
| Path validity (B) | parsed maps where a `path` does not exist in the checkout | under 10% |
| Relation faithfulness (B) | sampled maps whose edges are contradicted by the code | report; no automated line |
| Clean (B) | fences in single-value, missing-data and text-only runs | zero |
| Notes/paths present (B) | parsed maps with a note on every node, and at least one valid path | report; both are the value |
| Added input tokens | hint bytes / 4, and A vs B input token means where reported | report |

Decision rule (advisory): if the fence rate is under 50%, bad payload over 10%, paths mostly
absent, or the sampled relations are wrong, drop the component. If the content is good but
the outline reads poorly, consider the drawn version as its own design. If the maps pass but
users ignore them, the component is decoration and should be cut.

Scoring tool: `ArchMapTranscriptScoreTest`, same shape and command pattern as
`ChartTranscriptScoreTest`:
`./gradlew :feature:chat:testDebugUnitTest --tests '*ArchMapTranscriptScoreTest' -Dmap.transcripts=<dir>`.
It uses the app's markdown routing, interpreter and `ArchMapData`; path existence is checked
against the checkout the transcripts came from; a hand-made sample lives under
`feature/chat/src/test/resources/map-transcripts`. Known limits mirror the chart tool's:
only top-level fences, no nested ones; path existence is a proxy for truth; faithfulness is
sampled by a human.

### Checks

*   Stage 1: `./gradlew :feature:chat:testDebugUnitTest detekt ktlintCheck :konsist:test`.
*   Stage 2: the same; add `android preview` renders for a 3-node map, an 8-node map, a cycle
    and an invalid fence (nothing drawn).
*   Not run by this plan: Gradle, devices, emulators, the validation runs. No real agent has
    drawn a map yet.

## Risks

*   **The outline may not satisfy the word "map".** This is the main risk. It is a product
    judgement the validation run informs; the drawn version is a separate, larger design.
*   **Cycle depth is arbitrary.** Back edges are displayed but do not influence layering.
    Acceptable for a touched-modules map; not a build-graph answer.
*   **Path hallucination.** Shape validation prevents escape and bad schemes, not a
    plausible-but-wrong file. The existing loader reports the miss, and the note/text still
    stand. The gateway's own confinement was not reviewed (`[INFERENCE]` the boundary holds).
*   **The hint is near budget.** 3206 of ~3277 bytes. Any further addition must trim
    something else or split the hint.
*   **Late arrival while streaming.** The map is invisible until the call's closing bracket;
    no progressive structure. Same as the chart, and the "Building a view..." line covers it.
*   **Nested validation is duplicated knowledge.** The JSON documents and `ArchMapData`
    enforces; a schema change can drift from the parser. The data test is the guard.
*   **No device verification.** Layout at font scale, TalkBack verbosity and the sheet's
    behaviour on a real phone remain unverified. `[INFERENCE]` the chip/FlowRow approach
    wraps at 320-420dp; previews and the Robolectric test are the only checks planned.

## Smallest viable version vs full version

**Smallest viable (recommended):** the outline above — 3 new Kotlin files, 1 JSON entry, 1
renderer row, 1 hint edit, 3 pure/Compose tests. Cuts: drawn edges, barycenter, horizontal
scroll, node kinds/groups/flags, Card nesting, tap persistence, animations, pre-existence
checks, evidence beyond a path, MCP. It fully answers "which modules does this change touch,
why does each matter, and where is the code".

**Full version (deferred):** the same data, limits and hint, plus a 2D layered drawing with
barycenter ordering, fixed node boxes, `Canvas` edges, horizontal scroll for wide layers, a
parallel semantics tree, and overlap/bounds tests. It adds 1-2 files and roughly doubles the
renderer and test surface. It should be a separate design with its own preview and
accessibility review, not an extension smuggled into this one.
