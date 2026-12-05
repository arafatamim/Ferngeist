prompt: cw-02
category: component-worthy
arm: B
agent: sample-agent
model: sample-model-1
input_tokens: 1702
---
Throughput rose after the change: run 1 went from 1,240 to 1,530 req/s.

```openui
root = Card("Benchmark runs", [Chart("bar", "Throughput", [{name: "before", points: [{label: "run 1", value: 1240}]}, {name: "after", points: [{label: "run 1", value: 1530}, {label: "run 2", value: 1580}]}], "req/s")])
```
