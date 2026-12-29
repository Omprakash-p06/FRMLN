"""Deterministic generator for FRMLN original mechanical camera audio cues.

Outputs 48 kHz, 16-bit signed mono PCM WAV files into app/src/main/res/raw/.
All cues are pure mathematical impulse synthesis with zero external samples.
"""

from __future__ import annotations

import math
import pathlib
import random
import struct
import wave

SAMPLE_RATE = 48_000
TARGET_PEAK_DBFS = -3.0
TICK_PEAK_DBFS = -9.0


def _db_to_amp(db: float) -> float:
    return 10.0 ** (db / 20.0)


def _write_wav(path: pathlib.Path, samples: list[float], peak_db: float) -> None:
    peak = max((abs(s) for s in samples), default=1.0)
    scale = (_db_to_amp(peak_db) * 32767.0) / max(peak, 1e-9)
    pcm = bytearray()
    for s in samples:
        v = max(-32768, min(32767, int(round(s * scale))))
        pcm.extend(struct.pack("<h", v))
    path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(path), "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(SAMPLE_RATE)
        wf.writeframes(pcm)


def _damped_burst(
    duration_ms: float,
    freqs: list[tuple[float, float, float]],
    noise_amp: float,
    noise_decay_ms: float,
    seed: int,
) -> list[float]:
    rng = random.Random(seed)
    n = int(SAMPLE_RATE * duration_ms / 1000.0)
    out = [0.0] * n
    attack_n = max(1, int(SAMPLE_RATE * 0.00035))
    for i in range(n):
        t = i / SAMPLE_RATE
        env_attack = min(1.0, i / attack_n)
        val = 0.0
        for freq, amp, decay_ms in freqs:
            val += amp * math.sin(2.0 * math.pi * freq * t) * math.exp(-t / (decay_ms / 1000.0))
        if noise_amp > 0.0:
            val += noise_amp * rng.uniform(-1.0, 1.0) * math.exp(-t / (noise_decay_ms / 1000.0))
        # Short cosine fade-out on final 1.2 ms to eliminate click tail
        tail = int(SAMPLE_RATE * 0.0012)
        if i >= n - tail:
            fade = 0.5 * (1.0 + math.cos(math.pi * (i - (n - tail)) / tail))
            val *= fade
        out[i] = val * env_attack
    return out


def _synth_shutter() -> list[float]:
    first = _damped_burst(
        duration_ms=24.0,
        freqs=[(2800.0, 0.72, 2.4), (920.0, 0.85, 5.2), (4600.0, 0.35, 1.4)],
        noise_amp=0.45,
        noise_decay_ms=1.8,
        seed=101,
    )
    second = _damped_burst(
        duration_ms=12.0,
        freqs=[(2150.0, 0.42, 1.8), (680.0, 0.48, 3.8)],
        noise_amp=0.22,
        noise_decay_ms=1.2,
        seed=102,
    )
    offset = int(SAMPLE_RATE * 0.0075)
    for idx, sample in enumerate(second):
        if offset + idx < len(first):
            first[offset + idx] += sample
    return first


def _synth_module_click() -> list[float]:
    return _damped_burst(
        duration_ms=10.0,
        freqs=[(3400.0, 0.8, 1.7), (1450.0, 0.4, 2.8)],
        noise_amp=0.30,
        noise_decay_ms=0.9,
        seed=201,
    )


def _synth_dial_tick() -> list[float]:
    return _damped_burst(
        duration_ms=6.0,
        freqs=[(4200.0, 0.85, 1.1), (2200.0, 0.32, 1.6)],
        noise_amp=0.26,
        noise_decay_ms=0.6,
        seed=301,
    )


def _synth_ratio_step(fundamental_hz: float, seed: int) -> list[float]:
    return _damped_burst(
        duration_ms=13.0,
        freqs=[
            (fundamental_hz, 0.85, 3.0),
            (fundamental_hz * 2.15, 0.38, 1.6),
            (fundamental_hz * 0.5, 0.25, 4.2),
        ],
        noise_amp=0.24,
        noise_decay_ms=1.0,
        seed=seed,
    )


def _synth_drawer_latch() -> list[float]:
    return _damped_burst(
        duration_ms=16.0,
        freqs=[(640.0, 0.78, 4.5), (2100.0, 0.42, 2.0)],
        noise_amp=0.20,
        noise_decay_ms=1.4,
        seed=501,
    )


def main() -> None:
    root = pathlib.Path(__file__).resolve().parent.parent
    raw_dir = root / "app" / "src" / "main" / "res" / "raw"

    _write_wav(raw_dir / "frmln_shutter.wav", _synth_shutter(), TARGET_PEAK_DBFS)
    _write_wav(raw_dir / "frmln_module_click.wav", _synth_module_click(), TARGET_PEAK_DBFS)
    _write_wav(raw_dir / "frmln_dial_tick.wav", _synth_dial_tick(), TICK_PEAK_DBFS)
    discard = _damped_burst(duration_ms=18.0, freqs=[(420.0, 1.0, 5.0)], noise_amp=0.1, noise_decay_ms=2, seed=502)
    _write_wav(raw_dir / "frmln_discard.wav", discard, TARGET_PEAK_DBFS)
    _write_wav(raw_dir / "frmln_drawer_latch.wav", _synth_drawer_latch(), TARGET_PEAK_DBFS)

    # Pitch-stepped frameline mask detents (compact 1:1 highest -> wide 2:1 deepest)
    ratio_pitches = [
        ("frmln_ratio_1_1.wav", 1650.0, 401),
        ("frmln_ratio_7_6.wav", 1480.0, 402),
        ("frmln_ratio_4_3.wav", 1320.0, 403),
        ("frmln_ratio_3_2.wav", 1160.0, 404),
        ("frmln_ratio_16_9.wav", 1000.0, 405),
        ("frmln_ratio_2_1.wav", 860.0, 406),
    ]
    for filename, hz, seed in ratio_pitches:
        _write_wav(raw_dir / filename, _synth_ratio_step(hz, seed), TARGET_PEAK_DBFS)

    print(f"Synthesized {4 + len(ratio_pitches)} WAV cues into {raw_dir}")


if __name__ == "__main__":
    main()
