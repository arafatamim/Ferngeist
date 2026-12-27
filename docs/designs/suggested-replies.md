# Suggested replies

*   **Status:** Implemented alongside proactive inline charts.
*   **Date:** 2026-12-05

## Shape

An agent ends a reply with a `replies` fence, one option per line:

```replies
- Show the diff
- Run the tests
```

`parseReplies` in `ReplyData` trims each line and drops its list marker (`-`, `*`, `+`, `1.` or `1)`),
which is optional. Everything else on the line is the option's literal text.

The first version used an OpenUI component, `root = SuggestedReplies([...])`. Once charts moved to
markdown tables it was the library's last user, so the fence replaced it before release: a list
of short texts does not need a component language, a build plugin and a runtime.

Chips draw only when this fence is the last block of the turn's final message: the message's last
display block, in the closing reply of the turn. A fence followed by more text, another segment
(tool call, thought), or another reply draws nothing — the surrounding text still stands, the same
as any invalid fence. While the message is still growing, nothing draws either: the chips appear
when the turn ends, so they never flicker in and vanish under the next block.

The rule is decided where the whole order is known. `TurnReplies` marks the closing reply (it is
the one handed the turn's segments), `AssistantMessageContent` combines that with the message's
last display block, and `fencePlacement` adds the last block of that run and whether the message
still grows. The result is one `FencePlacement` on `MarkdownHost.fences`; Markdown rendering
carries it unread to the fence, which gets the reply callback only if it is that block.
`ReplyChips` itself stays placement-blind.

## Limits

`ReplyData` owns them: at most 4 options and at most 60 characters each after trimming. Blank
options and duplicates (case-sensitive after trimming) drop before the cap is applied. An empty result or
any over-limit input draws nothing — the reply's text still stands. A refusal logs under `FerngeistReplies`: `replies_ok`, or
`replies_invalid: <reason>` such as `replies_invalid: too_many_options`.

## Look

Outlined bubbles in the user bubble's own shape (`userBubbleShape`), one per line and aligned to the
end, because the options are the user's next words. A `primary` outline and label with no fill keep
them apart from prompts that were sent. Each has a hooked reply arrow (`ic_suggested_reply`)
before its label.

The body is 40dp tall and bubbles sit 8dp apart; the touch target extends into the gap to reach
48dp. A label ellipsizes at two lines. Corners tighten while a bubble is pressed
(`rememberPressShape`). No entrance animation.

## Tapping fills, it does not send

Decided by the maintainer. A tap appends the option to the chat composer's draft (a blank line
between an existing draft and the reply, none when the draft is empty), expands the composer and
focuses it. The user edits and sends with the normal send button, so the existing send guards,
confirmation and offline queue are unchanged. The chip callback is
`MarkdownHost.reply`, which `MarkdownBlocks` passes only to the fence that ends a finished reply;
`appendReplyDraft` is the pure join.

No new ACP intent, no direct `ChatIntent.SendMessage`.

## Outside the transcript

A file preview and a tool call's details are not replies. There, and anywhere else outside the
transcript's prose, a `replies` or `chart` fence stays a code block: no chips or chart
(`MarkdownHost.fences` is null).

## No persistence

Nothing records a tap. Chips re-render from the fence text after a reload; a tap already changed
only the composer draft, which the user owns.

## Hint

`genui_hint.md` describes the `chart` fence and suggested replies, and is renamed from `chart_hint.md`; its limits
are `%CONSTANT%` placeholders that `GenUiHintProvider` fills from the enforced limits, so the
hint cannot drift, and `GenUiHintProvider().hint` is the final text. `GenUiHintLimitsTest` is
gone. The replies part sells the fence: default to it for substantive replies that end at a
fork or obvious next step, skip it for one-line answers and text-only requests, and never use it
in place of a question the agent needs answered. It states the placement rule (one fence, the
very last thing, nothing after it), the limits (at most 4 options under 60 characters), that a
tap fills the composer without sending, and ends with one example fence as the last block.
Nothing else reads the resource file directly.
