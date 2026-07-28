#!/usr/bin/env fish

function terminal_backend_label
  echo "Terminal"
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

  set -l applescript 'on run argv
  set targetId to item 1 of argv as integer
  tell application "Terminal"
    repeat with terminalWindow in windows
      if id of terminalWindow is targetId then return "yes"
    end repeat
  end tell
  return "no"
end run'

  set -l result (echo $applescript | osascript - $window_id 2>/dev/null; or true)
  test "$result" = yes
end

function terminal_open_session
  set -l session $argv[1]
  set -l title $argv[2]

  set -l applescript 'on run argv
  set workingDir to item 1 of argv
  set zellijSession to item 2 of argv
  set windowTitle to item 3 of argv

  tell application "Terminal"
    activate
    set newTab to do script ""
    do script "cd " & quoted form of workingDir & " && exec zellij attach " & quoted form of zellijSession in newTab
    set custom title of newTab to windowTitle
    return id of front window
  end tell
end run'

  echo $applescript | osascript - $WORKING_DIR $session $title
end

function terminal_close_window
  set -l window_id $argv[1]
  test -n "$window_id"; or return 0

  set -l applescript 'on run argv
  set targetId to item 1 of argv as integer
  tell application "Terminal"
    try
      close (first window whose id is targetId) saving no
    end try
  end tell
end run'

  echo $applescript | osascript - $window_id >/dev/null 2>&1
  return 0
end
