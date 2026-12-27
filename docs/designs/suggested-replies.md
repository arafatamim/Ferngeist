# Suggested replies

*   **Status:** Implemented alongside proactive inline charts.
*   **Date:** 2026-12-05

## Shape

An agent ends a reply with an `openui` fence holding one `SuggestedReplies`:

```openui
root = SuggestedReplies(["Show the diff", "Run the tests"])
```

It may also sit inside a `Card`. The catalogue is `ChatGenUiLibrary`, which lists the
components declared in `GenUiComponents.kt`; `options` is the only prop. It arrives
as a raw `List<OpenUIValue>` because the generated decoder would silently drop malformed items,
so `parseReplies` in `ReplyData` sees every item and refuses the component; a valid sibling in
the same `Card` still draws.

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
`ReplyChips` itself stays placement-blind. A `SuggestedReplies` nested in a `Card` inherits the
fence's placement: a final `Card` draws its chips, a non-final one draws nothing.

## Limits

`ReplyData` owns them: at most 4 options and at most 60 characters each after trimming. Blank
options and duplicates (case-sensitive after trimming) drop; raw entries count against the cap
before they drop. A non-string entry, an empty result, or any over-limit input draws nothing —
the reply's text still stands. A refusal logs under `FerngeistReplies`: `replies_ok`, or
`replies_invalid: <reason>` such as `replies_invalid: malformed`.

## Look

Tonal full-round pills: `SuggestionChip` with a `secondaryContainer` fill and an
`onSecondaryContainer` label, `CircleShape`, no outline. The stream is read constantly, so the
chips take the only accent in it — a fill marks them as the one thing you can press, where a thin
outline read as ambient (or disabled) text. No icon, no entrance animation, no tertiary colour.

The chip body is the component's own 32dp; `Surface` supplies the 48dp touch target, so no
`heightIn` is forced on the visual. Options wrap to new rows 8dp apart horizontally; vertically the
touch-target padding is the gap, so rows add none. A label ellipsizes at two lines.

## Tapping fills, it does not send

Decided by the maintainer. A tap appends the option to the chat composer's draft (a blank line
between an existing draft and the reply, none when the draft is empty), expands the composer and
focuses it. The user edits and sends with the normal send button, so the existing send guards,
confirmation and offline queue are unchanged. The chip callback is `LocalReplyDraft`, which
`GenUiBlock` fills from `MarkdownHost.reply` only for the fence that ends a finished reply;
`appendReplyDraft` is the pure join.

No `@ToAssistant` action, no new ACP intent, no direct `ChatIntent.SendMessage`.

## Outside the transcript

A file preview and a tool call's details are not replies. There, and anywhere else outside the
transcript's prose, an `openui` or `chart` fence stays a code block: no chips, chart or map
(`MarkdownHost.fences` is null).

## No persistence

Nothing records a tap. Chips re-render from the fence text after a reload; a tap already changed
only the composer draft, which the user owns.

## Hint

`genui_hint.md` describes the `chart` fence, the map and suggested replies, and is renamed from `chart_hint.md`; its limits
are `%CONSTANT%` placeholders that `GenUiHintProvider` fills from the enforced limits, so the
hint cannot drift, and `GenUiHintProvider().hint` is the final text. `GenUiHintLimitsTest` is
gone. The replies part sells the component: default to it for substantive replies that end at a
fork or obvious next step, skip it for one-line answers and text-only requests, and never use it
in place of a question the agent needs answered. It states the placement rule (one fence, the
very last thing, nothing after it), the limits (at most 4 options under 60 characters), that a
tap fills the composer without sending, and ends with one example fence as the last block.
Nothing else reads the resource file directly.
