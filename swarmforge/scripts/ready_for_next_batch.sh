#!/usr/bin/env fish
set SCRIPT_DIR (dirname (realpath (status filename)))
exec bb "$SCRIPT_DIR/ready_for_next_batch.bb" $argv
