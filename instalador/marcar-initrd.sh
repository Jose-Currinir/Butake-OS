#!/bin/bash
set -euo pipefail

input=$(realpath "$1")
output=$(realpath -m "$2")
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

cd "$work"
gzip -dc "$input" | cpio -id --quiet --no-absolute-filenames
python3 - <<'PY'
from pathlib import Path

init = Path("init")
script = init.read_text()
start = script.index("# ASCII art\ntext_art() {")
end = script.index("\nbliss_feature() {", start)
script = script[:start] + '''# Startup banner
text_art() {
	printf '\\nButake OS\\n\\n'
}
''' + script[end:]
init.write_text(script)
PY
find . -print0 | cpio --null -o --quiet -H newc | gzip -n -9 > "$output"
