#!/usr/bin/env bash
# Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
# Downloads the free, on-device models Skynet needs.
#   1. Hand landmarker (gestures)         → bundled into the APK (app/src/main/assets)
#   2. Vosk small Indian-English (wake)   → models/vosk/   (pushed to phone by push_models.sh)
#   3. Gemma LLM (.task)                  → manual download (license click-through), see below
set -euo pipefail
cd "$(dirname "$0")/.."

mkdir -p app/src/main/assets models

if [ ! -f app/src/main/assets/hand_landmarker.task ]; then
  echo "→ Hand landmarker (~8 MB)"
  curl -fL -o app/src/main/assets/hand_landmarker.task \
    https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/latest/hand_landmarker.task
fi

if [ ! -d models/vosk ]; then
  echo "→ Vosk small en-IN wake-word model (~36 MB)"
  tmp=$(mktemp -d)
  curl -fL -o "$tmp/vosk.zip" https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip
  unzip -q "$tmp/vosk.zip" -d "$tmp"
  mv "$tmp"/vosk-model-small-en-in-0.4 models/vosk
  rm -rf "$tmp"
fi

cat <<'EOF'

✔ Hand + wake-word models ready.

LLM (manual, needs a free Hugging Face login to accept Google's Gemma license):
  1. Open https://huggingface.co/litert-community and pick a Gemma model for MediaPipe LLM Inference
     (.task file). Recommended for the S25 Ultra: Gemma 3n E4B int4 (best Hindi/Hinglish),
     or Gemma 3n E2B int4 (faster, lighter).
  2. Save it as:  models/llm.task
  3. Run:         scripts/push_models.sh
EOF
