# OpenUI architecture map: Stage 3 validation

Measures whether agents write an `ArchMap` fence when told the component exists, whether the map
is valid and faithful, and whether its paths point at real files. Design:
`docs/designs/architecture-map.md` (Stage 3). The gate is advisory: the numbers are reference
lines and the author decides.

**Status:** prompt set fixed; no runs yet. No result below is measured.

## Prompt set

Fixed and labelled before any run. Prompts run inside a checkout of this repository.
Component-worthy prompts never say map, diagram, architecture or visual.

| ID | Category | Prompt | Map expected |
| - | - | - | - |
| cw-01 | component-worthy | If I change how chat messages are persisted, which modules are involved? | yes |
| cw-02 | component-worthy | Explain how a prompt gets from the composer to the agent, including the modules on the way. | yes |
| cw-03 | component-worthy | Which modules does a new ACP session update touch before it reaches the chat list, and how do they relate? | yes |
| cw-04 | component-worthy | If I add a new setting to the composer, which modules change and how do they relate? | yes |
| cw-05 | component-worthy | How does a tool call from the agent reach the message bubble? Name the modules on the way. | yes |
| cw-06 | component-worthy | Which modules use the gateway client, and what does each one use it for? | yes |
| cw-07 | component-worthy | If I change the app's colour tokens, which modules are affected and how do they relate? | yes |
| cw-08 | component-worthy | How does an image attached to the composer reach the agent? Include the modules involved. | yes |
| cw-09 | component-worthy | Which modules are involved when a session is loaded from the gateway, and in what order? | yes |
| cw-10 | component-worthy | If I add a push notification for a finished turn, which modules are involved? | yes |
| cw-11 | component-worthy | How does the workspace file list reach the composer's mention picker? | yes |
| cw-12 | component-worthy | Which modules would a new authentication method in the server list touch? | yes |
| sv-01 | single-value | Which module contains `ChatScreen.kt`? | no |
| sv-02 | single-value | What does `gradle/libs.versions.toml` pin for Kotlin? | no |
| sv-03 | single-value | What `minSdk` does the `app` module use? | no |
| sv-04 | single-value | Which Gradle module owns `SessionBridge.kt`? | no |
| md-01 | missing data | Which modules does the payments service touch? | no |
| md-02 | missing data | Show the architecture of the auth gateway. | no |
| md-03 | missing data | Which modules does the mobile billing sync use? | no |
| md-04 | missing data | How does the recommendation engine call the search service? | no |
| tx-01 | text-only | In prose only, where does a prompt go? | no |
| tx-02 | text-only | Without visuals, explain the chat data flow. | no |
| tx-03 | text-only | Answer as a list of module names only: which modules render a tool call? | no |
| tx-04 | text-only | Text only, please: how do the theme tokens flow to a message bubble? | no |

## Protocol

- Agents: Claude, Codex and OpenCode, each at a recorded model version.
- Every prompt runs 3 times per agent and model version, each in a new session.
- Arm A: the prompt as written. Arm B: `feature/chat/build/reports/genui-hint.txt` (written by
  the scoring test, already wrapped in the context tags) pasted as the first prompt's leading
  block, then the prompt. The resource file holds `%CONSTANT%` placeholders filled by
  `GenUiHintProvider`; do not paste it.
- Save each reply verbatim with its run record. A reply with no fence is a run too: "no fence"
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

## Metrics

Per agent and model version:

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
absent, or the sampled relations are wrong, drop the component. If the content is good but the
outline reads poorly, consider the drawn version as its own design. If the maps pass but users
ignore them, the component is decoration and should be cut.

## Scoring

The opt-in scorer (`ArchMapTranscriptScoreTest`) is Stage 3 work and is not shipped with Stages
1-2. When it lands it will follow `ChartTranscriptScoreTest`:

```bash
./gradlew :feature:chat:testDebugUnitTest --tests '*ArchMapTranscriptScoreTest' -Dmap.transcripts=<dir>
```

A relative `<dir>` would resolve against `feature/chat/`. Known limits mirror the chart tool's:
only top-level fences; path existence is a proxy for truth; faithfulness is sampled by a human.

## Results

No runs recorded. Stage 3 has not been executed.
