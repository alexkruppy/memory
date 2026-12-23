import { api } from '../api.js';
import { esc, badge, emptyState, spinner, toast, truncate, bindFormEnter } from '../ui.js';

const TYPE_LABELS = { ENTITY: 'Сущность', FACT: 'Факт', RELATION: 'Связь', CONTENT: 'Материал' };
const VOICE_KEY = 'memory.voice.auto';
const SYNTH = ('speechSynthesis' in window && typeof SpeechSynthesisUtterance !== 'undefined')
    ? window.speechSynthesis
    : null;

export async function mountAsk(root) {
    root.innerHTML = `
        <div class="card">
            <div class="card-head">
                <h3>Вопрос к корпоративной памяти</h3>
                <div class="spacer"></div>
                <span class="badge brand">цитаты и свободный стиль</span>
            </div>
            <form id="a-form">
                <div class="field">
                    <label for="a-q">Что вы хотите узнать?</label>
                    <textarea class="textarea" id="a-q" style="min-height:92px"
                        placeholder="Например: «Привет, как дела?» или «Какие условия оплаты согласованы с ООО «Ромашка»?»"></textarea>
                    <div class="small muted" style="margin-top:5px">Enter — отправить, Shift+Enter — новая строка.</div>
                </div>
                <div class="row" style="gap:10px;align-items:flex-end;flex-wrap:wrap">
                    <div class="field" style="margin:0;max-width:170px">
                        <label for="a-topk">Фрагментов (topK)</label>
                        <input class="input" id="a-topk" type="number" min="1" max="20" value="8"/>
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
                    <button class="btn" id="a-go" type="submit">Спросить память</button>
                </div>
            </form>
            <div class="small muted mt">Обычный режим ищет по корпоративной памяти (вектор + полнотекст + граф) и ссылается на источники.
                На приветствия и вопросы вроде «как дела» ассистент ответит живо сам, а «Свободный стиль» включает такую беседу для любого вопроса — без поиска и цитат.
                Голосовые ответы синтезируются прямо в браузере через Web Speech API.</div>
        </div>
        <div id="a-out" class="mt"></div>`;

    const form = root.querySelector('#a-form');
    const q = root.querySelector('#a-q');
    const topk = root.querySelector('#a-topk');
    const freeToggle = root.querySelector('#a-free');
    const out = root.querySelector('#a-out');
    const btn = root.querySelector('#a-go');
    const voiceToggle = root.querySelector('#a-voice');
    const voiceNote = root.querySelector('#a-voice-note');

    const idleLabel = () => (freeToggle.checked ? 'Спросить в свободном стиле' : 'Спросить память');
    freeToggle.addEventListener('change', () => {
        if (!btn.disabled) btn.textContent = idleLabel();
    });

    const supported = !!SYNTH;
    let autoSpeak = supported && readVoicePreference();
    let selectedVoice = null;
    let speaking = false;
    let speakSession = 0;
    let speakBtn = null;
    let lastAnswer = '';

    if (supported) {
        voiceToggle.checked = autoSpeak;
        voiceNote.textContent = 'Используется встроенный голос браузера. Для русского произношения нужен русский голос в системе.';
        loadVoices();
        if ('onvoiceschanged' in SYNTH) {
            SYNTH.onvoiceschanged = loadVoices;
        }
    } else {
        voiceToggle.checked = false;
        voiceToggle.disabled = true;
        voiceNote.textContent = 'Озвучивание недоступно: браузер не поддерживает Web Speech API.';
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

    function loadVoices() {
        if (!SYNTH) return;
        const voices = SYNTH.getVoices() || [];
        const ru = voices.filter((v) => /^ru([-_]|$)/i.test(v.lang || '') || /russian|русск/i.test(v.name || ''));
        selectedVoice = ru.find((v) => /Irina|Svetlana|Milena|Dmitry|Yuri|Microsoft|Google/i.test(v.name || ''))
            || ru[0]
            || null;
    }

    function setSpeaking(active) {
        speaking = active;
        if (speakBtn) {
            speakBtn.textContent = active ? '⏹ Остановить' : '🔊 Озвучить';
            speakBtn.classList.toggle('speaking', active);
        }
    }

    function stopSpeaking() {
        speakSession++;
        if (SYNTH) {
            try { SYNTH.cancel(); } catch { /* ignore */ }
        }
        setSpeaking(false);
    }

    function speak(raw) {
        if (!supported || !SYNTH) {
            toast('Браузер не поддерживает синтез речи', 'err');
            return;
        }
        const text = speechText(raw);
        if (!text) return;
        loadVoices();
        const session = ++speakSession;
        try { SYNTH.cancel(); } catch { /* ignore */ }
        setSpeaking(true);

        const chunks = splitForSpeech(text);
        let index = 0;
        const next = () => {
            if (session !== speakSession) return;
            if (index >= chunks.length) {
                setSpeaking(false);
                return;
            }
            const utterance = new SpeechSynthesisUtterance(chunks[index++]);
            if (selectedVoice) utterance.voice = selectedVoice;
            utterance.lang = selectedVoice && selectedVoice.lang ? selectedVoice.lang : 'ru-RU';
            utterance.rate = 0.96;
            utterance.pitch = 1;
            utterance.volume = 1;
            utterance.onend = () => {
                if (session === speakSession) next();
            };
            utterance.onerror = (event) => {
                if (session !== speakSession) return;
                const code = event && event.error ? event.error : '';
                if (code && code !== 'interrupted' && code !== 'canceled') {
                    toast('Не удалось озвучить ответ: ' + code, 'err');
                }
                setSpeaking(false);
            };
            try {
                SYNTH.speak(utterance);
            } catch {
                setSpeaking(false);
                toast('Ошибка синтеза речи', 'err');
            }
        };
        // Небольшая задержка помогает Chrome после cancel() не «проглатывать» первую фразу.
        setTimeout(next, 60);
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

    async function run() {
        if (btn.disabled) return;
        const question = q.value.trim();
        const freeStyle = freeToggle.checked;
        if (!question) {
            toast('Введите вопрос', 'err');
            return;
        }
        btn.disabled = true;
        stopSpeaking();
        lastAnswer = '';
        const startedAt = Date.now();
        let elapsedTimer = null;
        const showElapsed = () => {
            const seconds = Math.max(0, Math.floor((Date.now() - startedAt) / 1000));
            btn.innerHTML = `<span class="spinner sm"></span> Думаем… ${seconds} с`;
        };
        showElapsed();
        elapsedTimer = setInterval(showElapsed, 1000);
        out.innerHTML = spinner(freeStyle ? 'Готовим свободный ответ…' : 'Ищем по памяти и готовим ответ…');
        try {
            const res = await api.ask(question, Number(topk.value) || 8, freeStyle);
            lastAnswer = res.answer || '';
            out.innerHTML = renderAnswer(res, supported);
            speakBtn = out.querySelector('#a-speak');
            if (speakBtn) {
                speakBtn.addEventListener('click', () => {
                    if (speaking) stopSpeaking();
                    else speak(lastAnswer);
                });
            }
            if (autoSpeak && lastAnswer) speak(lastAnswer);
        } catch (e) {
            out.innerHTML = `<div class="notice err">${esc(e.message)}</div>`;
        } finally {
            clearInterval(elapsedTimer);
            btn.disabled = false;
            btn.textContent = idleLabel();
        }
    }

    form.addEventListener('submit', (e) => {
        e.preventDefault();
        run();
    });
    bindFormEnter(form);

    const initialQuestion = new URLSearchParams(location.hash.split('?')[1] || '').get('q') || '';
    if (initialQuestion) {
        q.value = initialQuestion;
        run();
    } else {
        out.innerHTML = emptyState('💬', 'Задайте вопрос', 'Память ответит по загруженным документам, заметкам, аудио и видео и покажет цитаты. Включите «Озвучивать ответ», чтобы услышать голосовой ответ.');
    }

    return () => {
        stopSpeaking();
        if (SYNTH && SYNTH.onvoiceschanged === loadVoices) {
            SYNTH.onvoiceschanged = null;
        }
    };
}

function renderAnswer(res, voiceSupported) {
    const citations = res.citations || [];
    const diag = res.diagnostics || {};
    const free = diag.mode === 'free' || diag.freeStyle === true;
    const answer = esc(res.answer || '').replaceAll('\n', '<br/>');
    const modeBadge = free ? badge('свободный стиль', 'brand') : badge('ответ по памяти', 'ok');
    const meta = `${modeBadge} ${res.deterministic
        ? badge('детерминированный ответ', '')
        : badge('LLM', 'brand')}`;
    const sourceInfo = free
        ? 'Свободный ответ без поиска по памяти и цитат'
        : `Источников: ${citations.length}${diag.retrieved != null ? ' · найдено фрагментов: ' + esc(diag.retrieved) : ''}`;
    return `
        <div class="card">
            <div class="card-head">
                <h3>Ответ</h3>
                <div class="spacer"></div>
                ${voiceSupported ? `<button class="btn soft sm voice-btn" id="a-speak" type="button">🔊 Озвучить</button>` : ''}
                ${meta}
                ${res.model ? `<span class="small muted mono">${esc(res.model)}</span>` : ''}
            </div>
            <div class="pre answer-text">${answer}</div>
            <div class="small muted mt">${sourceInfo}
                ${voiceSupported ? ' · голос: синтез речи браузера' : ''}</div>
        </div>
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

function splitForSpeech(text, limit = 220) {
    const sentences = text.match(/[^.!?…]+[.!?…]*/g) || [text];
    const chunks = [];
    let chunk = '';
    for (const rawSentence of sentences) {
        const sentence = rawSentence.trim();
        if (!sentence) continue;
        if (sentence.length > limit) {
            if (chunk) {
                chunks.push(chunk);
                chunk = '';
            }
            let rest = sentence;
            while (rest.length > limit) {
                let cut = rest.lastIndexOf(' ', limit);
                if (cut < Math.floor(limit * 0.5)) cut = limit;
                chunks.push(rest.slice(0, cut).trim());
                rest = rest.slice(cut).trim();
            }
            if (rest) chunk = rest;
            continue;
        }
        if ((chunk + ' ' + sentence).trim().length > limit) {
            if (chunk) chunks.push(chunk);
            chunk = sentence;
        } else {
            chunk = (chunk + ' ' + sentence).trim();
        }
    }
    if (chunk) chunks.push(chunk);
    return chunks;
}
