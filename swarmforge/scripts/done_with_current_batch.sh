#!/usr/bin/env fish
set SCRIPT_DIR (dirname (realpath (status filename)))
exec bb "$SCRIPT_DIR/done_with_current_batch.bb" $argv
