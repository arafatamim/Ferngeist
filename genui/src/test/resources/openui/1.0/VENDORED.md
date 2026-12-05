# Vendored OpenUI conformance fixtures

Copied from [`thesysdev/openui`](https://github.com/thesysdev/openui) at commit
`9823ec05d4b29bc78d101676dc16b44fe17f1830` (2026-10-19), path `spec/fixtures/1.0/`.

MIT licensed — see `LICENSE`, copied unmodified from the same commit.

Only the areas this module claims to pass are vendored: `grammar`, `entry`, `streaming`
(18 of the spec's 58 cases), plus the `library.json` they validate against. The remaining
areas (`evaluation`, `state`, `actions`, `editing`, `errors`) are added when the client
claims them, from a re-pinned commit, so a bump is a deliberate edit to this file.
