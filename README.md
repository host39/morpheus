# Morpheus

Sleep tracking with the phone you already have. Morpheus records movement and light through the night, estimates when and how you slept, and shows how it got there. It works offline and without Google Play services.

Morpheus is in development and has no release yet. The [idea](docs/product/idea.md) and [requirements](docs/product/requirements.md) say what it will do, and [#20](https://github.com/host39/morpheus/issues/20) has the build order.

## Layout

| Path | What it is |
| --- | --- |
| [`packages/domain`](packages/domain) | Every sleep rule, in plain Rust: epochs, stages, totals, regularity and score ([how they work](docs/sleep-rules.md)) |
| [`packages/bindings`](packages/bindings) | Kotlin bindings of those rules |
| [`packages/replay`](packages/replay) | Command line tool that replays a recorded night and compares it with a reference |
| [`docs`](docs) | Product documents, rules and [decisions](docs/adr/001-stack.md) |

## Development

You need stable Rust. `make check` formats, lints and tests everything, and `make help` lists the other targets.
