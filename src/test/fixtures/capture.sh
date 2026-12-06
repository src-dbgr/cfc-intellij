#!/usr/bin/env bash
# Captures the outputs of a real cfc that the JSON tests parse (src/test/resources/fixtures).
#
#   src/test/fixtures/capture.sh [path/to/cfc]      (default: cfc on the PATH)
#
# Every file is what cfc wrote, byte for byte, with one substitution: the temporary directory the
# sample project lived in is replaced by /work, so that the fixtures do not depend on the machine.
# The header of a document carries the time of the run; it is pinned with --timestamp.
set -euo pipefail

CFC="${1:-cfc}"
OUT="$(cd "$(dirname "$0")/../resources/fixtures" && pwd)"
WORK="$(cd "$(mktemp -d)" && pwd -P)"
trap 'rm -rf "$WORK"' EXIT

P="$WORK/project"
mkdir -p "$P/src/sub" "$P/docs"
printf 'fn main() {}\n' > "$P/src/main.rs"
printf 'alpha\n' > "$P/src/sub/a.txt"
printf '# Guide\n' > "$P/docs/guide.md"
printf '*.log\n' > "$P/.gitignore"
printf 'ignored\n' > "$P/debug.log"
printf '\x89PNG\r\n\x1a\n\x00\x00\x00\x00' > "$P/logo.png"
printf '\xff\xfe\xfd' > "$WORK/not-utf8.txt"
head -c 4096 /dev/zero | tr '\0' 'x' > "$P/big.txt"

# save <name> <stream: 1|2> <command...>: keeps one stream of the command, whatever its exit code.
save() {
  local name="$1" stream="$2"; shift 2
  local code=0
  if [ "$stream" = 1 ]; then "$@" 2>/dev/null > "$OUT/$name.raw" || code=$?
  else "$@" 2> "$OUT/$name.raw" >/dev/null || code=$?; fi
  sed "s|$WORK|/work|g" "$OUT/$name.raw" > "$OUT/$name"
  rm "$OUT/$name.raw"
  echo "$name (exit $code)"
}

T=(--timestamp 2026-01-01T00:00:00Z)

save version.json 1 "$CFC" version --json
save concat-file.json 1 "$CFC" concat "$P" --json --tokens "${T[@]}" -o "$WORK/context.txt"
save concat-document.json 1 "$CFC" concat "$P" --json --tokens --include-document --format markdown --no-tree "${T[@]}"
# An output file in the project that is already there is left out of the document, with a warning.
printf 'the document of an earlier run\n' > "$P/context.txt"
save concat-warning.json 1 "$CFC" concat "$P" --json "${T[@]}" -o "$P/context.txt"
save progress-warning.ndjson 2 "$CFC" concat "$P" --json --progress "${T[@]}" -o "$P/context.txt"
rm -f "$P/context.txt"
# A selection: a binary file, a file that is not there, one beyond --max-file-size, and one that is embedded.
save concat-skipped.json 1 bash -c 'printf "logo.png\0missing.txt\0big.txt\0src/main.rs\0" | "$0" concat "$1" --json --files-from - --null --max-file-size 1K --timestamp 2026-01-01T00:00:00Z' "$CFC" "$P"
save plan.json 1 "$CFC" plan "$P" --json
save tokens.json 1 "$CFC" tokens "$P/docs/guide.md" --json

save error-usage.json 1 "$CFC" concat "$P" --json --no-such-option
save error-invalid-pattern.json 1 "$CFC" concat "$P" --json --ignore '['
save error-outside-project.json 1 "$CFC" concat "$P" --json --file ../elsewhere.txt
save error-not-a-file.json 1 "$CFC" concat "$P" --json --file src
save error-output-too-large.json 1 "$CFC" concat "$P" --json --max-output 10
save error-io.json 1 "$CFC" concat "$WORK/no-such-directory" --json
save error-write.json 1 "$CFC" concat "$P" --json -o "$WORK/no-such-directory/context.txt"
save error-invalid-utf8.json 1 "$CFC" tokens "$WORK/not-utf8.txt" --json

save progress-concat.ndjson 2 "$CFC" concat "$P" --json --progress "${T[@]}"
save progress-error.ndjson 2 "$CFC" concat "$P" --json --progress --max-output 10

# A run that is interrupted: a project large enough to still be running when the signal comes.
L="$WORK/large"
mkdir -p "$L"
for d in $(seq 1 40); do
  mkdir -p "$L/d$d"
  for f in $(seq 1 250); do head -c 2048 /dev/zero | tr '\0' 'y' > "$L/d$d/f$f.txt"; done
done
interrupted() {
  "$CFC" concat "$L" --json --progress --tokens -o "$WORK/large.txt" > "$OUT/error-cancelled.json.raw" 2> "$OUT/progress-cancelled.ndjson.raw" &
  local pid=$!
  sleep 0.15
  kill -INT "$pid"
  local code=0
  wait "$pid" || code=$?
  echo "error-cancelled.json, progress-cancelled.ndjson (exit $code)"
  [ "$code" = 130 ] || { echo "the run was not interrupted in time (exit $code); run again" >&2; exit 1; }
}
interrupted
sed "s|$WORK|/work|g" "$OUT/error-cancelled.json.raw" > "$OUT/error-cancelled.json"
# The progress of 10000 files is not needed: the scan events, the first file events and the end.
sed "s|$WORK|/work|g" "$OUT/progress-cancelled.ndjson.raw" | awk '/"event":"file"/ { if (++files > 3) next } /"event":"scan"/ { if (++scans > 3) next } { print }' > "$OUT/progress-cancelled.ndjson"
rm "$OUT"/*.raw
ls "$WORK" | grep -c '\.tmp$' | sed 's/^/temporary files left: /'
