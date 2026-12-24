package com.enterprise.memory.app.api;

import com.enterprise.memory.app.api.dto.TtsRequest;
import com.enterprise.memory.domain.port.TextToSpeechPort;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Синтез речи для голосовых ответов (Silero TTS на сервере). */
@RestController
@RequestMapping("/api/v1/tts")
public class TtsController {

    private final TextToSpeechPort tts;

    public TtsController(TextToSpeechPort tts) {
        this.tts = tts;
    }

    @PostMapping
    public ResponseEntity<byte[]> synthesize(@Valid @RequestBody TtsRequest request) {
        TextToSpeechPort.SpeechSynthesisResult result = tts.synthesize(
                new TextToSpeechPort.SpeechSynthesisRequest(request.text(), request.voice()));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(result.contentType()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-TTS-Provider", result.provider())
                .header("X-TTS-Voice", result.voice())
                .body(result.audio());
    }
}
