import { api } from '../api.js';
import { esc, badge, emptyState, toast, truncate, bindFormEnter } from '../ui.js';

const TYPE_LABELS = { ENTITY: 'Сущность', FACT: 'Факт', RELATION: 'Связь', CONTENT: 'Материал' };
const VOICE_KEY = 'memory.voice.auto';
const LEGACY_TEMPERATURE_KEY = 'memory.ask.temperature';
const TEMPERATURE_SESSION_PREFIX = 'memory.ask.temperature.session.';
const TEMPERATURE_MIN = 0;
const TEMPERATURE_MAX = 2;
const FALLBACK_TEMPERATURES = { memory: 0.3, free: 0.7 };
const MAX_UI_HISTORY = 24;
const MAX_HISTORY_CONTENT_CHARS = 4000;
const MAX_RECORD_SECONDS = 60;
const MAX_SPEECH_CHARS = 6000;
const AUDIO_SUPPORTED = typeof window !== 'undefined'
    && typeof window.Audio !== 'undefined'
    && typeof URL !== 'undefined'
    && typeof URL.createObjectURL === 'function';

export async function mountAsk(root) {
    root.innerHTML = `
        <div class="card">
            <div class="card-head">
                <h3>Вопрос к корпоративной памяти</h3>
                <div class="spacer"></div>
                <span class="badge brand">цитаты и свободный стиль</span>
            </div>
            <form id="a-form" autocomplete="off">
                <div class="field">
                    <label for="a-q">Что вы хотите узнать?</label>
                    <textarea class="textarea" id="a-q" style="min-height:92px"
                        placeholder="Например: «Привет, как дела?» или «Какие условия оплаты согласованы с ООО «Ромашка»?»"></textarea>
                    <div class="small muted" style="margin-top:5px">Enter — отправить, Shift+Enter — новая строка.
                        Контекст каждого режима сохраняется отдельно: свободный стиль и поиск по памяти не смешиваются,
                        поэтому можно спрашивать «а какие сроки?» и «а что ещё?».
                        Последние сообщения показываются сверху, самые старые — снизу.</div>
                </div>
                <div class="row" style="gap:10px;align-items:flex-end;flex-wrap:wrap">
                    <div class="field" style="margin:0;max-width:170px">
                        <label for="a-topk">Фрагментов (topK)</label>
                        <input class="input" id="a-topk" type="number" min="1" max="20" value="8"/>
                    </div>
                    <div class="field temp-field"
                         title="0 — точнее и стабильнее, 2 — свободнее. По умолчанию действует настройка сервера или промпта.">
                        <div class="temp-head">
                            <label for="a-temp">Температура LLM (0–2)</label>
                            <span class="temp-val" id="a-temp-val">0.30</span>
                        </div>
                        <input class="temp-range" id="a-temp" type="range" min="0" max="2" step="0.01"
                               value="0.3" aria-describedby="a-temp-hint"/>
                        <div class="temp-foot">
                            <div class="temp-scope" role="group" aria-label="Область действия температуры">
                                <button class="temp-scope-btn active" type="button" data-temp-scope="session"
                                        aria-pressed="true" title="Температура для всех вопросов текущего диалога">Сессия</button>
                                <button class="temp-scope-btn" type="button" data-temp-scope="question"
                                        aria-pressed="false" title="Температура только для следующего вопроса">Вопрос</button>
                            </div>
                            <span class="temp-hint" id="a-temp-hint">на все вопросы диалога</span>
                        </div>
                    </div>
                    <div class="voice-row">
                        <label class="check" for="a-free">
                            <input type="checkbox" id="a-free"/>
                            <span class="voice-ico" aria-hidden="true">💬</span>
                            <span>Свободный стиль</span>
                        </label>
                        <span class="voice-note">Без поиска по памяти и цитат — для приветствий и общих вопросов</span>
                    </div>
                    <div class="voice-row">
                        <label class="check" for="a-voice">
                            <input type="checkbox" id="a-voice"/>
                            <span class="voice-ico" aria-hidden="true">🔊</span>
                            <span>Озвучивать ответ</span>
                        </label>
                        <span class="voice-note" id="a-voice-note"></span>
                    </div>
                    <div class="spacer"></div>
                    <button class="btn soft" id="a-mic" type="button">🎙️ Вопрос голосом</button>
                    <button class="btn" id="a-go" type="submit">Спросить память</button>
                </div>
                <div class="small muted" id="a-mic-note" style="margin-top:10px"></div>
            </form>
            <div class="small muted mt">Обычный режим ищет по корпоративной памяти (вектор + полнотекст + граф) и ссылается на источники.
                На приветствия и вопросы вроде «как дела» ассистент ответит живо сам, а «Свободный стиль» включает такую беседу для любого вопроса — без поиска и цитат.
                У обычного режима и свободного стиля отдельные сохраняемые контексты; «Новый диалог» очищает только текущий режим.
                Голосовой вопрос распознаётся Whisper и сразу отправляется в память; сама запись вопроса в память не сохраняется.
                Голосовые ответы синтезируются на сервере через Silero TTS и воспроизводятся в браузере.
                Температура LLM (0–2) задаётся ползунком: «Сессия» — для всех вопросов текущего диалога
                (запоминается в браузере отдельно для поиска по памяти и свободного стиля), «Вопрос» — только для следующего вопроса.
                «Новый диалог» сбрасывает температуру сессии к значению сервера.</div>
        </div>
        <div id="a-out" class="mt"></div>`;

    const form = root.querySelector('#a-form');
    const q = root.querySelector('#a-q');
    const topk = root.querySelector('#a-topk');
    const tempInput = root.querySelector('#a-temp');
    const tempValue = root.querySelector('#a-temp-val');
    const tempHint = root.querySelector('#a-temp-hint');
    const tempScopeBtns = [...root.querySelectorAll('[data-temp-scope]')];
    const freeToggle = root.querySelector('#a-free');
    const out = root.querySelector('#a-out');
    const btn = root.querySelector('#a-go');
    const voiceToggle = root.querySelector('#a-voice');
    const voiceNote = root.querySelector('#a-voice-note');
    const micBtn = root.querySelector('#a-mic');
    const micNote = root.querySelector('#a-mic-note');

    const idleLabel = () => (freeToggle.checked ? 'Спросить в свободном стиле' : 'Спросить память');
    freeToggle.addEventListener('change', () => {
        if (busy || clearing || recording || micStarting) {
            freeToggle.checked = activeMode === 'free';
            return;
        }
        stopSpeaking();
        errorMessage = '';
        syncGlobals();
        renderTemperatureControl();
        render();
        loadModeHistory(activeMode, true);
        btn.textContent = idleLabel();
    });

    const supported = AUDIO_SUPPORTED;
    let autoSpeak = supported && readVoicePreference();
    let speaking = false;
    let speakSession = 0;
    let speakBtn = null;
    let currentAudio = null;
    let currentAudioUrl = null;
    let speechController = null;
    let histories = { free: [], memory: [] };
    let responses = { free: null, memory: null };
    let loadedModes = { free: false, memory: false };
    let loadingModes = { free: false, memory: false };
    let loadSeq = { free: 0, memory: 0 };
    let loadPromises = { free: null, memory: null };
    let historyVersions = { free: 0, memory: 0 };
    let activeMode = modeOf(freeToggle.checked);
    let history = histories[activeMode];
    let lastAnswer = '';
    let lastResponse = responses[activeMode];
    let errorMessage = '';
    let busy = false;
    let clearing = false;
    let pending = null;
    let elapsedTimer = null;
    let unmounted = false;

    let serverTemperatures = { ...FALLBACK_TEMPERATURES };
    let tempScope = 'session';
    let questionTemperature = null;
    migrateLegacyTemperature();
    renderTemperatureControl();
    const metaTemperaturePromise = loadMetaTemperature();
    tempScopeBtns.forEach((scopeBtn) => {
        scopeBtn.addEventListener('click', () => {
            if (busy || clearing || recording || micStarting) return;
            setTempScope(scopeBtn.dataset.tempScope);
        });
    });
    tempInput.addEventListener('input', () => {
        const value = parseTemperatureValue(tempInput.value);
        if (!Number.isFinite(value) || value < TEMPERATURE_MIN || value > TEMPERATURE_MAX) return;
        if (tempScope === 'question') {
            questionTemperature = value;
        } else {
            writeStoredSessionTemperature(activeMode, value);
        }
        renderTemperatureControl();
    });

    const hasMediaDevices = !!(navigator.mediaDevices
        && typeof navigator.mediaDevices.getUserMedia === 'function');
    const hasRecorder = hasMediaDevices && typeof window.MediaRecorder !== 'undefined';
    let recorder = null;
    let chunks = [];
    let activeStream = null;
    let recording = false;
    let micStarting = false;
    let recordTimer = null;
    let recordSeconds = 0;
    let cancelRecording = false;

    if (supported) {
        voiceToggle.checked = autoSpeak;
        voiceNote.textContent = 'Русский голос Silero синтезируется на сервере и воспроизводится в браузере.';
    } else {
        voiceToggle.checked = false;
        voiceToggle.disabled = true;
        voiceNote.textContent = 'Озвучивание недоступно: браузер не поддерживает воспроизведение аудио.';
    }

    if (!hasRecorder) {
        micBtn.disabled = true;
        micBtn.textContent = '🎙️ Голос недоступен';
        const secureUrl = `https://${location.hostname}/#/ask`;
        if (!window.isSecureContext) {
            micNote.innerHTML = `<strong>Голосовой вопрос недоступен:</strong> страница открыта по незащищённому
                <strong>HTTP</strong> (${esc(location.origin)}). Браузер разрешает микрофон только по
                <strong>HTTPS</strong> или на <strong>localhost</strong>.
                <a class="btn soft sm" style="margin-left:8px" href="${esc(secureUrl)}">Открыть по HTTPS</a>`;
        } else {
            micNote.innerHTML = `<strong>Голосовой вопрос недоступен.</strong> Браузер не предоставил
                <strong>MediaRecorder</strong> или доступ к <strong>mediaDevices</strong>. Введите вопрос текстом
                или откройте приложение в актуальном Chrome, Edge или Firefox.`;
        }
    } else {
        showMicIdle();
    }

    function modeOf(free) {
        return free ? 'free' : 'memory';
    }

    function normalizeHistory(raw) {
        if (!Array.isArray(raw)) return [];
        return raw
            .filter((m) => m && (m.role === 'user' || m.role === 'assistant')
                && typeof m.content === 'string' && m.content.trim())
            .map((m) => ({
                role: m.role,
                content: m.content.trim().slice(0, MAX_HISTORY_CONTENT_CHARS)
            }))
            .slice(-MAX_UI_HISTORY);
    }

    function syncGlobals() {
        activeMode = modeOf(freeToggle.checked);
        history = histories[activeMode];
        lastResponse = responses[activeMode];
        const lastAssistant = [...history].reverse().find((m) => m.role === 'assistant');
        lastAnswer = lastAssistant ? lastAssistant.content : '';
    }

    function loadModeHistory(mode, force = false) {
        if (loadingModes[mode] && loadPromises[mode]) return loadPromises[mode];
        if (!force && loadedModes[mode]) return Promise.resolve(histories[mode]);
        const seq = ++loadSeq[mode];
        const version = historyVersions[mode];
        loadingModes[mode] = true;
        if (mode === activeMode) render();
        const promise = (async () => {
            try {
                const res = await api.askHistory(mode);
                if (unmounted || seq !== loadSeq[mode]) return;
                if (historyVersions[mode] === version) {
                    histories[mode] = normalizeHistory(res && res.messages);
                }
                loadedModes[mode] = true;
            } catch (e) {
                if (!unmounted && seq === loadSeq[mode] && mode === activeMode) {
                    errorMessage = e.message || 'Не удалось загрузить сохранённый контекст';
                    render();
                }
            } finally {
                if (!unmounted && seq === loadSeq[mode]) {
                    loadingModes[mode] = false;
                    loadPromises[mode] = null;
                    if (mode === activeMode) {
                        syncGlobals();
                        render();
                    }
                }
            }
            return histories[mode];
        })();
        loadPromises[mode] = promise;
        return promise;
    }

    function ensureModeLoaded(mode) {
        if (loadingModes[mode] && loadPromises[mode]) return loadPromises[mode];
        if (loadedModes[mode]) return Promise.resolve(histories[mode]);
        return loadModeHistory(mode);
    }

    function addTurn(mode, question, answer) {
        const list = [...histories[mode]];
        const userContent = String(question || '').trim().slice(0, MAX_HISTORY_CONTENT_CHARS);
        const assistantContent = String(answer || '').trim().slice(0, MAX_HISTORY_CONTENT_CHARS);
        if (userContent) list.push({ role: 'user', content: userContent });
        if (assistantContent) list.push({ role: 'assistant', content: assistantContent });
        histories[mode] = list.slice(-MAX_UI_HISTORY);
        historyVersions[mode]++;
        loadedModes[mode] = true;
        if (mode === activeMode) syncGlobals();
    }

    function readVoicePreference() {
        try {
            return localStorage.getItem(VOICE_KEY) !== '0';
        } catch {
            return true;
        }
    }

    function writeVoicePreference(enabled) {
        try {
            localStorage.setItem(VOICE_KEY, enabled ? '1' : '0');
        } catch { /* localStorage может быть недоступен */ }
    }

    function temperatureSessionKey(mode) {
        return TEMPERATURE_SESSION_PREFIX + mode;
    }

    function readStoredSessionTemperature(mode) {
        try {
            const raw = localStorage.getItem(temperatureSessionKey(mode));
            if (raw === null || raw === '') return null;
            const value = parseTemperatureValue(raw);
            return Number.isFinite(value) && value >= TEMPERATURE_MIN && value <= TEMPERATURE_MAX ? value : null;
        } catch {
            return null;
        }
    }

    function writeStoredSessionTemperature(mode, value) {
        try {
            localStorage.setItem(temperatureSessionKey(mode), String(value));
        } catch { /* localStorage может быть недоступен */ }
    }

    function clearStoredSessionTemperature(mode) {
        try {
            localStorage.removeItem(temperatureSessionKey(mode));
        } catch { /* localStorage может быть недоступен */ }
    }

    function migrateLegacyTemperature() {
        try {
            const raw = localStorage.getItem(LEGACY_TEMPERATURE_KEY);
            if (raw === null) return;
            const value = parseTemperatureValue(raw);
            if (Number.isFinite(value) && value >= TEMPERATURE_MIN && value <= TEMPERATURE_MAX) {
                ['memory', 'free'].forEach((mode) => {
                    if (readStoredSessionTemperature(mode) === null) {
                        writeStoredSessionTemperature(mode, value);
                    }
                });
            }
            localStorage.removeItem(LEGACY_TEMPERATURE_KEY);
        } catch { /* localStorage может быть недоступен */ }
    }

    function currentSessionTemperature(mode = activeMode) {
        const stored = readStoredSessionTemperature(mode);
        if (stored !== null) return stored;
        const fallback = serverTemperatures[mode];
        return Number.isFinite(fallback) ? fallback : FALLBACK_TEMPERATURES.memory;
    }

    function updateTemperatureScopeUI() {
        tempScopeBtns.forEach((scopeBtn) => {
            const isActive = scopeBtn.dataset.tempScope === tempScope;
            scopeBtn.classList.toggle('active', isActive);
            scopeBtn.setAttribute('aria-pressed', isActive ? 'true' : 'false');
        });
        tempHint.textContent = tempScope === 'question'
            ? 'только для следующего вопроса'
            : 'на все вопросы диалога';
    }

    function renderTemperatureControl() {
        const displayed = tempScope === 'question' && questionTemperature !== null
            ? questionTemperature
            : currentSessionTemperature();
        const value = Number(displayed);
        tempInput.value = String(value);
        tempValue.textContent = formatTemperature(value);
        const pct = ((value - TEMPERATURE_MIN) / (TEMPERATURE_MAX - TEMPERATURE_MIN)) * 100;
        tempInput.style.setProperty('--pct', Math.max(0, Math.min(100, pct)).toFixed(1) + '%');
        updateTemperatureScopeUI();
    }

    function setTempScope(scope) {
        if (scope !== 'session' && scope !== 'question') return;
        if (scope === tempScope) return;
        tempScope = scope;
        questionTemperature = null;
        renderTemperatureControl();
    }

    function consumeQuestionTemperature() {
        if (tempScope !== 'question') return;
        tempScope = 'session';
        questionTemperature = null;
        renderTemperatureControl();
    }

    function loadMetaTemperature() {
        return api.meta().then((meta) => {
            if (unmounted) return;
            const info = meta && meta.llm && meta.llm.temperature;
            if (!info) return;
            const memory = Number(info.memory);
            const free = Number(info.free);
            if (Number.isFinite(memory) && memory >= TEMPERATURE_MIN && memory <= TEMPERATURE_MAX) {
                serverTemperatures.memory = memory;
            }
            if (Number.isFinite(free) && free >= TEMPERATURE_MIN && free <= TEMPERATURE_MAX) {
                serverTemperatures.free = free;
            }
            renderTemperatureControl();
        }).catch(() => { /* остаются значения промптов по умолчанию */ });
    }

    async function resolveTemperature() {
        if (readStoredSessionTemperature(activeMode) === null) {
            await metaTemperaturePromise;
            if (!unmounted) renderTemperatureControl();
        }
        const value = tempScope === 'question' && questionTemperature !== null
            ? questionTemperature
            : currentSessionTemperature();
        if (!Number.isFinite(value) || value < TEMPERATURE_MIN || value > TEMPERATURE_MAX) {
            toast('Температура LLM должна быть числом от 0 до 2', 'err');
            tempInput.focus();
            return null;
        }
        return value;
    }

    function setSpeaking(active) {
        speaking = active;
        if (speakBtn) {
            speakBtn.textContent = active ? '⏹ Остановить' : '🔊 Озвучить';
            speakBtn.classList.toggle('speaking', active);
        }
    }

    function cleanupAudio() {
        if (currentAudio) {
            try { currentAudio.pause(); } catch { /* ignore */ }
            currentAudio = null;
        }
        if (currentAudioUrl) {
            try { URL.revokeObjectURL(currentAudioUrl); } catch { /* ignore */ }
            currentAudioUrl = null;
        }
    }

    function stopSpeaking() {
        speakSession++;
        if (speechController) {
            try { speechController.abort(); } catch { /* ignore */ }
            speechController = null;
        }
        cleanupAudio();
        setSpeaking(false);
    }

    function speak(raw) {
        if (!supported) {
            toast('Браузер не поддерживает воспроизведение аудио', 'err');
            return;
        }
        const full = speechText(raw);
        if (!full) return;
        const text = full.length > MAX_SPEECH_CHARS
            ? full.slice(0, MAX_SPEECH_CHARS).replace(/\s+\S*$/, '')
            : full;
        if (!text) return;
        const sessionId = ++speakSession;
        if (speechController) {
            try { speechController.abort(); } catch { /* ignore */ }
        }
        cleanupAudio();
        const controller = typeof AbortController !== 'undefined' ? new AbortController() : null;
        speechController = controller;
        setSpeaking(true);

        (async () => {
            try {
                const res = await api.speech(text, controller ? controller.signal : undefined);
                if (sessionId !== speakSession) return;
                if (!res.blob || !res.blob.size) throw new Error('пустой аудиофайл');
                const url = URL.createObjectURL(res.blob);
                const audio = new Audio(url);
                currentAudio = audio;
                currentAudioUrl = url;
                const finish = () => {
                    if (sessionId !== speakSession) return;
                    speechController = null;
                    cleanupAudio();
                    setSpeaking(false);
                };
                audio.onended = finish;
                audio.onerror = () => {
                    if (sessionId !== speakSession) return;
                    toast('Не удалось воспроизвести озвучку ответа', 'err');
                    finish();
                };
                await audio.play();
            } catch (e) {
                if (sessionId !== speakSession || (e && e.name === 'AbortError')) return;
                speechController = null;
                cleanupAudio();
                setSpeaking(false);
                const reason = e && e.message ? e.message : 'ошибка синтеза речи';
                toast('Не удалось озвучить ответ: ' + reason, 'err');
            }
        })();
    }

    voiceToggle.addEventListener('change', () => {
        autoSpeak = voiceToggle.checked;
        writeVoicePreference(autoSpeak);
        if (!autoSpeak) {
            stopSpeaking();
        } else if (lastAnswer && !speaking) {
            speak(lastAnswer);
        }
    });

    out.addEventListener('click', (e) => {
        if (e.target.closest('#a-clear')) {
            clearDialog();
            return;
        }
        if (e.target.closest('#a-speak')) {
            if (speaking) stopSpeaking();
            else speak(lastAnswer);
        }
    });

    async function clearDialog() {
        if (recording || busy || clearing) return;
        const mode = activeMode;
        stopSpeaking();
        clearing = true;
        errorMessage = '';
        syncControls();
        render();
        try {
            await api.clearAskHistory(mode);
            histories[mode] = [];
            responses[mode] = null;
            historyVersions[mode]++;
            loadedModes[mode] = true;
            clearStoredSessionTemperature(mode);
            if (mode === activeMode) {
                tempScope = 'session';
                questionTemperature = null;
                syncGlobals();
                renderTemperatureControl();
            }
            q.focus();
        } catch (e) {
            errorMessage = e.message || 'Не удалось очистить контекст диалога';
            toast(errorMessage, 'err');
        } finally {
            clearing = false;
            syncControls();
            if (!unmounted) render();
        }
    }

    function showMicIdle() {
        if (!hasRecorder || recording || busy) return;
        micNote.textContent = `Нажмите «Вопрос голосом», задайте вопрос вслух и остановите запись — до ${MAX_RECORD_SECONDS} с. `
            + 'Речь распознается Whisper, вопрос сразу уйдёт в память.';
    }

    function fmtRecordTime(total) {
        const seconds = Math.max(0, Math.floor(total));
        const mm = String(Math.floor(seconds / 60)).padStart(2, '0');
        const ss = String(seconds % 60).padStart(2, '0');
        return `${mm}:${ss}`;
    }

    function syncControls() {
        btn.disabled = busy || clearing || recording || micStarting;
        micBtn.disabled = !hasRecorder || busy || clearing || micStarting;
        freeToggle.disabled = busy || clearing || recording || micStarting;
        tempInput.disabled = busy || clearing || recording || micStarting;
        tempScopeBtns.forEach((scopeBtn) => {
            scopeBtn.disabled = busy || clearing || recording || micStarting;
        });
        if (!busy && !clearing && !recording && !micStarting) {
            btn.textContent = idleLabel();
        }
        if (!hasRecorder) return;
        if (recording) {
            micBtn.textContent = `⏹ Остановить и спросить · ${fmtRecordTime(recordSeconds)}`;
            micBtn.classList.add('danger');
        } else if (micStarting) {
            micBtn.textContent = '⏳ Включаем микрофон…';
            micBtn.classList.remove('danger');
        } else {
            micBtn.textContent = busy ? '⏳ Подождите…' : '🎙️ Вопрос голосом';
            micBtn.classList.remove('danger');
        }
    }

    function startBusy(kind, question, label) {
        busy = true;
        pending = { kind, question: question || '', label };
        errorMessage = '';
        clearInterval(elapsedTimer);
        const startedAt = Date.now();
        elapsedTimer = setInterval(() => {
            const seconds = Math.max(0, Math.floor((Date.now() - startedAt) / 1000));
            const elapsed = out.querySelector('#a-elapsed');
            if (elapsed) elapsed.textContent = `${seconds} с`;
            if (pending && pending.kind === 'text') {
                btn.innerHTML = `<span class="spinner sm"></span> Думаем… ${seconds} с`;
            }
            if (pending && pending.kind === 'voice' && hasRecorder) {
                micNote.innerHTML = `<span class="spinner sm"></span> ${esc(pending.label)} ${seconds} с`;
            }
        }, 1000);
        syncControls();
        if (kind === 'voice' && hasRecorder) {
            micNote.innerHTML = `<span class="spinner sm"></span> ${esc(label)} 0 с`;
        }
        render();
    }

    function finishBusy() {
        clearInterval(elapsedTimer);
        elapsedTimer = null;
        busy = false;
        pending = null;
        syncControls();
        if (hasRecorder) showMicIdle();
    }

    async function runTyped() {
        if (busy || clearing || recording || micStarting) return;
        const question = q.value.trim();
        const requestMode = modeOf(freeToggle.checked);
        const freeStyle = requestMode === 'free';
        if (!question) {
            toast('Введите вопрос', 'err');
            return;
        }
        const temperature = await resolveTemperature();
        if (temperature === null) return;
        const limit = Number(topk.value) || 8;
        stopSpeaking();
        startBusy('text', question,
            freeStyle ? 'Готовим свободный ответ…' : 'Ищем по памяти и готовим ответ…');
        try {
            await ensureModeLoaded(requestMode);
            const res = await api.ask(question, limit, freeStyle, [], temperature);
            const recognized = String(res.question || question).trim() || question;
            const answer = res.answer || '';
            responses[requestMode] = res;
            addTurn(requestMode, recognized, answer);
            consumeQuestionTemperature();
            q.value = '';
            finishBusy();
            render();
            if (autoSpeak && answer) speak(answer);
        } catch (e) {
            finishBusy();
            errorMessage = e.message || 'Не удалось получить ответ';
            render();
            toast(errorMessage, 'err');
        }
    }

    async function askVoice(file) {
        const temperature = await resolveTemperature();
        if (temperature === null) {
            syncControls();
            showMicIdle();
            return;
        }
        const limit = Number(topk.value) || 8;
        const requestMode = modeOf(freeToggle.checked);
        const freeStyle = requestMode === 'free';
        stopSpeaking();
        startBusy('voice', '', 'Распознаём речь и ищем ответ…');
        try {
            await ensureModeLoaded(requestMode);
            const res = await api.askVoice(file, limit, freeStyle, [], temperature);
            const transcript = String(res.question || '').trim() || 'Голосовой вопрос';
            const answer = res.answer || '';
            responses[requestMode] = res;
            addTurn(requestMode, transcript, answer);
            consumeQuestionTemperature();
            q.value = transcript;
            finishBusy();
            render();
            if (autoSpeak && answer) speak(answer);
        } catch (e) {
            finishBusy();
            errorMessage = e.message || 'Не удалось распознать голосовой вопрос';
            render();
            toast(errorMessage, 'err');
        }
    }

    function releaseStream() {
        if (activeStream) {
            try { activeStream.getTracks().forEach((t) => t.stop()); } catch { /* ignore */ }
            activeStream = null;
        }
    }

    function stopRecording() {
        if (recorder && recorder.state === 'recording') {
            try { recorder.stop(); } catch { /* onstop или cleanup */ }
        }
    }

    function startRecording() {
        if (!hasRecorder || busy || clearing || recording || micStarting) return;
        errorMessage = '';
        micStarting = true;
        syncControls();
        (async () => {
            try {
                activeStream = await navigator.mediaDevices.getUserMedia({ audio: true });
            } catch (e) {
                micStarting = false;
                syncControls();
                const reason = e && (e.name === 'NotAllowedError'
                    ? 'разрешение на микрофон не выдано'
                    : (e.message || e.name)) || 'неизвестная ошибка';
                toast('Не удалось включить микрофон: ' + reason, 'err');
                micNote.textContent = 'Микрофон недоступен: ' + reason;
                return;
            }
            micStarting = false;
            if (unmounted) {
                releaseStream();
                syncControls();
                return;
            }
            let mime = '';
            const variants = ['audio/webm;codecs=opus', 'audio/webm', 'audio/ogg;codecs=opus', 'audio/mp4'];
            try {
                if (typeof MediaRecorder.isTypeSupported === 'function') {
                    mime = variants.find((type) => MediaRecorder.isTypeSupported(type)) || '';
                }
            } catch { /* ignore */ }
            let current;
            try {
                current = new MediaRecorder(activeStream, mime ? { mimeType: mime } : undefined);
            } catch (e) {
                releaseStream();
                toast('Не удалось начать запись: ' + (e.message || e.name), 'err');
                return;
            }
            recorder = current;
            chunks = [];
            cancelRecording = false;
            current.ondataavailable = (event) => {
                if (event.data && event.data.size) chunks.push(event.data);
            };
            current.onerror = () => {
                toast('Ошибка записи звука', 'err');
            };
            current.onstop = () => {
                clearInterval(recordTimer);
                recordTimer = null;
                recording = false;
                releaseStream();
                const blob = new Blob(chunks, { type: current.mimeType || mime || 'audio/webm' });
                chunks = [];
                recorder = null;
                if (unmounted || cancelRecording) {
                    syncControls();
                    return;
                }
                if (!blob.size) {
                    syncControls();
                    showMicIdle();
                    toast('Запись пустая — попробуйте ещё раз', 'err');
                    return;
                }
                const type = blob.type || 'audio/webm';
                const ext = /ogg/i.test(type) ? 'ogg' : (/mp4|m4a/i.test(type) ? 'm4a' : 'webm');
                const file = new File([blob], `question.${ext}`, { type });
                syncControls();
                askVoice(file);
            };
            recording = true;
            recordSeconds = 0;
            current.start();
            micNote.innerHTML = `<span class="rec-dot live" style="display:inline-block;vertical-align:-2px;margin-right:6px"></span>
                Идёт запись… Говорите вопрос, затем нажмите «Остановить и спросить».`;
            clearInterval(recordTimer);
            recordTimer = setInterval(() => {
                recordSeconds++;
                syncControls();
                if (recordSeconds >= MAX_RECORD_SECONDS) {
                    stopRecording();
                }
            }, 1000);
            syncControls();
        })();
    }

    micBtn.addEventListener('click', () => {
        if (recording) stopRecording();
        else startRecording();
    });

    form.addEventListener('submit', (e) => {
        e.preventDefault();
        runTyped();
    });
    bindFormEnter(form);

    function render() {
        const errorHtml = errorMessage ? `<div class="notice err">${esc(errorMessage)}</div>` : '';
        if (!history.length && !lastResponse && !pending) {
            if (loadingModes[activeMode]) {
                out.innerHTML = errorHtml + `<div class="card">
                    <div class="card-head">
                        <h3>Диалог</h3>
                        ${badge(activeMode === 'free' ? 'контекст: свободный стиль' : 'контекст: поиск по памяти', 'brand')}
                        <div class="spacer"></div>
                        <span class="small muted"><span class="spinner sm"></span> Загружаем сохранённый контекст…</span>
                    </div>
                </div>`;
            } else {
                out.innerHTML = errorHtml + emptyState('💬', 'Задайте вопрос',
                    'Память ответит по загруженным документам, заметкам, аудио и видео и покажет цитаты. '
                    + 'Можно задать вопрос голосом или включить «Озвучивать ответ».');
            }
            speakBtn = null;
            return;
        }

        const lastHistoryMessage = history[history.length - 1];
        const latestAssistant = !pending && lastHistoryMessage && lastHistoryMessage.role === 'assistant'
            ? lastHistoryMessage : null;
        const ordered = newestFirst(history);
        const items = ordered.map((message) => {
            const isUser = message.role === 'user';
            const isLatestAssistant = !isUser && !pending && message === latestAssistant;
            const content = esc(message.content).replaceAll('\n', '<br/>');
            return `
                <div class="chat-msg ${isUser ? 'user' : 'assistant'}">
                    <div class="chat-role">${isUser ? 'Вы' : 'Ассистент'}</div>
                    <div class="chat-bubble${isUser ? '' : ' answer-text'}">${content}</div>
                    ${isLatestAssistant ? renderLatestMeta(lastResponse, supported) : ''}
                </div>`;
        }).join('');

        const thinking = pending ? `
            <div class="chat-msg assistant">
                <div class="chat-role">Ассистент</div>
                <div class="chat-bubble"><span class="spinner sm"></span>
                    ${esc(pending.label)} <span id="a-elapsed">0 с</span></div>
            </div>` : '';
        const pendingQuestion = pending && pending.question ? `
            <div class="chat-msg user">
                <div class="chat-role">Вы</div>
                <div class="chat-bubble">${esc(pending.question).replaceAll('\n', '<br/>')}</div>
            </div>` : '';
        const pendingItems = pending ? `${pendingQuestion}${thinking}` : '';

        const userTurns = history.filter((m) => m.role === 'user').length;
        out.innerHTML = `${errorHtml}
            <div class="card">
                <div class="card-head">
                    <h3>Диалог</h3>
                    <span class="badge">${userTurns} ${plural(userTurns, ['вопрос', 'вопроса', 'вопросов'])}</span>
                    ${badge(activeMode === 'free' ? 'контекст: свободный стиль' : 'контекст: поиск по памяти', 'brand')}
                    ${loadingModes[activeMode] ? '<span class="small muted"><span class="spinner sm"></span> обновляем…</span>' : ''}
                    <div class="spacer"></div>
                    <button class="btn ghost sm" id="a-clear" type="button" ${(busy || clearing || recording) ? 'disabled' : ''}>Новый диалог</button>
                </div>
                <div class="chat-log">${pendingItems}${items}</div>
            </div>
            ${!pending ? renderLatestDetails(lastResponse) : ''}`;
        speakBtn = out.querySelector('#a-speak');
    }

    syncGlobals();
    render();
    loadModeHistory(activeMode, true);

    const initialQuestion = new URLSearchParams(location.hash.split('?')[1] || '').get('q') || '';
    if (initialQuestion) {
        q.value = initialQuestion;
        runTyped();
    }

    return () => {
        unmounted = true;
        cancelRecording = true;
        clearInterval(elapsedTimer);
        clearInterval(recordTimer);
        stopSpeaking();
        if (recorder && recorder.state === 'recording') {
            try { recorder.stop(); } catch { /* ignore */ }
        }
        releaseStream();
    };
}

function newestFirst(messages) {
    return [...messages].reverse();
}

function parseTemperatureValue(raw) {
    const text = String(raw ?? '').trim().replace(',', '.');
    return text ? Number(text) : NaN;
}

function formatTemperature(value) {
    const number = Number(value);
    return Number.isFinite(number) ? number.toFixed(2) : '';
}

function plural(count, forms) {
    const n = Math.abs(Number(count) || 0) % 100;
    const n1 = n % 10;
    if (n > 10 && n < 20) return forms[2];
    if (n1 > 1 && n1 < 5) return forms[1];
    if (n1 === 1) return forms[0];
    return forms[2];
}

function renderLatestMeta(res, voiceSupported) {
    if (!res) {
        return `<div class="chat-meta">
            <span class="small muted">ответ из истории диалога</span>
            <div class="spacer"></div>
            ${voiceSupported ? `<button class="btn soft sm voice-btn" id="a-speak" type="button">🔊 Озвучить</button>` : ''}
        </div>`;
    }
    const diag = res.diagnostics || {};
    const free = diag.mode === 'free' || diag.freeStyle === true;
    const historyUsed = Number(diag.historyMessages || 0);
    const sourceInfo = free
        ? 'Свободный ответ без поиска по памяти и цитат'
        : `Источников: ${(res.citations || []).length}`
            + (diag.retrieved != null ? ' · найдено фрагментов: ' + esc(diag.retrieved) : '');
    return `<div class="chat-meta">
            ${free ? badge('свободный стиль', 'brand') : badge('ответ по памяти', 'ok')}
            ${res.deterministic ? badge('детерминированный ответ', '') : badge('LLM', 'brand')}
            ${res.model ? `<span class="small muted mono">${esc(res.model)}</span>` : ''}
            ${diag.temperature != null ? badge('t° ' + formatTemperature(diag.temperature), '') : ''}
            ${historyUsed > 0 ? badge('контекст: ' + historyUsed, '') : ''}
            ${diag.input === 'voice' ? badge('голосовой вопрос', 'audio') : ''}
            <div class="spacer"></div>
            ${voiceSupported ? `<button class="btn soft sm voice-btn" id="a-speak" type="button">🔊 Озвучить</button>` : ''}
        </div>
        <div class="small muted" style="margin-top:5px">${sourceInfo}</div>`;
}

function renderLatestDetails(res) {
    if (!res) return '';
    const citations = res.citations || [];
    return `
        ${citations.length ? `<div class="card mt">
            <div class="card-head"><h3>Цитаты и источники</h3><div class="spacer"></div>
                <span class="small muted">клик по номеру — переход к поиску</span></div>
            <div class="grid" style="gap:12px">
                ${citations.map((c) => `
                    <div class="card" style="box-shadow:none;background:var(--panel-2)">
                        <div class="card-head" style="margin-bottom:6px">
                            <span class="pill">[${esc(c.index)}]</span>
                            ${badge(TYPE_LABELS[c.itemType] || c.itemType || 'Фрагмент', 'brand')}
                            <strong>${esc(truncate(c.title || c.sourceId || 'Фрагмент', 90))}</strong>
                            <div class="spacer"></div>
                            <span class="badge ok">${Math.round((c.score || 0) * 100)}%</span>
                        </div>
                        ${c.quote ? `<blockquote class="cite-quote">${esc(truncate(c.quote, 320))}</blockquote>` : ''}
                        ${!c.quote && c.text ? `<div class="pre small">${esc(truncate(c.text, 360))}</div>` : ''}
                        <div class="small muted mt">
                            источник: <span class="mono">${esc(c.sourceId || '—')}</span>
                            ${c.locator ? ' · место: <span class="mono">' + esc(c.locator) + '</span>' : ''}
                            ${c.contentId ? ` · <a href="#/search?q=${encodeURIComponent(c.sourceId || c.contentId)}">найти в памяти</a>` : ''}
                        </div>
                    </div>`).join('')}
            </div>
        </div>` : ''}
        ${res.diagnostics && Object.keys(res.diagnostics).length ? `
            <details class="mt small muted"><summary style="cursor:pointer">Диагностика ответа</summary>
                <pre class="mono" style="white-space:pre-wrap">${esc(JSON.stringify(res.diagnostics, null, 2))}</pre>
            </details>` : ''}`;
}

// Убирает разметку и номера цитат, чтобы синтезатор не читал «[1]» и Markdown.
function speechText(value) {
    return String(value || '')
        .replace(/```[\s\S]*?```/g, ' ')
        .replace(/`([^`]+)`/g, '$1')
        .replace(/[*_#>|]+/g, ' ')
        .replace(/\[(\d+)\]/g, '')
        .replace(/https?:\/\/\S+/gi, ' ')
        .replace(/[•·–—]/g, ' ')
        .replace(/\s+/g, ' ')
        .trim();
}


