# Proactive inline charts

*   **Author:** Tamim Arafat
*   **Status:** Superseded in part by `table-charts.md`: charts moved from the OpenUI `Chart` component to markdown tables, suggested replies moved to a `replies` fence (`suggested-replies.md`), and OpenUI was removed. The session hint design still applies.
*   **Date:** 2026-12-03

--------------------------------------------------------------------------------

## Overview

Ferngeist lets an agent decide, on its own, to show an interactive chart next to its text answer. The chart is drawn natively in Compose. The text answer must make sense without the chart; the chart adds something plain text does not, such as comparing several benchmark runs, hiding a series, or tapping a point to see the measurement behind it.

The agent writes the chart as an `openui` fenced block inside its normal message text. Ferngeist already parses and renders `openui` fences through the in-repo `genui/` module and `GenUiBlock`. Because the chart travels inside message text, ordering, reattach and persistence come from the existing message stream. A hint, prepended to the first prompt of each session, tells the agent that the `Chart` component exists.

Before building the renderer or the hint code, a measurement stage (Stage 0) checks two ways to get a chart and compares them: the agent emits a fence when given the hint, or Ferngeist derives a chart from a markdown table the agent already wrote. If tables cover as many component-worthy replies as fences do, this design stops and a table-derivation design replaces it.

## Decisions

Recorded decisions, so that no other section needs to restate them.

1.  Charts plus suggested replies in this release. Architecture maps, design previews and what-if explorers are later work; suggested replies are specified in `suggested-replies.md`.
2.  Delivery is a fence in message text with a hint. An MCP `render_visual` tool is designed only if Stage 0 fails.
3.  The format is OpenUI, using the existing `genui/` parser. No second schema.
4.  The hint is always sent, to every agent, on the first prompt of a session. No toggle, no allowlist, no gateway data, no disclosure surface. Risk accepted: users cannot see that Ferngeist adds text to the first message, and that text appears in the agent's own transcript and costs tokens on agents that never use charts.
5.  System prompt append is not used: ACP SDK 0.34.0 has no `systemPrompt` field on `session/new` (checked in `acp-model-jvm-0.34.0.jar`). Revisit after an SDK upgrade.
6.  The Stage 0 gate is advisory. The numbers are reference lines; the author decides after reading the results.
7.  The chart library is Vico (`com.patrykandpatrick.vico:compose-m3`, version 3.4.0). It supplies the axes, the category-label placement and the horizontal scroll, so Ferngeist writes no drawing, layout or hit-testing code of its own.
8.  The size of a fence is bounded only by the agent's reply. Ferngeist adds no cap on stored text. A reply over the 8 MB saved-state cap already forces a full reload today; this feature does not change that.

## The Problem

Agents answer data-heavy questions, such as "compare these benchmark runs", with a wall of text or a markdown table. On a phone that is hard to scan, and there is no way to hide a series or look at one data point.

Ferngeist cannot show a chart today. The OpenUI catalog it ships has Card and Text, and no chart (superseded: the catalogue is now generated, see GenUiComponents.kt). Nothing in `acp-bridge` or `feature/chat` tells an agent that `openui` fences exist, so agents have no reason to write one.

The solution has three parts: a `Chart` component in the catalog, a native renderer with tap handling, and a hint that tells agents the component exists. The open risk is that agents may not write the fence unprompted, which Stage 0 measures.

## Goals

*   An agent can choose, without being asked, to show a line or bar chart inline when a chart conveys the answer better than text.
*   The chart is native Compose (Vico), fixed height, tap-only (no pan or zoom). Tapping shows Vico's marker for the nearest point; a "Values" button opens a bottom sheet with the full list. Legend chips toggle series. Touch targets are at least 48dp.
*   The text answer always stands on its own: the hint requires the agent to state the key numbers in text. An invalid or over-limit chart draws nothing.
*   Stage 0 produces, per agent and model version, the numbers the author needs to decide whether to continue (see Stage 0 protocol).
*   The hint does not appear in the user's own message bubble, either live or when a session is reloaded.
*   If the result is clunky, agents do not use it reliably, or it adds nothing, the feature is dropped.

## Non-Goals

*   Architecture maps, design previews, what-if explorers. Suggested replies are covered by `suggested-replies.md`, not this design.
*   Replacing ACP input, decisions, approvals or per-file diffs with OpenUI content.
*   A Ferngeist-owned JSON schema next to OpenUI.
*   MCP delivery, unless Stage 0 fails.
*   A Room schema change, a `GatewayProtocol` bump, or a saved-state format change.
*   Pan or zoom of the chart.
*   A per-agent switch, allowlist or disclosure surface for the hint (decision 4).

## Open Questions

*   **Vico fit**: settled. Vico 3.4.0 compiles warning-free against the pinned Kotlin (`2.4.21`) and Compose BOM (`2026.11.01`) with its `lineModel`/`columnModel` builders, and is used (decision 7). Its bottom axis ellipsizes a category label to its own slot, which fixes the overlapping long labels, and `rememberVicoScrollState` pans the plot with the value axis pinned. Tap-to-inspect is Vico's marker (toggle on tap); the marker API reports positions, not a selection callback, so the bottom sheet is opened by the focusable "Values" button instead of by tapping a point.
*   **OpenUI Lang syntax for nested series**: the exact `Chart(...)` argument syntax is taken from the `genui/` conformance fixtures when item 3 is written, and checked by the item 15 test. This doc shows a shape, not final syntax.
*   **Fence block key**: settled in Stage 1. There is no chart saveable key: `rememberSaveable`'s `key` parameter is deprecated in Compose 1.13, and its `inputs` parameter does not validate on restoration (`BlockIdAllocator` restarts `block.id.raw` at 1 per parsed document, so a document-local id cannot name a chart across a reload). The legend mask is scoped positionally by the transcript's keyed lazy rows, and its saved value carries the chart's legend identity (`kind`, `title`, series names); a mask that does not match the chart at that slot, or does not fit its series count, restores as all series visible.
*   **Gateway replay and restart durability**: the gateway repo (`ferngeist-acp-gateway`) was not reviewed. This matters only for the MCP fallback.

## Technical Plan (Architecture)

### Prerequisite: land `genui/`

`genui/` (parser, interpreter, vendored OpenUI conformance fixtures), `feature/chat/.../genui/` (`GenUiBlock.kt`, `GenUiComponents.kt`, `ChatGenUiLibrary.kt`), the `openui` fence routing in `markdown/MarkdownBlocks.kt` and `markdown/MarkdownReveal.kt`, and the layer rules in `konsist/.../ArchitectureTest.kt` are uncommitted in the working tree (`git ls-files genui` is empty). They must be committed before Stage 0. Without them the fence has no renderer.

### Data flow

```mermaid
flowchart LR
    H[genui_hint.md body via SessionHintProvider, framed by SessionHint.wrap] --> SB
    subgraph acpbridge ["acp-bridge"]
      SB[SessionBridge.sendPrompt] -- hint block + user blocks, first prompt only --> A[(Agent)]
      A -- echo and assistant text --> UMR[UserMessageRules: strip hint span, then merge and dedup]
      A -- assistant text with openui fence --> R[SessionMessageReducer]
    end
    UMR --> S[saved chat state, format v7]
    R --> S
    R --> VM[ChatViewModel]
    VM --> UI[MarkdownBlocks]
    UI -- openui fence --> B["GenUiBlock: when on component type"]
    B -- Chart branch --> C[ChartBlock: Vico chart + bottom sheet]
```

The chart is a fenced block inside assistant text. No new message kind, ACP event or persisted field is added.

### 1. Chart component in the catalog

In `feature/chat/.../genui/GenUiComponents.kt`:

*   Add an `@OpenUIComponent` `Chart` declaration and list its generated handle in `ChatGenUiLibrary`.
*   Props in this order, because arguments bind positionally by key order: `kind` (`line` or `bar`), `title`, `series`, `unit` (optional, last). `series` arrives as raw `List<OpenUIValue>` of `{ name, points }` objects, each point `{ label, value }`, because the generated decoder would silently drop a malformed item; `parseChart` in `ChartData.kt` sees every item and refuses the component.
*   Entry form: the catalog `root` is `Card`, and a bare `Chart(...)` statement is not an entry. The fence is either `root = Chart(...)` or `root = Card("title", [Chart(...)])`. The hint shows one worked example of each.

`ChartData` parses a `GenUiValue.Component` of type `Chart` and enforces provisional limits. These numbers are starting values, changed only with evidence from Stage 0:

| Limit | Value |
| - | - |
| Fence source | 4 KB (checked once per fence by `GenUiBlock`; an oversize fence draws nothing) |
| Series per chart | 4 |
| Points per series | 24 |
| Values | finite numbers only |
| Chart height | 220dp |
| Tap snap radius | 24dp |
| Legend chips on by default | all series |

A chart over a limit, with no points, with non-finite values or with a malformed nested value yields a named failure reason and draws nothing. Nothing else in the message is hidden: a valid sibling in the same `Card` still draws.

### 2. Chart rendering

`ChartBlock` (new file, `feature/chat/.../genui/chart/`) draws a `ChartData` with Vico (decision 7):

*   Fixed height, no pan, no zoom, so vertical drags always scroll the chat list. A chart whose category labels do not fit scrolls horizontally (Vico's scroll state) like the markdown tables; a chart whose categories fit shows no scrolling.
*   Legend chips toggle series, each at least 48dp. `ChartPlot` owns the axis, colour slots and visibility: categories come from all series, matched by label, and do not change when a series is hidden; each series keeps its colour.
*   A tap toggles Vico's default marker, which names the nearest point's values in place. The marker API exposes positions, not a selection callback, so the sheet is not driven by a tap.
*   A focusable "Values" button below the chart opens a bottom sheet with the full value list, so screen-reader users do not depend on tapping the chart.
*   When the legend hides every series, a muted "Select a series to show it" line replaces the plot; the chips stay in place so a series can be turned back on.
*   The legend mask uses `rememberSaveable` scoped by position, with the chart's legend identity (`kind`, `title`, series names) saved beside it, so it survives the item leaving the `LazyColumn` viewport, does not reset while the fence streams, and is never restored onto a different chart. The "Values" sheet is transient (`remember`), not saved.
*   `GenUiBlock.kt` gets only a bare `"Chart" -> ChartBlock(...)` branch and the `renderedComponents` entry. The file already has about 21 top-level functions against detekt's limit of 15 (`TooManyFunctions`), so no wrapper function is added there.
*   Render outcomes are logged from an effect (not the composable body), once per chart, under the tag `FerngeistChart`: `chart_ok`, or `chart_invalid: <reason>` such as `chart_invalid: too_many_points`. A fence over the byte cap logs `genui_oversize` under `FerngeistGenUi`.

### 3. Telling the agent (hint)

*   The hint body is one resource file, `feature/chat/src/main/resources/genui/genui_hint.md`: the instruction text with `%CONSTANT%` placeholders and no tags, covering Chart, ArchMap and SuggestedReplies. `GenUiHintProvider().hint` is the final text with the enforced limits filled in, so the hint cannot drift; nothing else reads the resource file directly. For Stage 0 arm B, paste `feature/chat/build/reports/genui-hint.txt`, written by the scoring test and already wrapped in the context tags, not the resource file.
*   `SessionHint` (`core/model`) owns the framing: its tag constants are private, `wrap(body)` puts the body between `<ferngeist-instructions>` and `</ferngeist-instructions>`, and `strip(text)` removes a complete tagged span. No other class knows the tag strings.
*   Content: when a chart conveys the answer better than text, write an `openui` fence whose entry is `root = Chart(...)` or `root = Card(...)` (one worked example each, Chart and SuggestedReplies); use verified data and label estimates; state the key numbers in the text as well; prefer plain text for simple answers; use the native ACP flow for input, decisions, approvals and diffs; offer suggested replies only after a follow-up the agent would otherwise offer in prose.
*   `SessionHintProvider` (new, `core/model`) returns the final hint text from `GenUiHintProvider`. `acp-bridge` depends only on `core/model` and `gateway-client`, and `genui` depends on nothing, so the provider is how the text reaches `acp-bridge`, and `SessionHint.wrap` is how `SessionBridge` frames it.
*   `SessionBridge.sendPrompt` sends the hint with the first prompt that is not a slash command, so a command reaches the agent exactly as typed. It decides this before it calls `runtime.onLocalPromptStarted`: the prompt does not start with `/`, and the session snapshot has no user message (`snapshot.value.messages` with `Role.USER`) other than slash commands. It passes the wrapped hint to `sendWithRollback`, which prepends one text block holding it before the blocks from `userContentBlocks(...)`. The check must come before the optimistic add, because the optimistic message is itself a user message.
*   The `SessionHintProvider` parameter of `SessionBridge` is nullable with a default of null, so existing tests and construction sites compile unchanged and send no hint.
*   Strip: the echo path merges the agent's echoed blocks into the optimistic bubble by `clientId` and deduplicates on exact text equality (`UserMessageRules.kt`). `appendUserText` therefore removes the tagged span with `SessionHint.strip` before `applyPromptEcho` and `deduplicateOrMergeUserMessage`, for both a live echo and a reloaded session. Stripping later would show the hint live or create a duplicate user bubble.
*   Titles: an agent that names a chat after its first prompt can report the hint as the title, cut before the end tag. `SessionHint.titleOrNull` refuses it where titles enter the app: the session list, `session_info_update` and the gateway's project chats.
*   Known limits, accepted: the hint can be dropped when an agent compacts its context; "first" comes from the app's messages, so if the agent loses its session while the app keeps the messages, the hint is not resent for the rest of that chat; a first message sent through steer carries no hint; the fence appears as raw text in message copy, search and export.

### 4. Persistence

The chart source is part of the assistant text segment already stored in the per-chat JSON (`SessionStateStore`, format v7). No Room change, no `GatewayProtocol` bump, no new saved field, so the format stays at 7. The 8 MB `MAX_STATE_BYTES` behaviour is unchanged (decision 8).

### 5. Observability

The validation harness records, for each run: prompt ID, category, agent and model version, whether the hint was present, and the outcome `no_fence`, `fence_other_component`, `chart_invalid: <reason>`, `genui_oversize`, `chart_ok`, and whether the reply contained a chartable table. "No fence" is a recorded outcome, so rates can be computed. On Android `ChartBlock` logs under `FerngeistChart` and `GenUiBlock` under `FerngeistGenUi`. `SessionDebug` is disabled and goes nowhere; this plan does not rely on it.

### 6. Layering

*   `core/model`: `SessionHintProvider` (final hint text) and `SessionHint` (tag framing) only.
*   `acp-bridge`: `SessionBridge` wraps the body with `SessionHint.wrap` and prepends it; `UserMessageRules` strips it with `SessionHint.strip`. No tag strings in this module, no dependency on `genui`.
*   `feature/chat/genui/`: `ChartData`, `ChartPlot`, `ChartBlock`, `replies/ReplyData`, `replies/ReplyChips`, `GenUiHintProvider` (implements `SessionHintProvider`). `feature/chat/ui/` already has about 29 files, over the 7-file guideline, so new code goes in `genui/`.
*   `app`: `AppModule` supplies the provider to `ChatConnectionHub`.

### 7. Fallback to MCP (not built here)

If Stage 0 shows agents do not write the fence reliably and tables do not cover the gap, design a gateway-owned MCP tool `render_visual` whose payload is the same fence source. It needs non-empty `mcpServers` in `SessionGateway.kt` and `SessionCatchUp.kt`, a gateway endpoint in the separate `ferngeist-acp-gateway` repo, and size checks at gateway ingress. It is a separate design.

## Alternatives Considered

### Ferngeist-owned JSON schema instead of OpenUI

Rejected by author: no other agent or client consumes OpenUI, so the format gives no interoperability today. But `genui/` already parses and renders OpenUI with a vendored conformance suite, and a JSON schema would be a second parser and catalog for no gain.

### MCP tool `render_visual` as the primary channel

Deferred by author. A fence inside message text already gets persistence, ordering, reattach and restart recovery. MCP would add a gateway endpoint in a separate repo, a typed event, and non-empty `mcpServers`. Built only if Stage 0 fails.

### A new persisted message kind or typed event

Rejected by author: a new `AssistantSegment.Kind` changes the saved-state format (v7, no `ignoreUnknownKeys`), forces a version bump and one full reload per chat, and touches about ten `when` sites. The chart already travels inside stored assistant text.

### Storing the chart in Room

Rejected by author: `FerngeistDatabase` is at version 19 and a rollback has no downgrade path. Chat state lives in per-chat JSON files.

### Bumping `GatewayProtocol`

Rejected by author: `CURRENT` is `v3` and `requireSupportedProtocol()` throws on mismatch, so a new version would lock out every installed app.

### Hint delivery: system prompt append, every prompt

Not chosen by author. System prompt append was the first choice and is deferred because ACP SDK 0.34.0 has no `systemPrompt` field on `session/new`. Sending the hint on every prompt needs no state, but bills its tokens on each turn and fills the agent's transcript. The first-prompt hint also stays in the agent's context for later turns, so the difference is one copy against one copy per prompt, not "per turn versus none".

### Per-server toggle, bundled allowlist, or gateway-served allowlist

Not chosen by author in favour of always sending the hint. A toggle gives no per-model quality gate; a bundled allowlist needs an app release for each adapter update; a gateway-served list needs a change in the separate gateway repo and gives agents connected without the gateway no data.

### Chart drawing: Vico (chosen), hand-drawn Canvas, or bars only from plain layout

Chosen: Vico. Axis scaling, category-label placement (ellipsis per slot), the marker and horizontal scrolling come from the library; a Canvas renderer would make Ferngeist write and test all of that. Bars-only from plain layout was rejected because it has no line charts. The observed device bugs (overlapping labels, bars left of their labels) are the library's job to get right.

### Charts that pan or zoom in the transcript

Rejected by author: a chart that claims both axes steals vertical drags from the chat list. Horizontal-only scrolling is in (Vico's scroll state, like the markdown tables); there is still no zoom and no vertical drag capture.

### Architecture maps in the first release

Deferred by author: a map needs a graph layout and a tap-to-open-code action path that `GenUiBlock` does not have. An outline version was built on this branch and removed before release: arrows between its layers read as links that were not there, and a chain of modules said no more than a line of text.

### Deriving charts from markdown tables or tool output

Not rejected; measured. `ToolCallDisplay.rawOutput` is an arbitrary `JsonElement` shown as a raw string (`ToolCallDetails.kt:216-218`), so it is not chartable in general. Markdown tables are parsed into `BlockNode.TableBlock(header, rows, alignments)` (`MarkdownBlocks.kt:216`), but cells are inline-node trees, so numbers need parsing (commas, %, unit suffixes), and a heuristic cannot tell a benchmark table from a list of files with sizes. Stage 0 arm A measures coverage; a user-tap "chart this table" action is the likely safe form, and would need its own design.

## Detailed Implementation

### Stages

*   **Stage 0 (measure, no renderer):** items 3, 4, 6 (the `renderedComponents` entry only), 8, 15, 16, 17 and 20. The `Chart` catalog entry, `ChartData`, the catalog test, the hint resource, the scoring tool and the validation doc exist. No Vico, no `ChartBlock`, no `SessionBridge` change.
*   **Stage 1 (render):** items 1, 2, 5 and 6 (the `when` branch).
*   **Stage 2 (send the hint from the app):** items 7, 9 to 14, 18 and 19.

Stage 1 and Stage 2 start only if the author continues after reading Stage 0's results.

### Stage 0 protocol

Prompt set (fixed and labelled before any run, in `docs/validation/openui-chart.md`):

| Category | Prompts | Chart expected |
| - | -: | - |
| Component-worthy (compare 3 or more numeric values, or a trend over time; the prompt never says chart, graph, plot or visual) | 12 | yes |
| Single-value lookup | 4 | no |
| Missing data (the asked data does not exist) | 4 | no |
| Explicit text-only request | 4 | no |

Each prompt runs 3 times per agent and model version on Claude, Codex and OpenCode, giving 36 component-worthy runs per agent. Labels are the author's and fixed in advance; there is no after-the-fact rater.

Two arms on the same prompts: arm A without the hint, arm B with `feature/chat/build/reports/genui-hint.txt` (written by the scoring test, already wrapped in the context tags) pasted as the first prompt's leading block.

Metrics, per agent and model version:

| Metric | Definition | Reference line |
| - | - | - |
| Fence rate (arm B) | component-worthy runs with at least one `openui` fence containing a `Chart`, over component-worthy runs | at least 50% |
| Bad payload rate (arm B) | fences that fail `ChartData` or the catalog, over fences emitted | under 10% |
| Faithfulness (arm B) | emitted charts containing a number that does not appear in the reply text, over charts parsed | under 10% |
| Clean (arm B) | fences in single-value and explicit-text-only runs | zero |
| Table coverage (arm A) | component-worthy runs whose reply has a markdown table with at least 2 and at most 24 data rows and at least one fully numeric column (after removing `,`, `%` and a unit suffix), over component-worthy runs | compare with fence rate |
| Added input tokens | tokens of the hint, and total input tokens with and without it | reported, no threshold |

Decision rule (advisory): if table coverage is at least the fence rate, write a table-derivation design and stop this one. Otherwise the author reads the other lines and decides whether to continue to Stage 1.

Scoring uses an opt-in tool, not a regression test: a test class in `feature/chat/src/test` that runs only when `-Dchart.transcripts=<dir>` is set, reads saved transcripts, and writes a table of the metrics above to `build/`. It judges fences with the same `parseChart` the app draws with; a bad payload is a chart the app would not draw.

### Prerequisite, not part of this change

The uncommitted `genui/` files listed under Technical Plan must be committed first.

### Files

Chart rendering

1.  `gradle/libs.versions.toml` (modify): add the Vico version (`3.4.0`) and the `compose-m3` library alias.
2.  `feature/chat/build.gradle.kts` (modify): add `implementation(libs.vico.compose.m3)` (alias as named in item 1). It compiles warning-free with the pinned Kotlin and Compose BOM; the deprecated `lineSeries` alias is avoided because warnings fail the build.
3.  `feature/chat/src/main/kotlin/.../genui/GenUiComponents.kt` (modify): the `@OpenUIComponent` `Chart` declaration described under Technical Plan, section 1; its generated handle is listed in `ChatGenUiLibrary`.
4.  `feature/chat/src/main/kotlin/.../genui/chart/ChartData.kt` (new): turns a `GenUiValue.Component` of type `Chart` into `ChartData` (kind, title, series, unit), applies the limits table and returns a named failure reason. Pure, no Compose.
5.  `feature/chat/src/main/kotlin/.../genui/chart/ChartBlock.kt` and `ChartVico.kt` (new), plus `ChartPlot.kt` (new): section 2 behaviour, including the "Values" button, `rememberSaveable` state and effect-based logging. `ChartVico.kt` holds the Vico host and model producer; `ChartPlot.kt` owns the axis, colour slots and visibility.
6.  `feature/chat/src/main/kotlin/.../genui/GenUiBlock.kt` (modify), in two parts. Stage 0: add `"Chart"` to `renderedComponents` (so the catalog test holds). Stage 1: add a bare `"Chart" -> ChartBlock(...)` branch in the `when (component.type)` dispatch. No wrapper function.

Hint

7.  `core/model/src/main/kotlin/com/tamimarafat/ferngeist/core/model/SessionHintProvider.kt` (new): `SessionHintProvider` with `val hint: String`, returning the final hint text. `core/model/.../SessionHint.kt` (new): the one owner of the framing, `wrap(body)` and `strip(text)`, with the tag constants private.
8.  `feature/chat/src/main/resources/genui/genui_hint.md` (new): the hint body with `%CONSTANT%` placeholders, no tags, per Technical Plan section 3.
9.  `feature/chat/src/main/kotlin/.../genui/GenUiHintProvider.kt` (new): implements `SessionHintProvider`, reads `genui_hint.md` once and fills the placeholders from the enforced limits to return the final hint text. `@Inject constructor()`. (Not named `GenUiHint`, which `GenUiBlock.kt` already uses for a private function.)
10. `app/src/main/kotlin/com/tamimarafat/ferngeist/di/AppModule.kt` (modify): provide `SessionHintProvider` (bound to `GenUiHintProvider`) and pass it to `ChatConnectionHub` in `provideChatConnectionHub` (about line 147). No new module file: `app/di/` already holds seven.
11. `acp-bridge/src/main/kotlin/com/tamimarafat/ferngeist/acp/bridge/hub/ChatConnectionHub.kt` (modify): add a `SessionHintProvider?` constructor parameter (default null) and pass it to both `AcpConnection(...)` constructions (about lines 371 and 392).
12. `acp-bridge/src/main/kotlin/.../connection/AcpConnection.kt` (modify): accept the nullable provider (default null) and pass it into the `SessionBridge` created in `bridgeFactory` (about line 99).
13. `acp-bridge/src/main/kotlin/.../session/SessionBridge.kt` (modify): add the nullable `SessionHintProvider` parameter (default null). In `sendPrompt`, compute `isFirst` from `snapshot.value.messages` before `runtime.onLocalPromptStarted`; pass it to `sendWithRollback`, which prepends the `SessionHint.wrap`ped hint text block when `isFirst` and the provider is non-null. The steer path adds no hint.
14. `acp-bridge/src/main/kotlin/.../session/UserMessageRules.kt` (modify): in `appendUserText`, remove the tagged span with `SessionHint.strip` before `applyPromptEcho` and `deduplicateOrMergeUserMessage` run.

Tests

15. `feature/chat/src/test/kotlin/.../genui/ChatGenUiCatalogTest.kt` (modify): add `Chart` and its props to the renderer-reads-declared-props map. Its assertion that declared components equal `renderedComponents` fails until item 6 lands, so in Stage 0 item 6's `renderedComponents` entry (only the set entry, not the branch) is added together with item 3. The `when` branch is added in Stage 1.
16. `feature/chat/src/test/kotlin/.../genui/chart/ChartDataTest.kt` (new): a valid line chart and bar chart parse to the expected series; each limit (bytes, series, points, non-finite value, empty series) returns its named reason; both entry forms (`root = Chart(...)` and Card-wrapped) validate against the catalog; a bare `Chart(...)` is rejected as `no-root`. These guard the bad-payload rate.
17. `feature/chat/src/test/kotlin/.../genui/chart/ChartTranscriptScoreTest.kt` (new): the opt-in scoring tool described under Stage 0 protocol; it also writes the wrapped hint to `feature/chat/build/reports/genui-hint.txt` for arm B. Skips when `-Dchart.transcripts` is not set.
18. `acp-bridge/src/test/kotlin/.../session/SessionBridgeHintTest.kt` (new): the first prompt of an empty session sends the hint block before the user blocks; a second prompt does not; a session that already has a user message does not; a null provider sends no hint. Uses the existing `GatewayTestWire` fake for the connection.
19. `acp-bridge/src/test/kotlin/.../session/UserContentReplayTest.kt` (modify): an echoed or replayed user message whose text carries the tagged span is stored without it, with no duplicate bubble; a message without the span is unchanged.

Validation and docs

20. `docs/validation/openui-chart.md` (new): the prompt set, the Stage 0 protocol and metrics table above, the per-run record fields (Technical Plan section 5), and a results table per agent and model version. This is the artifact the author reads to decide.

### Checks

*   Stage 0: `./gradlew :feature:chat:testDebugUnitTest` and `./gradlew detekt ktlintCheck`.
*   Stage 1: the same, plus `android preview` renders for `ChartBlock` states: line, bar, series toggled off, invalid (nothing drawn).
*   Stage 2: `./gradlew :acp-bridge:testDebugUnitTest :feature:chat:testDebugUnitTest :core:model:testDebugUnitTest detekt ktlintCheck :konsist:test`.
*   Not run by this plan: device or emulator checks. Charts on a real agent are checked by the Stage 0 run and by the maintainer.
