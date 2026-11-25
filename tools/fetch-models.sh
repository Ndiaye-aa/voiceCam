#!/usr/bin/env bash
# Baixa os modelos de voz para audio/src/main/assets/models (fora do git).
#   - Vosk pequeno pt-BR (~31 MB, Apache 2.0)
#   - openWakeWord: melspectrogram.onnx + embedding_model.onnx (v0.5.1, Apache 2.0)
# O modelo da palavra de ativação (wakeword.onnx) é treinado à parte: veja tools/wakeword/README.md.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/audio/src/main/assets/models"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

VOSK_URL="https://alphacephei.com/vosk/models/vosk-model-small-pt-0.3.zip"
OWW_BASE="https://github.com/dscripka/openWakeWord/releases/download/v0.5.1"

mkdir -p "$DEST/oww"

if [ ! -f "$DEST/vosk-pt/am/final.mdl" ] && [ ! -f "$DEST/vosk-pt/final.mdl" ]; then
  echo ">> Vosk pt-BR"
  curl -fsSL --retry 5 --retry-all-errors --retry-delay 2 -o "$TMP/vosk.zip" "$VOSK_URL"
  unzip -q "$TMP/vosk.zip" -d "$TMP"
  rm -rf "$DEST/vosk-pt"
  mv "$TMP"/vosk-model-small-pt-* "$DEST/vosk-pt"
else
  echo ">> Vosk pt-BR já presente"
fi

for f in melspectrogram.onnx embedding_model.onnx; do
  if [ ! -f "$DEST/oww/$f" ]; then
    echo ">> openWakeWord $f"
    curl -fsSL --retry 5 --retry-all-errors --retry-delay 2 -o "$DEST/oww/$f" "$OWW_BASE/$f"
  fi
done

if [ -f "$ROOT/tools/wakeword/out/wakeword.onnx" ]; then
  cp "$ROOT/tools/wakeword/out/wakeword.onnx" "$DEST/oww/wakeword.onnx"
  echo ">> wakeword.onnx copiado de tools/wakeword/out"
else
  echo ">> wakeword.onnx ausente: o app usará o fallback Vosk para a palavra de ativação"
fi

du -sh "$DEST"/* | sed 's/^/   /'
