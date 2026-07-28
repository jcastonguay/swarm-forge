#!/usr/bin/env fish

function terminal_backend_label
  echo "current shell"
end

function terminal_backend_can_open_sessions
  return 1
end

function terminal_backend_tracks_windows
  return 1
end

function terminal_window_exists
  return 1
end

function terminal_open_session
  return 1
end

function terminal_close_window
  return 0
end
