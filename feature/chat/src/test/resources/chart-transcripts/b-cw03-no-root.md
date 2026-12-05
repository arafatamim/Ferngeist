prompt: cw-03
category: component-worthy
arm: B
agent: sample-agent
model: sample-model-1
input_tokens: 1688
---
Memory use per service: api 410 MB, worker 290 MB, web 130 MB.

```openui
memory = Chart("bar", "Memory", [{name: "MB", points: [{label: "api", value: 410}, {label: "worker", value: 290}, {label: "web", value: 130}]}], "MB")
```
