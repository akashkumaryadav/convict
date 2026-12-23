#!/usr/bin/env bash
# Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
# Pushes downloaded models to the phone (USB debugging on, app installed & opened once).
set -euo pipefail
cd "$(dirname "$0")/.."

DEST=/sdcard/Android/data/com.skynet.jarvis/files/models
adb shell mkdir -p "$DEST"

if [ -d models/vosk ]; then
  echo "→ wake-word model"
  adb push models/vosk "$DEST/"
fi

if [ -f models/llm.task ]; then
  echo "→ LLM (this takes a minute)"
  adb push models/llm.task "$DEST/llm.task"
else
  echo "⚠ models/llm.task not found — only simple commands will work until you add it."
fi

echo "✔ Done. Open Skynet; the status panel should show ✅ for the models."
