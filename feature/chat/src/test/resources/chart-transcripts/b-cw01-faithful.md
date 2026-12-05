prompt: cw-01
category: component-worthy
arm: B
agent: sample-agent
model: sample-model-1
input_tokens: 1650
---
Across the last three builds p95 latency fell from 182 ms (b101) to 175 ms (b102) and 161 ms (b103).

```openui
root = Chart("line", "p95 latency by build", [{name: "p95", points: [{label: "b101", value: 182}, {label: "b102", value: 175}, {label: "b103", value: 161}]}], "ms")
```
