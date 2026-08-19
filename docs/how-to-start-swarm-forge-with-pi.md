# How to Start SwarmForge Now (updated Zellij 0.44.1, `pi` as the agent harness)

Start-to-finish guide for launching the `two-pack` swarm on this machine, with
**zellij 0.44.1** and **pi 0.84.2** as the harness that runs each role.

Verified against the current checkout (`two-pack` @ `e6434e8`).

## TL;DR

```sh
cd /home/castongj/src/swarm-forge

# 1. (already done in this checkout) roles point at pi — see Step 2
# 2. Kill any stale swarm sessions (0.44.1 syntax, singular!)
for s in (zellij list-sessions --short | string match -r '^swarmforge-.*')
  zellij kill-session $s
end

# 3. Start (kitty windows; plain `./swarm` would auto-pick konsole)
SWARMFORGE_TERMINAL=kitty ./swarm

# 4. Stop (later): close the Coder window, or: ./close-swarm .
```

## Machine state (checked today)

| Tool | Version / state | Notes |
|---|---|---|
| zellij | 0.44.1 (`~/.cargo/bin/zellij`) | "Updated" zellij; see compatibility table below |
| pi | 0.84.2 (`~/.local/bin/pi`) | harness for all roles |
| pi auth | `qwen-vllm` / `qwen3.8-27b` → **ready** | defaults from `~/.pi/agent/settings.json` |
| babashka | 1.13.219 | test task syntax is now `bb run test` (not `-m:tasks`) |
| fish, git | installed | required by the launcher and cleanup scripts |
| Terminal | **kitty** (chosen here via `SWARMFORGE_TERMINAL=kitty`) | auto-detection would pick `konsole` (installed, no `osascript`); detection order is konsole > kitty > none |

## Step 1 — Verify prerequisites

```sh
zellij --version    # 0.44.1
pi --version        # 0.84.2
bb --version        # babashka v1.13.219
command -v fish git

# pi must be authenticated for the provider it will use:
pi auth check --provider qwen-vllm --model qwen3.8-27b
# -> "ready"

# helper suite must be green before you start:
bb run test
# -> Ran 39 tests containing 156 assertions. 0 failures, 0 errors.
```

## Step 2 — Configure the roles for pi

The `two-pack` branch upstream ships with `codex`. This checkout now uses
`pi` for both roles (`swarmforge/swarmforge.conf`):

```sh
# Format: window <role> <agent> <worktree> [task|batch] [extra-cli-args...]
window coder pi master --approve
window cleaner pi cleaner batch --approve
```

Notes on the pi-specific bits:

- **There is no `--yolo`/permission-mode flag for pi.** pi runs with your
  local user's permissions by design (see pi's `docs/security.md`). Do not
  copy codex/claude permission flags into the config; extra fields are passed
  verbatim to the `pi` CLI, so anything you add must be a real pi flag.
- Want a different model per role? Any trailing fields go to the CLI, e.g.
  `window coder pi master --provider anthropic --model claude-sonnet-4-5 --approve`.
  Without `--provider`/`--model`, pi uses `~/.pi/agent/settings.json`
  (`defaultProvider: qwen-vllm`, `defaultModel: qwen3.8-27b` on this box).
- Optional but tidy: `swarmforge/constitution/articles/project.prompt` says
  "two Codex-backed agents" — this checkout already updates that line to
  "two pi-backed agents" so the agents' project description matches reality.

### What `--approve` does (and why the swarm wants it)

On interactive startup, pi asks whether to **trust a project folder** when
the folder contains project-local resources and there is no saved decision
for that folder (or a parent) in `~/.pi/agent/trust.json`. The resources that
make pi ask are:

- `.pi/settings.json` and `.pi` resources (extensions, skills, prompt
  templates, themes, system-prompt files)
- missing project packages declared in project settings
- project-local extensions

A bare empty `.pi` directory does not trigger the prompt, and context files
(`AGENTS.md`, `CLAUDE.md`) are loaded regardless of the trust decision. This
SwarmForge repo itself has none of those resources, so no prompt appears
here — but SwarmForge is normally dropped into *target* projects, which may,
and a swarm pane you are not sitting in cannot answer a prompt.

The flags:

- `--approve` (`-a`): trust the project's local files **for this one run** —
  no prompt, project resources load. This is what each role line carries
  above, so every pane starts working immediately.
- `--no-approve` (`-na`): the opposite — ignore project-local resources for
  this run.
- With neither flag, an interactive run falls back to the global
  `defaultProjectTrust` setting (`"ask"` by default in
  `~/.pi/agent/settings.json`), i.e. it shows the prompt.

Two alternatives to the per-run flag, if you prefer:

1. **Save a decision once per project**: run pi in the project and use
   `/trust` (it writes `~/.pi/agent/trust.json`). The saved decision also
   covers subdirectories, so the role worktrees under `.worktrees/` inherit
   it; then you can drop `--approve` from the config lines.
2. **Set the global default**: `"defaultProjectTrust": "always"` (or
   `"never"`) in `~/.pi/agent/settings.json`, or via `/settings`.

Keep in mind (pi `docs/security.md`): project trust is only an
*input-loading* guard — it stops a repo from silently changing pi's settings
or extensions. It is not a sandbox: pi's tools always run as you, with your
permissions, which is exactly the model the SwarmForge git-worktree +
handoff + cleaner review loop is built around.

## Step 3 — Clean stale Zellij sessions (0.44.1 behavior change)

zellij 0.44.1 **keeps dead sessions as resurrectable `(EXITED)` entries**
instead of removing them, and it **renamed `kill-sessions` → `kill-session`
(per-session) / `kill-all-sessions`**. Consequences:

- The launcher's built-in stale-session killer in `swarmforge.bb` still calls
  the old plural `kill-sessions`; on 0.44.1 that errors out harmlessly at
  startup (you may see "The subcommand 'kill-sessions' wasn't recognized").
  It does not block the start.
- Because `list-sessions` returns 0 as long as *any* session exists (there are
  ~28 old EXITED ones on this box), startup will always print
  "Existing SwarmForge session found ... Killing it..." — cosmetic only.
- Do the real cleanup yourself before starting, with the **singular**
  subcommand:

```sh
for s in (zellij list-sessions --short | string match -r '^swarmforge-.*')
  zellij kill-session $s
end
```

Do **not** run `zellij kill-all-sessions` on this box — it also kills your
other live sessions.

## Step 4 — Start the swarm

```sh
cd /home/castongj/src/swarm-forge
SWARMFORGE_TERMINAL=kitty ./swarm
```

What the wrapper does, in order:

1. `./swarm` (bash) archives the **local `main` branch** into the working tree
   (fetching `origin/main --depth 1` first only if local `main` is missing),
   refreshing the shared `swarmforge/scripts/`, shared constitution articles,
   and `test/` — your `two-pack` files (`swarmforge.conf`, `constitution.prompt`,
   `project.prompt`, `roles/*.prompt`) are untouched because `main` has no
   copies of them.
2. `swarmforge/scripts/swarmforge.sh` → `bb swarmforge.bb`:
   - checks `zellij`, `git`, `bb`, and each role's backend executable (`pi`);
   - ensures the git repo (already one here) and adds `.swarmforge/` +
     `.worktrees/` to runtime git excludes;
   - parses `swarmforge.conf`, creates the git worktree
     `.worktrees/cleaner` (`coder` runs on `master`, i.e. this checkout),
     and creates the handoff queue dirs under each worktree's `.swarmforge/`;
   - starts `handoffd.bb` (the handoff daemon), wrapped in
     `systemd-inhibit` on this Linux box so the machine won't sleep
     (`SWARMFORGE_PREVENT_SLEEP=0 ./swarm` to disable);
   - creates one zellij session per role — `swarmforge-coder`,
     `swarmforge-cleaner` — via `zellij attach --create-background`;
   - into each session it runs `zellij --session <s> action paste <cmd>` then
     `action send-keys Enter`, where `<cmd>` is (for the coder, with our
     config):

     ```sh
     set -gx SWARMFORGE_ROLE 'coder'; set -gx PATH '.../swarmforge/scripts' $PATH; cd '...'; \
     pi --name 'SwarmForge Coder' --approve (cat '.../.swarmforge/prompts/coder.md')
     ```

     The generated prompt file tells pi to read
     `swarmforge/constitution.prompt` (and everything it references) plus
     `swarmforge/roles/coder.prompt`, which is the whole role contract.
3. Opens one **kitty window per role** (this guide's choice via
   `SWARMFORGE_TERMINAL=kitty` below), each attached to its role's zellij
   session, and starts the window watchdog.

Terminal selection: auto-detection on this box would pick **konsole** (it is
installed and there is no `osascript`), so this guide always passes the
kitty override explicitly:

```sh
SWARMFORGE_TERMINAL=kitty ./swarm    # kitty windows (used throughout this guide)
SWARMFORGE_TERMINAL=konsole ./swarm  # the auto-detected default, for reference
SWARMFORGE_TERMINAL=none ./swarm     # no window automation; attaches the
                                      # cleanup session (coder) in THIS shell
```

Startup takes a few seconds per role (default 1.5 s between agent starts;
`SWARMFORGE_AGENT_START_DELAY_MS` to change it).

## Step 5 — Verify

```sh
zellij list-sessions --short | string match -r 'swarmforge-.*'
# swarmforge-coder
# swarmforge-cleaner
```

- Two kitty windows titled *SwarmForge Coder* / *SwarmForge Cleaner* are
  open; each shows a pi session named "SwarmForge Coder"/"SwarmForge Cleaner"
  working through the constitution and role prompt.
- State: `.swarmforge/` (sessions.tsv, roles.tsv, prompts/, daemon logs),
  `.worktrees/cleaner/`.
- Daemon: `tail -f .swarmforge/daemon/handoffd.log`.

## Step 6 — Give the coder its first task

Type the request directly into the **Coder** pi pane (it is an interactive pi
session; the initial prompt is already consumed). The coder will TDD it,
commit, and send a `git_handoff` to the cleaner via `swarm_handoff.sh`; the
cleaner consumes it in batch mode and hands back to the coder. To watch the
chatter, follow `swarmforge/handoff-protocol.md`.

## Step 7 — While it runs

- Reattach anywhere: `zellij attach swarmforge-coder` (or `-cleaner`).
- pi in zellij uses the Kitty keyboard protocol (zellij 0.44 supports it),
  so multi-line input (`Shift+Enter`) works in the panes without any
  tmux-style `extended-keys` configuration.
- Closing any window **other than the first** is non-destructive: the
  watchdog reopens it attached to the same session.
- If a pane feels stuck, check it isn't just in a zellij mode (scroll/search)
  before assuming the agent hung.

## Step 8 — Stop the swarm

- Intended path: close the **first** configured window (Coder). That runs
  `swarm-cleanup.sh`: stops `handoffd`, then
  `zellij delete-session --force swarmforge-coder` / `swarmforge-cleaner`
  (valid on 0.44.1), then closes the tracked kitty windows.
- From anywhere else: `./close-swarm /home/castongj/src/swarm-forge`.

## Zellij 0.44.1 compatibility reference

| Command used by SwarmForge | Used by | 0.44.1 status |
|---|---|---|
| `zellij attach --create-background <s>` | `swarmforge.bb` (session creation) | ✅ works (`-b`) |
| `zellij --session <s> action paste <text>` | `swarmforge.bb` (launch agent) | ✅ bracketed paste |
| `zellij --session <s> action send-keys Enter` | `swarmforge.bb` | ✅ |
| `zellij list-sessions --no-formatting` / `--short` | `swarmforge.bb`, `close-swarm` | ✅ (`--short` = bare names) |
| `zellij delete-session --force <s>` | `swarm-cleanup.sh` (shutdown) | ✅ |
| `zellij kill-sessions <s>` (plural) | `swarmforge.bb` (stale-session killer) | ❌ **renamed** → `kill-session` (singular) or `kill-all-sessions`; fails harmlessly with `:continue`, see Step 3 |
| dead-session handling | server | ⚠️ 0.44.1 keeps EXITED sessions resurrectable (`list-sessions` shows `(EXITED - attach to resurrect)`), so `list-sessions` is rarely empty and the startup "killing existing session" warning is now routine noise |

Updating zellij itself, if ever needed: `cargo install --force zellij`
(this box has the cargo build at `~/.cargo/bin/zellij`).

## pi harness reference

- Install/update: `npm install -g --ignore-scripts @earendil-works/pi-coding-agent`
  (or `pi update self`); currently **0.84.2**.
- Config: `~/.pi/agent/settings.json` (default provider/model, theme,
  packages); credentials: `~/.pi/agent/auth.json`; sessions persist under
  `~/.pi/agent/`, so re-attaching a resurrected session can resume pi context.
- Auth check: `pi auth check --provider <p> --model <m>` (→ `ready`).
- What each role's pane actually runs (verified with
  `bb swarmforge/scripts/swarmforge.bb --test-launch-command . pi --approve`):

  ```sh
  set -gx SWARMFORGE_ROLE 'coder'; set -gx PATH '.../swarmforge/scripts' $PATH; cd '...'; \
  pi --name 'SwarmForge Coder' --approve (cat '.../.swarmforge/prompts/coder.md')
  ```

  `--name` sets the pi session display name; the `(cat ...)` substitution is
  fish passing the full role instruction as pi's initial message; extra
  config fields (e.g. `--provider`, `--model`) slot in before it.
- pi has no sandbox/yolo mode: it edits files and runs shell commands as you.
  Keep the swarm in a git repo (SwarmForge ensures this) so every change is
  committed and reviewable — which is exactly what the cleaner's batch
  handoff cycle is for.

## Troubleshooting

| Symptom | Fix |
|---|---|
| No windows opened, prompt in your shell | `SWARMFORGE_TERMINAL=none` was set (or detection fell through). Run `SWARMFORGE_TERMINAL=kitty ./swarm`, or just `zellij attach swarmforge-coder`. |
| "The subcommand 'kill-sessions' wasn't recognized" at startup | Expected on 0.44.1 (see Step 3). Harmless; pre-clean with `kill-session` to avoid it. |
| pi pane stuck at a trust prompt | You dropped `--approve` from the config and the project has `.pi`/project resources. Answer `y` in the pane once (and consider `/trust`), or restart the swarm with `--approve` in the role lines. |
| pi errors about provider/auth | `pi auth check --provider qwen-vllm --model qwen3.8-27b`; set/refresh credentials, or pass `--provider`/`--model` extra args in `swarmforge.conf`. |
| Agent appears frozen | Attach (`zellij attach swarmforge-coder`); check zellij scroll/search mode; closing + reopening the window is safe (watchdog). |
| Stale daemon from a crash | `bb swarmforge/scripts/stop_handoff_daemon.bb <project-root>` or just re-run `./swarm` (it stops the old daemon first). |
| Tests (bb 1.13) | `bb run test` — the old `bb -m:tasks test` invocation is gone in babashka 1.13. |
