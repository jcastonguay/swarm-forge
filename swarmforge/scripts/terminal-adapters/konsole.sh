#!/usr/bin/env fish

function terminal_backend_label
  echo "Konsole"
end

function terminal_backend_can_open_sessions
  return 0
end

function terminal_backend_tracks_windows
  return 0
end

function terminal_window_exists
  set -l window_id $argv[1]
  test -n "$window_id"; or return 1
  string match -qr '^[0-9]+$' -- $window_id; or return 1
  kill -0 $window_id 2>/dev/null
end

function terminal_open_session
  set -l session $argv[1]
  set -l title $argv[2]

  konsole -p tabtitle="$title" --workdir "$WORKING_DIR" -e fish -c "exec zellij attach '$session'" &>/dev/null &
  disown
  echo $last_pid
end

function terminal_close_window
  set -l window_id $argv[1]
  test -n "$window_id"; or return 0
  string match -qr '^[0-9]+$' -- $window_id; or return 0
  kill $window_id 2>/dev/null
  return 0
end
