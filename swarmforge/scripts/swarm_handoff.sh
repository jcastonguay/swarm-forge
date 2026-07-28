#!/usr/bin/env fish
set SCRIPT_DIR (dirname (realpath (status filename)))
exec bb "$SCRIPT_DIR/swarm_handoff.bb" $argv
