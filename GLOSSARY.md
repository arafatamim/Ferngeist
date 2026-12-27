# Ferngeist

## Language

**Chart**:
The numbers of a markdown table drawn as bars inside it, or as bars or lines below it. `readChart` decides whether a table has one and of which kind; the table itself always stays. Only the chat transcript draws it.

**Chart fence**:
A `chart` fenced block holding one markdown table, with an optional kind (`line` or `bar`) and quoted title after the word `chart`. It draws as that table with its **Chart**; with any other body it is a code block.

**Suggested replies**:
A `replies` fenced block with one option per line, drawn as chips when it ends a finished reply. A tap fills the composer draft instead of sending, and its limits are owned by `ReplyData`. A refusal logs `replies_invalid: <reason>` under `FerngeistReplies`.

**Session hint**:
The body text supplied by `SessionHintProvider`; `SessionHint.wrap` and `SessionHint.strip` own the tags that frame it, it is sent once, with the first prompt that is not a slash command, and it is stripped from echoed user text and refused as a chat title.
