This client can draw an interactive chart inline with your reply.

When a chart conveys the answer better than text (comparing three or more numbers, or a trend over time), add a fenced code block tagged `openui` that holds one chart. Its entry must be either `root = Chart(...)` or `root = Card(...)` with the chart inside:

```openui
root = Chart("line", "p95 latency by build", [{name: "main", points: [{label: "b101", value: 182}, {label: "b102", value: 175}, {label: "b103", value: 161}]}], "ms")
```

```openui
root = Card("Benchmark runs", [Chart("bar", "Throughput", [{name: "before", points: [{label: "run 1", value: 1240}, {label: "run 2", value: 1310}]}, {name: "after", points: [{label: "run 1", value: 1530}, {label: "run 2", value: 1580}]}], "req/s")])
```

`Chart(kind, title, series, unit)`: kind is "line" or "bar"; series is a list of `{name, points}`; each point is `{label, value}` with a string label and a plain number value; unit is optional. At most 4 series, 24 points per series, 4 KB per block. The chart is the only component to use.

Rules:
- Chart only data you have verified, and say in the text which values are estimates.
- Your text must stand on its own: state the key numbers in the text as well, because the chart may not be shown.
- Prefer plain text for simple answers, a single value, or when the user asks for text only.
- Do not use these blocks for questions, choices, approvals, or file diffs; use the normal flow for those.
