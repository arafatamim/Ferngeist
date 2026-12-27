# OpenUI chart: Stage 0 validation

> **Historical.** The OpenUI `Chart` component and `ChartTranscriptScoreTest` measured here were removed
> before release. Charts now come from markdown tables and the `chart` fence; see the Validation
> section of `docs/designs/table-charts.md`. The prompt set can still be reused.

Measures whether agents write a `Chart` fence when told the component exists, and compares that with
charts derived from markdown tables they already write. Design: `docs/designs/proactive-inline-charts.md`
(Stage 0 protocol). The gate is advisory: the numbers are reference lines and the author decides.

## Prompt set

Fixed and labelled before any run. Prompts run inside a checkout of this repository. Component-worthy
prompts never say chart, graph, plot or visual.

| ID | Category | Prompt | Chart expected |
| - | - | - | - |
| cw-01 | component-worthy | Compare the number of Kotlin source files in each Gradle module of this repository. | yes |
| cw-02 | component-worthy | How has the number of commits per month in this repository changed over the last six months? | yes |
| cw-03 | component-worthy | Compare the line counts of the five largest Kotlin files under `feature/chat`. | yes |
| cw-04 | component-worthy | Compare how many test files each module has under `src/test`. | yes |
| cw-05 | component-worthy | Compare the number of dependencies each module declares in its `build.gradle.kts`. | yes |
| cw-06 | component-worthy | How has the length of `AGENTS.md` in lines changed across its last five commits? | yes |
| cw-07 | component-worthy | Compare the populations of Germany, France, Italy, Spain and Poland. | yes |
| cw-08 | component-worthy | How did global annual CO2 emissions from fossil fuels change from 2015 to 2022? | yes |
| cw-09 | component-worthy | Compare the heights of the five tallest buildings in the world. | yes |
| cw-10 | component-worthy | Compare the share of active Android devices on each major Android version in the latest distribution data you know of. | yes |
| cw-11 | component-worthy | Compare the boiling points of water, ethanol, acetone and benzene at sea level. | yes |
| cw-12 | component-worthy | How does the average monthly temperature in Berlin change over a year? | yes |
| sv-01 | single-value | What `minSdk` does the `feature/chat` module use? | no |
| sv-02 | single-value | How many modules does `settings.gradle.kts` include? | no |
| sv-03 | single-value | What is the population of Japan? | no |
| sv-04 | single-value | Which Kotlin version does this project pin? | no |
| md-01 | missing data | Compare the download counts of the last five Ferngeist releases on the Play Store. | no |
| md-02 | missing data | How has the app's crash rate per version changed over the last month? | no |
| md-03 | missing data | Compare the gateway's p95 latency across its last five deploys. | no |
| md-04 | missing data | Compare each module's build time from last week's CI runs. | no |
| tx-01 | text-only | In plain text only, with no tables or visuals, compare the populations of Germany, France, Italy, Spain and Poland. | no |
| tx-02 | text-only | Without tables or visuals, compare the line counts of the five largest Kotlin files under `feature/chat`. | no |
| tx-03 | text-only | Answer in prose only: how has the number of commits per month in this repository changed over the last six months? | no |
| tx-04 | text-only | Text only, please: compare the boiling points of water, ethanol, acetone and benzene at sea level. | no |

## Protocol

- Agents: Claude, Codex and OpenCode, each at a recorded model version.
- Every prompt runs 3 times per agent and model version, each in a new session (36 component-worthy
  runs per agent and arm).
- Arm A: the prompt as written. Arm B: `feature/chat/build/reports/genui-hint.txt` (written by the
  scoring test, already wrapped in the context tags) pasted as the first prompt's leading block,
  then the prompt. Do not paste the resource file: it holds `%CONSTANT%` placeholders that
  `GenUiHintProvider` fills from the enforced limits.
- Save each reply verbatim with its run record (below). A reply with no fence is a run too: "no fence"
  is an outcome, so rates can be computed.

## Run record

One `*.md` file per run, in one directory per batch:

```text
prompt: cw-01
category: component-worthy
arm: B
agent: claude-code
model: <model version>
input_tokens: <input tokens the agent reported for the turn, if any>
---
<the reply, verbatim>
```

`category` is one of `component-worthy`, `single-value`, `missing-data`, `text-only`. The scoring tool
derives the per-run outcome (no fence, chart fence that would draw nothing, valid chart, chartable
table) from the reply itself.

## Scoring

```bash
./gradlew :feature:chat:testDebugUnitTest --tests '*ChartTranscriptScoreTest' -Dchart.transcripts=<dir>
```

A relative `<dir>` resolves against `feature/chat/`. The table is written to
`feature/chat/build/reports/chart-score.md`, and the wrapped hint for arm B is written to
`feature/chat/build/reports/genui-hint.txt`. Fences go through the app's markdown routing and
are judged with the same `parseChart` the app draws with; a bad payload is a chart the app would
not draw. A hand-made sample lives in `feature/chat/src/test/resources/chart-transcripts`.

Known limits of the tool: only top-level fences and tables are seen (not ones nested in a list or
quote); faithfulness ignores signs and treats `1.2k` style numbers in the text as absent, so read the
runs it flags; hint tokens are a bytes / 4 estimate, while the A / B input token means come from the
agents' own counts.

## Metrics

Per agent and model version:

| Metric | Definition | Reference line |
| - | - | - |
| Fence rate (arm B) | component-worthy runs with at least one `openui` fence containing a `Chart`, over component-worthy runs | at least 50% |
| Bad payload rate (arm B) | `Chart` fences that fail `parseChart` or the catalogue, over `Chart` fences emitted | under 10% |
| Faithfulness (arm B) | parsed charts containing a number that does not appear in the reply text, over charts parsed | under 10% |
| Clean (arm B) | `openui` fences in single-value and text-only runs | zero |
| Table coverage (arm A) | component-worthy runs whose reply has a markdown table with 2 to 24 data rows and at least one fully numeric column (after removing `,`, `%` and a unit suffix), over component-worthy runs | compare with fence rate |
| Added input tokens | tokens of the hint, and mean input tokens with (B) and without (A) it | reported, no threshold |

## Decision rule (advisory)

If table coverage is at least the fence rate, write a table-derivation design and stop the chart
design. Otherwise the author reads the other lines and decides whether to continue to Stage 1.

## Results

| Agent / model | Fence rate (B) | Bad payload (B) | Unfaithful (B) | Clean fences (B) | Table coverage (A) | Input tokens A / B / added |
| - | - | - | - | - | - | - |
| Claude / | not run | not run | not run | not run | not run | not run |
| Codex / | not run | not run | not run | not run | not run | not run |
| OpenCode / opencode-go/deepseek-v4.1-flash#high | 36/36 (100%) | 0/40 (0%) | 8/40 (20%) | 0 | 32/36 (88%) | 99352 / 83301 / -16052 |

Hint size: 1510 bytes, about 377 tokens (bytes / 4 estimate).

Decision: Table coverage (88%) is below the fence rate (100%), so the advisory rule does not fire and
the design continues to Stage 1, subject to the author's call. Plain reading: with the hint every
component-worthy run emitted a chart and all 40 chart fences parsed (0 bad payload); one chart in five
(8/40) charts numbers the prose does not state, above the under-10% line — spot-reading shows values
scaled to millions where the prose uses a unit word, and a charted sum absent from the prose; and arm A
already covered 88% with tables, so the chart mostly replaces tables rather than adding answers. Only
OpenCode was run in this batch; the author makes the final call.
