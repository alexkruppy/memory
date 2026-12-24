# Локальный Silero TTS сайдкар для Enterprise Memory (русский, CPU).
# Собирается из deploy/silero-tts; модель v4_ru (~40 МБ) скачивается при сборке.
FROM python:3.11-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1

WORKDIR /app

# Только CPU-сборка PyTorch: без CUDA-библиотек, образ компактнее.
RUN pip install --no-cache-dir \
        --index-url https://download.pytorch.org/whl/cpu \
        --extra-index-url https://pypi.org/simple \
        torch==2.5.1+cpu \
 && pip install --no-cache-dir numpy==2.1.3 fastapi==0.115.6 uvicorn==0.34.0

ARG SILERO_TTS_MODEL=v4_ru
ARG SILERO_TTS_MODEL_URL=https://models.silero.ai/models/tts/ru/v4_ru.pt
RUN mkdir -p /app/models \
 && python -c "import torch; torch.hub.download_url_to_file('${SILERO_TTS_MODEL_URL}', '/app/models/${SILERO_TTS_MODEL}.pt')"

COPY server.py /app/server.py

EXPOSE 8000
CMD ["python", "/app/server.py"]
