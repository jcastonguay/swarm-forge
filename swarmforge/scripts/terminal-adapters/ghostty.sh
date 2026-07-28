#!/usr/bin/env fish

function terminal_backend_label
  echo "Ghostty"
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
  set targetId to item 1 of argv
  tell application "Ghostty"
    repeat with w in windows
      repeat with t in tabs of w
        if (id of t as string) is targetId then return "yes"
      end repeat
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
  set -l sibling_id $argv[3]

  set -l applescript 'on run argv
  set workingDir to item 1 of argv
  set zellijSession to item 2 of argv
  set siblingTabId to item 4 of argv
  set initialCmd to "cd " & quoted form of workingDir & " && exec zellij attach " & quoted form of zellijSession & linefeed

  tell application "Ghostty"
    set cfg to new surface configuration
    set initial working directory of cfg to workingDir
    set initial input of cfg to initialCmd

    if siblingTabId is not "" then
      set targetWin to missing value
      set siblingTab to missing value
      repeat with w in windows
        repeat with t in tabs of w
          if (id of t as string) is siblingTabId then
            set targetWin to w
            set siblingTab to t
            exit repeat
          end if
        end repeat
        if targetWin is not missing value then exit repeat
      end repeat
      if targetWin is not missing value then
        select tab siblingTab
        set newTab to new tab in targetWin with configuration cfg
        return id of newTab
      end if
    end if

    try
      set targetWin to front window
      set newTab to new tab in targetWin with configuration cfg
      return id of newTab
    end try

    set newWin to new window with configuration cfg
    return id of (first tab of newWin)
  end tell
end run'

  echo $applescript | osascript - $WORKING_DIR $session $title "$sibling_id"
end

function terminal_close_window
  set -l window_id $argv[1]
  test -n "$window_id"; or return 0

  set -l applescript 'on run argv
  set targetId to item 1 of argv
  tell application "Ghostty"
    try
      repeat with w in windows
        repeat with t in tabs of w
          if (id of t as string) is targetId then
            close tab t
            return
          end if
        end repeat
      end repeat
    end try
  end tell
end run'

  echo $applescript | osascript - $window_id >/dev/null 2>&1
  return 0
end
