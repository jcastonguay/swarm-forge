#!/usr/bin/env fish

function terminal_backend_label
  echo "iTerm2"
end

function terminal_backend_can_open_sessions
  return 0
end

function terminal_backend_tracks_windows
  return 0
end

function terminal_window_exists
  set -l session_id $argv[1]
  test -n "$session_id"; or return 1

  set -l applescript 'on run argv
  set targetId to item 1 of argv
  tell application id "com.googlecode.iterm2"
    repeat with w in windows
      repeat with t in tabs of w
        repeat with s in sessions of t
          if (id of s) is targetId then return "yes"
        end repeat
      end repeat
    end repeat
  end tell
  return "no"
end run'

  set -l result (echo $applescript | osascript - $session_id 2>/dev/null; or true)
  test "$result" = yes
end

function terminal_open_session
  set -l session $argv[1]
  set -l title $argv[2]

  set -l applescript 'on run argv
  set workingDir to item 1 of argv
  set zellijSession to item 2 of argv
  set windowTitle to item 3 of argv
  set attachCmd to "cd " & quoted form of workingDir & " && exec zellij attach " & quoted form of zellijSession

  tell application id "com.googlecode.iterm2"
    activate
    set newWindow to (create window with default profile)
    set newSession to current session of newWindow
    tell newSession to write text attachCmd
    try
      set name of newSession to windowTitle
    end try
    return id of newSession
  end tell
end run'

  echo $applescript | osascript - $WORKING_DIR $session $title
end

function terminal_close_window
  set -l session_id $argv[1]
  test -n "$session_id"; or return 0

  set -l applescript 'on run argv
  set targetId to item 1 of argv
  tell application id "com.googlecode.iterm2"
    repeat with w in windows
      repeat with t in tabs of w
        repeat with s in sessions of t
          if (id of s) is targetId then
            close w
            return
          end if
        end repeat
      end repeat
    end repeat
  end tell
end run'

  echo $applescript | osascript - $session_id >/dev/null 2>&1
  return 0
end
