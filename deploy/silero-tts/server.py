"""Silero TTS HTTP sidecar for Enterprise Memory.

POST /synthesize {"text": "...", "voice": "baya", "sample_rate": 48000}
возвращает WAV (16-bit PCM, mono). Модель загружается один раз при старте.
"""

from __future__ import annotations

import asyncio
import io
import logging
import os
import re
import threading
import wave
from concurrent.futures import ThreadPoolExecutor
from contextlib import asynccontextmanager
from pathlib import Path

import numpy as np
import torch
from fastapi import FastAPI, HTTPException
from fastapi.responses import Response
from pydantic import BaseModel, Field

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
log = logging.getLogger("silero-tts")

MODEL_ID = os.getenv("SILERO_TTS_MODEL", "v4_ru")
MODEL_PATH = Path(os.getenv("SILERO_TTS_MODEL_PATH", f"/app/models/{MODEL_ID}.pt"))
DEFAULT_VOICE = os.getenv("SILERO_TTS_VOICE", "baya").strip().lower()
DEFAULT_SAMPLE_RATE = int(os.getenv("SILERO_TTS_SAMPLE_RATE", "48000"))
MAX_TEXT_CHARS = int(os.getenv("SILERO_TTS_MAX_CHARS", "6000"))
CHUNK_CHARS = int(os.getenv("SILERO_TTS_CHUNK_CHARS", "450"))
TORCH_THREADS = max(1, int(os.getenv("SILERO_TTS_THREADS", "4")))
ALLOWED_VOICES = {"aidar", "baya", "kseniya", "xenia", "eugene", "random"}
ALLOWED_SAMPLE_RATES = {8000, 24000, 48000}

_model = None
_model_lock = threading.Lock()
# Один постоянный поток для инференса: прогревается на старте и переиспользуется
# запросами, чтобы не платить за thread-local инициализацию PyTorch на первом ответе.
_inference = ThreadPoolExecutor(max_workers=1, thread_name_prefix="silero-tts")


def load_model():
    global _model
    if _model is not None:
        return _model
    if not MODEL_PATH.is_file():
        raise RuntimeError(f"Silero TTS model file not found: {MODEL_PATH}")
    log.info("Loading Silero TTS model %s from %s (threads=%s)", MODEL_ID, MODEL_PATH, TORCH_THREADS)
    torch.set_num_threads(TORCH_THREADS)
    importer = torch.package.PackageImporter(str(MODEL_PATH))
    model = importer.load_pickle("tts_models", "model")
    model.to(torch.device("cpu"))
    if hasattr(model, "eval"):
        model.eval()
    _model = model
    log.info("Silero TTS model loaded")
    return model


@asynccontextmanager
async def lifespan(_app: FastAPI):
    load_model()
    # Прогреваем модель в постоянном inference-потоке, чтобы первый реальный
    # голосовой ответ не ждал ленивую инициализацию PyTorch/Silero.
    log.info("Warming up Silero TTS model")
    loop = asyncio.get_running_loop()
    for phrase in (
        "Привет!",
        "Добрый день! Это тёплая проверка синтеза русской речи.",
        "Корпоративная память помогает быстро находить ответы в документах и договорах.",
    ):
        await loop.run_in_executor(_inference, synthesize_wav, phrase,
                                   DEFAULT_VOICE, DEFAULT_SAMPLE_RATE)
    log.info("Silero TTS warm-up complete")
    try:
        yield
    finally:
        _inference.shutdown(wait=False, cancel_futures=True)


app = FastAPI(title="Silero TTS", version="1.0", lifespan=lifespan)


class SynthesizeRequest(BaseModel):
    text: str = Field(..., min_length=1, max_length=MAX_TEXT_CHARS)
    voice: str | None = Field(default=None, max_length=32)
    sample_rate: int | None = None


@app.get("/health")
def health():
    return {
        "status": "ok" if _model is not None else "starting",
        "provider": "silero",
        "model": MODEL_ID,
        "voice": DEFAULT_VOICE,
        "voices": sorted(ALLOWED_VOICES),
        "sample_rate": DEFAULT_SAMPLE_RATE,
    }


@app.post("/synthesize")
async def synthesize(request: SynthesizeRequest):
    text = " ".join(request.text.split())
    if not text:
        raise HTTPException(status_code=400, detail="Текст для озвучки пуст")
    voice = (request.voice or DEFAULT_VOICE).strip().lower()
    if voice not in ALLOWED_VOICES:
        raise HTTPException(status_code=400, detail=f"Неизвестный голос Silero: {voice}")
    sample_rate = request.sample_rate or DEFAULT_SAMPLE_RATE
    if sample_rate not in ALLOWED_SAMPLE_RATES:
        raise HTTPException(
            status_code=400,
            detail="Silero поддерживает частоты 8000, 24000 или 48000 Гц",
        )
    try:
        loop = asyncio.get_running_loop()
        wav = await loop.run_in_executor(_inference, synthesize_wav, text, voice, sample_rate)
    except Exception as exc:  # noqa: BLE001 - наружу отдаём понятную ошибку
        log.exception("Silero synthesis failed")
        raise HTTPException(status_code=500, detail=f"Ошибка синтеза Silero: {exc}") from exc
    return Response(
        content=wav,
        media_type="audio/wav",
        headers={
            "X-TTS-Provider": "silero",
            "X-TTS-Model": MODEL_ID,
            "X-TTS-Voice": voice,
            "Cache-Control": "no-store",
        },
    )


def split_text(text: str) -> list[str]:
    """Делит длинный ответ на небольшие фрагменты, чтобы не перегружать модель."""
    text = " ".join(text.split())
    if not text:
        return []
    if len(text) <= CHUNK_CHARS:
        return [text]
    sentences = re.findall(r"[^.!?…;:]+[.!?…;:]*", text) or [text]
    chunks: list[str] = []
    current = ""
    for raw in sentences:
        sentence = raw.strip()
        if not sentence:
            continue
        if len(sentence) > CHUNK_CHARS:
            if current:
                chunks.append(current)
                current = ""
            rest = sentence
            while len(rest) > CHUNK_CHARS:
                cut = rest.rfind(" ", 0, CHUNK_CHARS + 1)
                if cut < CHUNK_CHARS // 2:
                    cut = CHUNK_CHARS
                piece = rest[:cut].strip()
                if piece:
                    chunks.append(piece)
                rest = rest[cut:].strip()
            if rest:
                current = rest
            continue
        if current and len(current) + 1 + len(sentence) > CHUNK_CHARS:
            chunks.append(current)
            current = sentence
        else:
            current = (current + " " + sentence).strip()
    if current:
        chunks.append(current)
    return [chunk for chunk in chunks if re.search(r"\w", chunk, re.UNICODE)]


def synthesize_pcm(text: str, voice: str, sample_rate: int) -> bytes:
    model = load_model()
    with _model_lock, torch.inference_mode():
        audio = model.apply_tts(
            text=text,
            speaker=voice,
            sample_rate=sample_rate,
            put_accent=True,
            put_yo=True,
        )
    if isinstance(audio, (tuple, list)):
        audio = audio[0]
    if not isinstance(audio, torch.Tensor):
        audio = torch.as_tensor(audio)
    samples = audio.detach().cpu().float().reshape(-1).clamp(-1.0, 1.0).numpy()
    return (samples * 32767.0).astype("<i2").tobytes()


def synthesize_wav(text: str, voice: str, sample_rate: int) -> bytes:
    chunks = split_text(text)
    if not chunks:
        raise ValueError("текст не содержит произносимых слов")
    silence = b"\x00\x00" * int(sample_rate * 0.18)
    pcm = bytearray()
    for index, chunk in enumerate(chunks):
        if index:
            pcm.extend(silence)
        pcm.extend(synthesize_pcm(chunk, voice, sample_rate))
    buffer = io.BytesIO()
    with wave.open(buffer, "wb") as writer:
        writer.setnchannels(1)
        writer.setsampwidth(2)
        writer.setframerate(sample_rate)
        writer.writeframes(bytes(pcm))
    return buffer.getvalue()


if __name__ == "__main__":
    import uvicorn

    uvicorn.run(
        app,
        host="0.0.0.0",
        port=int(os.getenv("PORT", "8000")),
        log_level="info",
    )
