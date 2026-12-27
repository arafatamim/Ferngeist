# Findings list

*   **Status:** Implemented; the maintainer's device check is still open
*   **Date:** 2026-12-27

## Shape

An agent that reviewed code reports the problems in a `findings` fence:

```findings
- [high] Session token is written to the log (server/auth/login.go:88)
  A failed login logs the whole request, including the token.
- [low] Unused parameter in the parser (server/parse.go:27)
```

`readFindings` in `FindingsData` reads one item per problem: a list marker, a severity (`high`,
`medium` or `low`), a title, an optional file with an optional line, and optional indented lines of
detail. Brackets that hold no file stay in the title.

One line it cannot read makes the whole fence a code block. Dropping only that line would hide a
problem the agent reported.

## Look and use

Rows between dividers, each with a checkbox, the severity as a word, and the file's name and line.
Nothing starts ticked. Detail longer than three lines is cut, with "More" to open it, because real
reviews wrote up to 70 words. Tapping the file opens it at its line, resolved the same way as file
chips; it is plain text when it names no file of the project.

The button puts the ticked findings, with their full paths, in the composer's draft through
`MarkdownHost.reply`. It never sends, the same rule as [suggested replies](suggested-replies.md).

Unlike suggested replies, a list works anywhere in a reply and stays usable in older ones. While the
fence is being written, finished items show but cannot be ticked. Ticks are saved with the list they
belong to and are not stored with the message.

## Evidence

The format was tried with `opencode-go/hy4-flash` on real commits of this repository. Two reviews
finished and both wrote a readable fence, seven findings in all, each naming a real file and line.
Four more hit a 15-minute limit without an answer and the rest were stopped. Long lists, other
agents, and whether agents leave the fence out of ordinary answers are therefore still open.
