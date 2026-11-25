#!/usr/bin/env python3
"""Gera amostras sintéticas da palavra de ativação com vozes pt-BR do Piper.

Cada amostra varia voz, velocidade (length_scale) e ruído (noise_scale / noise_w), e é salva
como WAV 16 kHz mono, o formato que o openWakeWord espera.

Uso: python generate_positives.py --phrase "ei câmera" --out data/positive --n 3000
"""
import argparse
import random
import subprocess
import sys
import urllib.request
import wave
from pathlib import Path

HF = "https://huggingface.co/rhasspy/piper-voices/resolve/v1.0.0/pt/pt_BR"
VOICES = {
    "pt_BR-faber-medium": f"{HF}/faber/medium/pt_BR-faber-medium.onnx",
    "pt_BR-edresson-low": f"{HF}/edresson/low/pt_BR-edresson-low.onnx",
}
# Variações de pontuação mudam a prosódia do Piper.
VARIANTS = ["{p}", "{p}!", "{p}?", "{p}.", "{p},"]


def ensure_voice(name: str, url: str, cache: Path) -> Path:
    cache.mkdir(parents=True, exist_ok=True)
    model = cache / f"{name}.onnx"
    for suffix, u in ((".onnx", url), (".onnx.json", url + ".json")):
        target = cache / f"{name}{suffix}"
        if not target.exists():
            print(f"baixando {target.name}", file=sys.stderr)
            urllib.request.urlretrieve(u, target)
    return model


def resample_to_16k(src: Path, dst: Path) -> None:
    subprocess.run(
        ["ffmpeg", "-loglevel", "error", "-y", "-i", str(src), "-ac", "1", "-ar", "16000", str(dst)],
        check=True,
    )


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--phrase", required=True)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--n", type=int, default=3000)
    ap.add_argument("--cache", type=Path, default=Path(".piper-voices"))
    ap.add_argument("--seed", type=int, default=7)
    args = ap.parse_args()

    random.seed(args.seed)
    args.out.mkdir(parents=True, exist_ok=True)
    voices = [ensure_voice(n, u, args.cache) for n, u in VOICES.items()]
    tmp = args.out / "_tmp.wav"

    for i in range(args.n):
        voice = random.choice(voices)
        text = random.choice(VARIANTS).format(p=args.phrase)
        cmd = [
            "piper", "--model", str(voice), "--output_file", str(tmp),
            "--length_scale", f"{random.uniform(0.75, 1.35):.2f}",
            "--noise_scale", f"{random.uniform(0.4, 0.9):.2f}",
            "--noise_w", f"{random.uniform(0.5, 1.0):.2f}",
        ]
        subprocess.run(cmd, input=text.encode(), check=True, capture_output=True)
        dst = args.out / f"pos_{i:05d}.wav"
        resample_to_16k(tmp, dst)
        with wave.open(str(dst)) as w:
            assert w.getframerate() == 16000 and w.getnchannels() == 1
        if i % 100 == 0:
            print(f"{i}/{args.n}", file=sys.stderr)
    tmp.unlink(missing_ok=True)


if __name__ == "__main__":
    main()
