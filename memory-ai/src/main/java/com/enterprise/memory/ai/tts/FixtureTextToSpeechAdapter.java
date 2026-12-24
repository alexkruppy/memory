package com.enterprise.memory.ai.tts;

import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.port.TextToSpeechPort;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Офлайн-заглушка TTS для локального профиля и тестов: возвращает короткий
 * валидный WAV с тишиной. В Docker-профиле используется Silero.
 */
public class FixtureTextToSpeechAdapter implements TextToSpeechPort {

    private static final int SAMPLE_RATE = 24000;
    private static final int SAMPLES = SAMPLE_RATE / 10;
    private static final byte[] SILENCE_WAV = buildSilenceWav();

    @Override
    public String providerId() {
        return "fixture";
    }

    @Override
    public String voice() {
        return "fixture";
    }

    @Override
    public SpeechSynthesisResult synthesize(SpeechSynthesisRequest request) {
        if (request.text().isBlank()) {
            throw new MemoryException("TTS_EMPTY_TEXT", "Пустой текст для озвучки");
        }
        return new SpeechSynthesisResult(SILENCE_WAV, "audio/wav", voice(), providerId());
    }

    private static byte[] buildSilenceWav() {
        int dataSize = SAMPLES * 2;
        ByteBuffer buffer = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN);
        buffer.put((byte) 'R').put((byte) 'I').put((byte) 'F').put((byte) 'F');
        buffer.putInt(36 + dataSize);
        buffer.put((byte) 'W').put((byte) 'A').put((byte) 'V').put((byte) 'E');
        buffer.put((byte) 'f').put((byte) 'm').put((byte) 't').put((byte) ' ');
        buffer.putInt(16);
        buffer.putShort((short) 1); // PCM
        buffer.putShort((short) 1); // mono
        buffer.putInt(SAMPLE_RATE);
        buffer.putInt(SAMPLE_RATE * 2); // byte rate
        buffer.putShort((short) 2); // block align
        buffer.putShort((short) 16); // bits per sample
        buffer.put((byte) 'd').put((byte) 'a').put((byte) 't').put((byte) 'a');
        buffer.putInt(dataSize);
        // Остальные байты уже нулевые — тишина.
        return buffer.array();
    }
}
