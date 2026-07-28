#!/usr/bin/env fish

if test (count $argv) -lt 1
  echo "Usage: swarm-cleanup.sh <window-ids-file> [session ...]" >&2
  exit 1
end

set -l WINDOW_IDS_FILE $argv[1]
set -l sessions $argv[2..-1]
set -l TERMINAL_BACKEND terminal-app
if set -q SWARMFORGE_TERMINAL_BACKEND; and test -n "$SWARMFORGE_TERMINAL_BACKEND"
  set TERMINAL_BACKEND $SWARMFORGE_TERMINAL_BACKEND
end
set -gx WORKING_DIR (realpath (dirname $WINDOW_IDS_FILE)/..)
set -gx SCRIPT_DIR (dirname (realpath (status filename)))

source "$SCRIPT_DIR/swarm-terminal-adapter.sh"
load_terminal_backend $TERMINAL_BACKEND

if type -q bb
  bb "$SCRIPT_DIR/stop_handoff_daemon.bb" "$WORKING_DIR" 2>/dev/null; or true
else
  set -l daemon_pid_file "$WORKING_DIR/.swarmforge/daemon/handoffd.pid"
  if test -f "$daemon_pid_file"
    set -l daemon_pid (string trim < "$daemon_pid_file")
    if string match -qr '^[0-9]+$' -- $daemon_pid
      kill -TERM $daemon_pid 2>/dev/null; or true
    end
    rm -f "$daemon_pid_file"
  end
end

if type -q zellij
  for session in $sessions
    zellij delete-session --force $session 2>/dev/null; or true
  end
end

sleep 1

if test -f "$WINDOW_IDS_FILE"
  while read -l window_id
    test -n "$window_id"; or continue
    terminal_close_window $window_id
  end < "$WINDOW_IDS_FILE"
end

exit 0
