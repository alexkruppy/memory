package com.enterprise.memory.app.media;

import com.enterprise.memory.domain.error.IngestionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Извлечение аудиодорожки из видеофайла через {@code ffmpeg} — первый шаг канала «видео».
 * На выходе — моно-дорожка WAV 16 кГц (оптимально для распознавания речи).
 * ffmpeg должен присутствовать в образе (см. Dockerfile).
 */
@Component
public class FfmpegAudioExtractor {

    private static final Logger log = LoggerFactory.getLogger(FfmpegAudioExtractor.class);

    private final String ffmpegPath;
    private final Duration timeout;

    public FfmpegAudioExtractor(
            @Value("${memory.ingest.ffmpeg-path:ffmpeg}") String ffmpegPath,
            @Value("${memory.ingest.ffmpeg-timeout-ms:180000}") long timeoutMs) {
        this.ffmpegPath = ffmpegPath == null || ffmpegPath.isBlank() ? "ffmpeg" : ffmpegPath;
        this.timeout = Duration.ofMillis(timeoutMs <= 0 ? 180000 : timeoutMs);
    }

    /**
     * @param input    байты видеофайла
     * @param filename исходное имя (используется для расширения временного файла)
     * @return байты WAV (PCM, моно, 16 кГц)
     */
    public byte[] extractWavMono16k(byte[] input, String filename) {
        if (input == null || input.length == 0) {
            throw new IngestionException("Пустой видеофайл: нечего обрабатывать");
        }
        Path tempInput = null;
        Path tempError = null;
        try {
            tempInput = Files.createTempFile("memory-video-", extensionOf(filename));
            Files.write(tempInput, input);
            tempError = Files.createTempFile("memory-ffmpeg-", ".log");

            ProcessBuilder builder = new ProcessBuilder(
                    ffmpegPath,
                    "-hide_banner", "-loglevel", "error",
                    "-i", tempInput.toAbsolutePath().toString(),
                    "-vn",              // без видео
                    "-ac", "1",         // моно
                    "-ar", "16000",     // 16 кГц
                    "-f", "wav",        // контейнер WAV
                    "pipe:1");          // в stdout
            builder.redirectError(tempError.toFile());
            Process process = builder.start();
            byte[] wav = process.getInputStream().readAllBytes();
            boolean finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new IngestionException("ffmpeg не успел обработать видео за " + timeout.toSeconds() + " c");
            }
            if (process.exitValue() != 0 || wav.length == 0) {
                String error = readError(tempError);
                throw new IngestionException("ffmpeg не смог извлечь аудио (код " + process.exitValue() + "): " + error);
            }
            return wav;
        } catch (IOException e) {
            throw new IngestionException("Не удалось запустить ffmpeg: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IngestionException("Обработка видео прервана");
        } finally {
            deleteQuietly(tempInput);
            deleteQuietly(tempError);
        }
    }

    private static String readError(Path path) {
        try {
            String error = Files.readString(path, StandardCharsets.UTF_8).strip();
            return error.length() > 500 ? error.substring(0, 500) : error;
        } catch (IOException e) {
            return "нет деталей";
        }
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.debug("Не удалось удалить временный файл {}: {}", path, e.getMessage());
        }
    }

    private static String extensionOf(String filename) {
        if (filename == null) {
            return ".bin";
        }
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return ".bin";
        }
        String ext = filename.substring(dot).toLowerCase(Locale.ROOT);
        return ext.length() <= 8 ? ext : ".bin";
    }
}
