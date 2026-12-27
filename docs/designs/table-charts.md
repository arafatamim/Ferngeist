# Charts from tables

*   **Author:** Tamim Arafat
*   **Status:** Implemented; the maintainer's device check is still open
*   **Date:** 2026-12-27
*   **Replaces:** the `Chart` component in `proactive-inline-charts.md`. The session hint and suggested replies stay as designed.

--------------------------------------------------------------------------------

## Overview

Agents already answer number questions with markdown tables. Ferngeist reads those tables and draws the numbers of the ones it can chart: as bars inside the table, or as a chart below it. There are two ways in, with one table reader and one renderer:

| Agent writes | Reader sees |
| - | - |
| A plain markdown table | The table, with bars or a chart when the reader is confident |
| A `chart` fence around a table | The same, with the kind and title the agent chose |

Both draw natively in Compose, in the chat transcript only. The OpenUI `Chart` component, its parser and its hint section are removed. OpenUI stays for what markdown cannot express, such as suggested replies.

## Why change

| | OpenUI `Chart` | Chart from a table |
| - | - | - |
| Numbers | Written a second time, in the fence. 8 of 40 test charts held a number the reply text did not | The table's own cells |
| Old chats, and agents that never saw the hint | No chart | Works |
| When it cannot draw | Nothing | The table |
| Permanent format | Nested objects, bound by position | Markdown, plus one short fence line |

In the Stage 0 run (`docs/validation/openui-chart.md`), 32 of 36 suitable prompts already produced a table with a numeric column when no hint was sent. That was one model, and the measure was loose.

### What real tables look like

On 2026-12-27 we scanned the assistant messages in this project's local omp sessions: 268 unique tables.

*   About 24 have at least 3 rows and a numeric column worth plotting. Another 5 matched only because of a `#` row-number column.
*   Nearly all of the 24 are counts per rule, module or group, which are bars. Most have one numeric column.
*   Numeric cells are often bold or in backticks, and use thousands separators (`57,057`).
*   Cells such as `77 of 87`, `3–10k`, `2 (google-gemini-cli, …)` and `a → b` are common, and are not single numbers.

These sessions come from one user, and omp itself asks the model to put numbers in tables, so they show the shape of tables better than how often they appear. They still settle two things: most tables must not get a chart, and a small reader covers most of those that should.

## Decisions

1.  The table always stays, with no switch and no setting. Where the chart goes depends on what it shows:

    | Chart | Place |
    | - | - |
    | Bars for one number column | Inside the table, beside each number |
    | Bars for several number columns | Below the table |
    | A line | Below the table |

    Bars inside the table add no height. They are not used for several columns, because comparing two columns should not need scrolling. A chart below takes about as much height as its table, so its rules are stricter.
2.  A `chart` fence draws the same way. It lets the agent choose the kind and title, and chart a longer table than the app would on its own.
3.  The reader refuses when unsure. One unreadable cell drops its column. No model call and no guessing at meaning.
4.  Two kinds: `line` and `bar`. Bars are horizontal, so file, test and rule names fit.
5.  The table above the chart is the list of exact values, so the Values button and its sheet are removed.
6.  Nothing passes through OpenUI. It ships no components, so it would only parse text we generated from rows we already hold.
7.  The OpenUI `Chart` is deleted without a shim. It exists only on `feature/openui-genui` and was never released.

## Not in this version

*   Before/after charts from `a → b` cells or paired columns. This is the likely next addition.
*   Target lines, stacked bars, and any other chart kind.
*   Unit conversion, such as plotting `950 ms` beside `1.2 s`.
*   Sorting, zooming, or exporting a chart as an image.
*   Charts in file previews, tool call details or thoughts.
*   Architecture maps. Whether they ship is a separate decision.

## Reading a table

`readChart` is a pure function from a `BlockNode.TableBlock` to a `ChartData`, or null for "leave it as a table".

### Cells

A cell is read from its rendered text, so bold, code and links do not matter. It is one of:

| Result | Accepted | Examples |
| - | - | - |
| Number | Optional `~` or `≈`, sign, currency symbol, digits with valid thousands groups, decimal point, attached `k`, `K` or `M`, then one short unit | `57,057`, `~340 ms`, `1.2k`, `-4%`, `$12.50` |
| Missing | Empty, `-`, `–`, `—`, `n/a` | |
| Unreadable | Everything else | `12/12`, `3–10k`, `3.4 → 2.1`, `3m 20s`, `<5`, `1,5` |

`B` is read as a unit (bytes), never as a billion. `1,5` is refused because it could be a decimal comma. Units are case-sensitive.

### Columns

*   **Index columns** are never plotted: headers `#`, `No`, `ID`, `Line`, `PR`, `Issue` or `Port`, or an unlabelled column counting up by one.
*   **Labels** come from the first column that is neither an index nor numeric. If there is none, the first non-index column supplies them, so `Users | p95` plots p95 by users.
*   **Measures** are the remaining columns where every cell is a number or missing, at least 3 are numbers, and all share one unit. A unit may instead sit in the header, as in `main (ms)`; it is then removed from the name. Only known units and rates such as `req/s` are recognised, so `Size (before)` keeps its name. A header unit that disagrees with the cells drops the column.

### Rows

*   Rows labelled `Total`, `Sum`, `Average`, `Avg`, `Mean` or `Overall` are left out of the chart. The match is English only. The table still shows them.
*   Bars inside the table need at least 3 numbers and have no row limit, because they add no height.
*   A chart below the table needs 4 to 12 rows as bars, or 4 to 60 as a line. In a fence it may have 3 to 30 rows as bars.
*   A measure whose values are all equal is not plotted from a plain table, because the chart would show nothing. Neither is one holding only whole numbers below 10 with no unit: those are quicker to read in the table.
*   Two rows with the same label mean no chart, because the reader cannot tell what separates them.

### Kind

Without a fence, the chart is a **line** when there are at least 4 rows and the labels are evenly spaced steps in ascending order:

*   numbers or ISO dates with a constant step (calendar months count as constant)
*   month or weekday names in order
*   a sequence word with a number rising by a constant step, such as `b101`, `b102` or `Week 3`, `Week 4`. The words are listed, because `Group 1`, `Group 2` tells members apart without ordering them
*   dotted versions in ascending order

Everything else is **bars**. Input sizes of 1k, 10k and 1M are therefore bars: a line would space them evenly and misstate how the values scale.

A fence's kind wins, with one exception: `line` over unevenly spaced numbers or dates draws bars, for the same reason.

Columns with negative values can be drawn as a line but not as bars.

### Several measures

*   Up to 4 measures share one chart when they have the same unit and the largest value of each is within 10 times of the others. Chips switch each one on or off, and the last one stays on.
*   Otherwise the same chips pick one measure at a time, starting with the first.

All limits here are provisional and change only with evidence from the validation batch.

## The `chart` fence

````text
```chart line "p95 latency by build"
| Build | main (ms) | branch (ms) |
| - | - | - |
| b101 | 182 | 171 |
| b102 | 175 | 160 |
| b103 | 161 | 149 |
```
````

*   The info string is `chart`, then an optional `line` or `bar`, then an optional title in double quotes. An unknown kind is ignored and the reader picks one.
*   The body is parsed with the transcript's own markdown dialect.
*   If the body is exactly one table, the table is drawn under the title, with its bars or chart when it can be charted. Otherwise it stays a code block, which also covers other tools' `chart` fences.
*   While the fence is still streaming, its table grows as a normal table, and nothing is drawn before the table's first two lines have arrived. The chart appears when the fence closes. If the turn ends without closing it, the rows that arrived are used.
*   Outside the transcript it is a code block, the same as `openui` fences.

## Placement

### Bars inside the table

*   Each bar follows its number, and the longest fills the rest of the column. Numbers and their header line up on the right, against the bars.
*   To make room, columns may shrink to 70% of the usual minimum, so long names wrap sooner. A table that still does not fit scrolls sideways, as it does without bars. This matters because most of the sampled one-number tables also have a wide text column.
*   The bars are decoration to a screen reader; the number beside each one is the content.

### Chart below the table

*   The chart sits directly below its table, in the same block, so the two read as one item.
*   A line or bars with one measure name it. A fence's title goes above the table, so it is in the same place whether the bars are inside the table or below it.
*   The chosen measures survive scrolling away. They are saved with the table's header and label text, so they are never restored onto a different table.

### Both

*   They appear once the table is complete, not while rows are arriving, so names may wrap again at that moment. `FencePlacement.isComplete` decides this from where the last, still-open block starts.
*   A table that cannot be charted looks exactly as it does today.

## Drawing

*   A measure keeps its colour while others are switched on and off. The fourth is grey, not the theme's error colour, which would read as a failure.
*   **Lines** use Vico as today: fixed height, tap for a marker, horizontal scroll when labels need it, no zoom.
*   **Bars below the table** are plain Compose rows: the label above its bars, each followed by the cell's text as written. Vico's columns are vertical, which is what makes long names scroll sideways today. Rows wrap long labels and never scroll horizontally.
*   Bars start at zero. A missing value shows a dash and no bar. A line may start late or end early, but a measure with a gap in the middle is not drawn as a line, which would invent a value.
*   For screen readers, each bar row reads as its label and values. A line chart has a description, and the table above it is its full text form.

## The hint

The chart section of `genui_hint.md` is this, and the rules that mention charts are adjusted to match. It ships as it was tested (see Validation):

> This client can show a markdown table as a chart. When the user asks for a chart, or the shape of the numbers is the point, put the table in a `chart` fence instead of writing it as a plain table; the client shows both, so do not repeat it. After `chart`, write `line` or `bar` and a title in double quotes. Use a short label in the first column, plain numbers in the others, and put the unit in the header.

One example follows it. The hint no longer needs the chart limits. A plain table needs no hint at all.

## Code changes

New package `feature/chat/.../chart/`, moved out of `genui/` because it no longer depends on OpenUI:

| File | Job |
| - | - |
| `Cell.kt` | Reads one cell |
| `LabelSpacing.kt` | Decides whether labels are even steps |
| `TableChart.kt` | `readChart`: columns, rows, kind, grouping, the `ChartData` it returns, and `tableBars` for bars inside the table |
| `ChartFence.kt` (new) | Recognises the fence, reads its info string and body |
| `ChartBlock.kt` | The chart under a table: chips and saved measures |
| `ChartBars.kt` | Horizontal bars below a table |
| `ChartLines.kt` | Lines, drawn with Vico |

*   `markdown/TableLayout.kt`: makes room for the bars and places them.
*   `markdown/MarkdownBlocks.kt`: the `TableBlock` and `FencedCodeBlock` branches call into `chart/` when `host.fences` is set.
*   `genui/GenUiFences.kt`: `FencePlacement` gains the open block's position; `revealCost` treats a `chart` fence like an `openui` one.
*   **Deleted:** the OpenUI `Chart` declaration and its catalogue entry, `parseChart` and its failure reasons, `ChartPlot`'s label matching (labels are now shared), the Values sheet, and strings nothing uses any more, in every locale.
*   `GLOSSARY.md`: redefine **Chart**, and add **Chart fence**.

No change to ACP, the gateway, the database or the saved chat format.

## Tests

*   **Cells:** each row of the cell table, including the refused forms.
*   **Tables:** fixtures based on real tables from the survey, rewritten to hold no private content. They cover a row-number column, a total row, mixed units, very different scales, duplicate labels, equal values, the row limits, and prose tables that must stay tables.
*   **Kind:** constant and uneven steps, and a fence asking for a line over uneven numbers.
*   **Fence:** info string variants, a body that is not a table, an unclosed fence, and use outside the transcript.
*   **State:** chosen measures are not restored onto a different table. This adapts `ChartLegendStateTest`.
*   Previews for bars, grouped bars, a line, long labels and missing values.

`ChartDataTest` and most of `ChartPlotTest` go with the code they cover.

## Validation

`docs/validation/openui-chart.md` measured the old fence, so its fence, payload and faithfulness numbers no longer apply. `TableChartReportTest` runs saved replies through `readChart` and lists every table with the decision made; it replaces `ChartTranscriptScoreTest`, which is deleted with the old `Chart`. The author then marks each one.

| Measure | Target |
| - | - |
| Values read incorrectly | 0 |
| Charts drawn from plain tables that the author finds useful | At least 90% |
| Useful tables that were refused | Reported, with the reason |
| `chart` fence used when the prompt asks for a chart | At least 80% |
| `chart` fence used on single-value and text-only prompts | 0 |

### Fence results

On 2026-12-27, 45 sessions of OpenCode with `opencode-go/hy4-flash`, five prompts per row run three times each, in a checkout from before any chart work:

| Case | Runs | Used the fence |
| - | - | - |
| Asked for a chart, with the hint | 15 | 15, all valid, all accepted by `readChart`, with correct numbers |
| Ordinary and text-only questions, with the hint | 15 | 0 |
| Asked for a chart, no hint | 15 | 0. 10 saved an image file, 8 drew text bars, 11 wrote a table |

Both targets are met for this one model. Claude and Codex have not been run.

### Method

Run the first three on existing local transcripts, which costs no model calls, then on a small new batch from Claude, Codex and OpenCode without the hint. The last two need a batch with the hint. Keep transcripts outside `/tmp`; the earlier batch was lost there.

## Order of work

1.  The cell and table readers, their tests and the scoring tool. Run them on existing transcripts and **stop here if the charts it would draw are not useful**.
2.  Bars inside the table.
3.  The chart below the table.
4.  The `chart` fence and the new hint text.
5.  Delete the OpenUI `Chart`, then update the glossary and validation doc.
6.  Run the agent batch, then the maintainer's device check.

Steps 1 to 5 land before the branch is released, so the old fence never ships.

## Risks

*   **A readable table can still make a pointless chart,** and the reader cannot hide it. Tables of counts beside verdicts are common in our sample. The 90% measure decides whether the rules need tightening.
*   **Some replies get longer.** A chart below its table roughly doubles the height. The 12-row limit bounds this, and bars inside the table avoid it.
*   **Charts may appear rarely.** Under a tenth of the sampled tables qualify. That is fine for a feature with no per-session cost, but it is a reason to keep the reader small.
*   **The fence name is permanent once released.** Its format is kept to a kind and a title for that reason.

## Open questions

1.  Are 12 bar rows with 4 measures readable on a phone, or should grouped bars have a lower limit? Decide from the previews.
