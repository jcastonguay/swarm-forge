#!/usr/bin/env fish

set -q SCRIPT_DIR; or set SCRIPT_DIR (dirname (realpath (status filename)))
set -g TERMINAL_ADAPTERS_DIR "$SCRIPT_DIR/terminal-adapters"

function normalize_terminal_backend
  switch (string lower $argv[1])
    case iterm iterm2 iterm.app; echo iterm2
    case terminal terminal-app terminal.app; echo terminal-app
    case konsole; echo konsole
    case kitty; echo kitty
    case none current fallback; echo none
    case '*'; echo $argv[1]
  end
end

function detect_terminal_backend
  if set -q SWARMFORGE_TERMINAL
    normalize_terminal_backend $SWARMFORGE_TERMINAL
  else if type -q osascript
    if test "$TERM_PROGRAM" = iTerm.app
      echo iterm2
    else
      echo terminal-app
    end
  else if type -q konsole
    echo konsole
  else if type -q kitty
    echo kitty
  else
    echo none
  end
end

function load_terminal_backend
  set adapter_file "$TERMINAL_ADAPTERS_DIR/$argv[1].sh"
  if not test -r "$adapter_file"
    echo "Unknown terminal backend '$argv[1]'. Expected adapter file: $adapter_file" >&2
    return 1
  end
  source "$adapter_file"
end
