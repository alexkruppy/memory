import { api } from '../api.js';
import { esc, badge, toast, el, fmtDateTime, bindFormEnter } from '../ui.js';

const STEP_LABELS = {
    INGEST: 'Приём', INTERPRET: 'Извлечение', PERSIST: 'Сохранение',
    INDEX: 'Индексация', RETRIEVE: 'Поиск', DRAFT: 'Черновик'
};

const SUMMARY_LABELS = {
    entities: 'Сущностей', facts: 'Фактов', relations: 'Связей',
    persistedEntities: 'Сохранено сущностей', persistedFacts: 'Сохранено фактов',
    persistedRelations: 'Сохранено связей', indexedItems: 'Проиндексировано',
    embeddingModel: 'Модель эмбеддингов', model: 'Модель', warnings: 'Предупреждения'
};

export async function mountIngest(root) {
    root.innerHTML = `
        <div class="tabs" id="tabs">
            <button data-tab="text" class="active">📝 Текст</button>
            <button data-tab="document">📎 Документ</button>
            <button data-tab="voice">🎙️ Голос</button>
            <button data-tab="video">🎬 Видео</button>
        </div>
        <div class="card mt" id="panel"></div>
        <div id="result" class="mt"></div>`;

    const tabs = root.querySelector('#tabs');
    const panel = root.querySelector('#panel');
    const result = root.querySelector('#result');
    let cleanup = null;

    const PANELS = { text: textPanel, document: documentPanel, voice: voicePanel, video: videoPanel };

    async function show(tab) {
        if (typeof cleanup === 'function') {
            try { cleanup(); } catch { /* ignore */ }
            cleanup = null;
        }
        result.innerHTML = '';
        panel.innerHTML = PANELS[tab]();
        cleanup = bindPanel(panel, tab, result);
    }

    tabs.addEventListener('click', (e) => {
        const btn = e.target.closest('button[data-tab]');
        if (!btn) return;
        tabs.querySelectorAll('button').forEach((b) => b.classList.toggle('active', b === btn));
        show(btn.dataset.tab);
    });

    await show('text');

    return () => {
        if (typeof cleanup === 'function') {
            try { cleanup(); } catch { /* ignore */ }
        }
    };
}

// ---------- Разметка панелей ----------

function contractBlock(prefix) {
    return `
    <div class="field">
        <label class="check"><input type="checkbox" id="${prefix}-bc"/> Сразу подготовить черновик договора</label>
    </div>
    <div id="${prefix}-cfields" class="card" style="display:none;background:var(--panel-2)">
        <div class="grid cols-2" style="gap:12px">
            <div class="field" style="margin:0">
                <label>Тип договора *</label>
                <input class="input" id="${prefix}-ctype" placeholder="напр. поставка"/>
            </div>
            <div class="field" style="margin:0">
                <label>Контрагент</label>
                <input class="input" id="${prefix}-counter" placeholder="напр. ООО «Ромашка»"/>
            </div>
        </div>
        <div class="field mt-sm" style="margin:12px 0 0">
            <label>Пожелания к договору</label>
            <textarea class="textarea" id="${prefix}-instr" style="min-height:70px" placeholder="ключевые условия, сроки, суммы"></textarea>
            <div class="small muted" style="margin-top:4px">Enter — отправить форму, Shift+Enter — новая строка.</div>
        </div>
    </div>`;
}

function metaBlock(prefix, withSourceId = true) {
    return `
    <div class="grid cols-2" style="gap:12px">
        ${withSourceId ? `<div class="field" style="margin:0">
            <label>Идентификатор источника</label>
            <input class="input" id="${prefix}-source" placeholder="оставьте пустым — сгенерируется"/>
        </div>` : ''}
        <div class="field" style="margin:0">
            <label>Заголовок</label>
            <input class="input" id="${prefix}-title" placeholder="краткое название"/>
        </div>
    </div>`;
}

function textPanel() {
    return `
        <form id="t-form" autocomplete="off">
            ${metaBlock('t')}
            <div class="field mt">
                <label>Текст</label>
                <textarea class="textarea" id="t-text" placeholder="Вставьте заметку, письмо, выдержку из договора…"></textarea>
                <div class="small muted" style="margin-top:5px">Enter — обработать текст, Shift+Enter — новая строка.</div>
            </div>
            ${contractBlock('t')}
            <button class="btn" id="t-submit" type="submit">Обработать текст</button>
        </form>`;
}

function documentPanel() {
    return `
        <form id="d-form" autocomplete="off">
            <div class="drop" id="d-drop">
                <div class="big">📎</div>
                <div><strong>Перетащите документ</strong> или нажмите для выбора</div>
                <div class="small">PDF, DOCX, ODT, RTF, TXT, MD, CSV</div>
                <div class="fname" id="d-fname"></div>
            </div>
            <input type="file" id="d-file" hidden accept=".pdf,.doc,.docx,.odt,.rtf,.txt,.md,.csv,.xml,.json,.html"/>
            ${metaBlock('d')}
            ${contractBlock('d')}
            <button class="btn" id="d-submit" type="submit">Загрузить документ</button>
        </form>`;
}

function voicePanel() {
    return `
        <form id="v-form" autocomplete="off">
            <div class="card" style="background:var(--panel-2)">
                <div class="rec">
                    <button class="btn" id="v-rec" type="button">🎙️ Начать запись</button>
                    <span class="rec-dot" id="v-dot" style="visibility:hidden"></span>
                    <span class="muted mono" id="v-time">00:00</span>
                    <div class="spacer" style="flex:1"></div>
                    <span class="small muted" id="v-hint">Запишите голосовое сообщение прямо в браузере</span>
                </div>
                <div id="v-mic-note" class="notice" style="display:none;margin-top:10px"></div>
                <audio id="v-audio" controls hidden></audio>
            </div>
            <div class="mt">
                <div class="field">
                    <label>…или загрузите аудиофайл</label>
                    <input type="file" id="v-file" accept="audio/*,.webm,.wav,.mp3,.ogg,.m4a"/>
                    <div class="small muted" id="v-fname"></div>
                </div>
            </div>
            ${metaBlock('v', false)}
            ${contractBlock('v')}
            <button class="btn" id="v-submit" type="submit" disabled>Распознать и обработать</button>
        </form>`;
}

function videoPanel() {
    return `
        <form id="vid-form" autocomplete="off">
            <div class="drop" id="vid-drop">
                <div class="big">🎬</div>
                <div><strong>Перетащите видео</strong> или нажмите для выбора</div>
                <div class="small">Аудиодорожка будет извлечена (ffmpeg) и распознана</div>
                <div class="fname" id="vid-fname"></div>
            </div>
            <input type="file" id="vid-file" hidden accept="video/*"/>
            <video class="preview" id="vid-preview" controls hidden></video>
            ${metaBlock('vid', false)}
            ${contractBlock('vid')}
            <button class="btn" id="vid-submit" type="submit" disabled>Извлечь аудио и обработать</button>
        </form>`;
}

// ---------- Логика панелей ----------

function bindPanel(panel, tab, result) {
    // Общий блок «черновик договора»
    const prefix = tab === 'text' ? 't' : tab === 'document' ? 'd' : tab === 'voice' ? 'v' : 'vid';
    const bc = panel.querySelector(`#${prefix}-bc`);
    const cfields = panel.querySelector(`#${prefix}-cfields`);
    if (bc) {
        bc.addEventListener('change', () => { cfields.style.display = bc.checked ? 'block' : 'none'; });
    }

    // Помощники
    const val = (id) => { const n = panel.querySelector('#' + id); return n ? n.value.trim() : ''; };

    const contractJson = () => {
        if (!bc || !bc.checked) return null;
        const type = val(prefix + '-ctype');
        if (!type) {
            toast('Укажите тип договора', 'err');
            return false;
        }
        const c = { contractType: type };
        const counter = val(prefix + '-counter');
        const instr = val(prefix + '-instr');
        if (counter) c.counterparty = counter;
        if (instr) c.instructions = instr;
        return c;
    };

    const submit = async (button, request) => {
        const original = button.textContent;
        const startedAt = Date.now();
        let elapsedTimer = null;
        result.innerHTML = `<div class="notice">
            Материал принят. Извлекаем знания — обычно это занимает 10–40 секунд.
            Не отправляйте форму повторно: это создаст дубликат материала.
            <div class="small" style="margin-top:6px">Прошло: <span class="mono elapsed">0 с</span></div>
        </div>`;
        button.disabled = true;
        const showElapsed = () => {
            const seconds = Math.max(0, Math.floor((Date.now() - startedAt) / 1000));
            button.innerHTML = `<span class="spinner sm"></span> Обработка… ${seconds} с`;
            const elapsed = result.querySelector('.elapsed');
            if (elapsed) elapsed.textContent = seconds + ' с';
        };
        showElapsed();
        elapsedTimer = setInterval(showElapsed, 1000);
        try {
            const res = await request();
            renderResult(result, res);
            toast('Готово: ' + (res.status === 'COMPLETED' ? 'обработано' : 'с ошибками'), res.status === 'COMPLETED' ? 'ok' : 'err');
        } catch (ex) {
            renderError(result, ex);
            toast(ex.message, 'err');
        } finally {
            clearInterval(elapsedTimer);
            button.disabled = false;
            button.textContent = original;
        }
    };

    const attachSubmit = (form, button, handler) => {
        if (!form) return;
        form.addEventListener('submit', (e) => {
            e.preventDefault();
            if (button && button.disabled) return;
            handler();
        });
        bindFormEnter(form);
    };

    if (tab === 'text') {
        const submitBtn = panel.querySelector('#t-submit');
        attachSubmit(panel.querySelector('#t-form'), submitBtn, () => {
            const text = val('t-text');
            if (!text) { toast('Введите текст', 'err'); return; }
            const contract = contractJson();
            if (contract === false) return;
            submit(submitBtn, () => api.ingestText({
                sourceId: val('t-source') || undefined,
                title: val('t-title') || undefined,
                text,
                language: 'ru',
                contract,
                buildContract: !!contract
            }));
        });
    }

    if (tab === 'document') {
        const drop = panel.querySelector('#d-drop');
        const input = panel.querySelector('#d-file');
        const fname = panel.querySelector('#d-fname');
        drop.addEventListener('click', () => input.click());
        drop.addEventListener('dragover', (e) => { e.preventDefault(); drop.classList.add('over'); });
        drop.addEventListener('dragleave', () => drop.classList.remove('over'));
        drop.addEventListener('drop', (e) => {
            e.preventDefault();
            drop.classList.remove('over');
            if (e.dataTransfer.files.length) { input.files = e.dataTransfer.files; showName(); }
        });
        input.addEventListener('change', showName);
        function showName() {
            fname.textContent = input.files[0] ? input.files[0].name + ' · ' + humanSize(input.files[0].size) : '';
        }
        const submitBtn = panel.querySelector('#d-submit');
        attachSubmit(panel.querySelector('#d-form'), submitBtn, () => {
            if (!input.files[0]) { toast('Выберите файл', 'err'); return; }
            const contract = contractJson();
            if (contract === false) return;
            const fd = new FormData();
            fd.append('file', input.files[0]);
            if (val('d-source')) fd.append('sourceId', val('d-source'));
            if (val('d-title')) fd.append('title', val('d-title'));
            fd.append('language', 'ru');
            fd.append('buildContract', String(!!contract));
            if (contract) fd.append('contract', JSON.stringify(contract));
            submit(submitBtn, () => api.upload('/api/v1/ingest/document', fd));
        });
    }

    if (tab === 'voice') {
        const recBtn = panel.querySelector('#v-rec');
        const dot = panel.querySelector('#v-dot');
        const time = panel.querySelector('#v-time');
        const hint = panel.querySelector('#v-hint');
        const micNote = panel.querySelector('#v-mic-note');
        const audio = panel.querySelector('#v-audio');
        const fileInput = panel.querySelector('#v-file');
        const fileName = panel.querySelector('#v-fname');
        const submitBtn = panel.querySelector('#v-submit');
        let recorder = null;
        let chunks = [];
        let timer = null;
        let seconds = 0;
        let blob = null;
        let activeStream = null;

        const hasMediaDevices = !!(navigator.mediaDevices
            && typeof navigator.mediaDevices.getUserMedia === 'function');
        const hasRecorder = hasMediaDevices && typeof window.MediaRecorder !== 'undefined';
        if (!hasRecorder) {
            recBtn.disabled = true;
            recBtn.textContent = '🎙️ Микрофон недоступен';
            hint.textContent = 'Запись с микрофона недоступна в этом окружении';
            micNote.style.display = 'block';
            const secureUrl = `https://${location.hostname}/#/ingest`;
            if (!window.isSecureContext) {
                micNote.innerHTML = `<strong>Микрофон недоступен:</strong> страница открыта по незащищённому
                    <strong>HTTP</strong> (${esc(location.origin)}). Браузер разрешает запись только по
                    <strong>HTTPS</strong> или на <strong>localhost</strong>.
                    <div style="margin-top:10px">
                        <a class="btn soft sm" href="${esc(secureUrl)}">Открыть по HTTPS</a>
                    </div>
                    <div class="small" style="margin-top:8px;color:#a9c8e2">
                        Примите сертификат Caddy или установите <span class="mono">deploy/caddy-root.crt</span>
                        в доверенные корневые центры, затем разрешите микрофон в настройках сайта.
                    </div>
                    <div style="margin-top:8px">Можно загрузить готовый аудиофайл
                        (WAV, MP3, M4A, OGG, WEBM) в поле ниже — он будет распознан и обработан так же.</div>`;
            } else {
                micNote.innerHTML = `<strong>Микрофон недоступен.</strong> Браузер не предоставил
                    <strong>MediaRecorder</strong> или доступ к <strong>mediaDevices</strong>. Проверьте, что
                    сертификат HTTPS доверенный, и откройте приложение в актуальном Chrome, Edge или Firefox.
                    Можно загрузить готовый аудиофайл (WAV, MP3, M4A, OGG, WEBM) в поле ниже — он будет
                    распознан и обработан так же.`;
            }
        }

        const resetTimer = () => { seconds = 0; time.textContent = '00:00'; };
        const refreshSubmit = () => { submitBtn.disabled = !(blob || fileInput.files[0]); };

        recBtn.addEventListener('click', async () => {
            if (!hasRecorder) {
                toast('Микрофон доступен только по HTTPS или на localhost. Используйте загрузку аудиофайла ниже.', 'err');
                return;
            }
            if (recorder && recorder.state === 'recording') {
                recorder.stop();
                return;
            }
            try {
                activeStream = await navigator.mediaDevices.getUserMedia({ audio: true });
            } catch (e) {
                const reason = (e && (e.name === 'NotAllowedError'
                    ? 'разрешение на микрофон не выдано'
                    : (e.message || e.name))) || 'неизвестная ошибка';
                toast('Не удалось включить микрофон: ' + reason + '. Можно загрузить аудиофайл ниже.', 'err');
                return;
            }
            let mime = '';
            try {
                mime = typeof MediaRecorder.isTypeSupported === 'function'
                    && MediaRecorder.isTypeSupported('audio/webm') ? 'audio/webm' : '';
            } catch { /* ignore */ }
            recorder = new MediaRecorder(activeStream, mime ? { mimeType: mime } : undefined);
            chunks = [];
            recorder.ondataavailable = (e) => { if (e.data.size) chunks.push(e.data); };
            recorder.onstop = () => {
                blob = new Blob(chunks, { type: recorder.mimeType || 'audio/webm' });
                audio.src = URL.createObjectURL(blob);
                audio.hidden = false;
                dot.style.visibility = 'hidden';
                recBtn.textContent = '🎙️ Записать заново';
                recBtn.classList.remove('danger');
                if (fileName) fileName.textContent = 'Запись с микрофона · ' + fmtTime(seconds);
                clearInterval(timer);
                if (activeStream) activeStream.getTracks().forEach((t) => t.stop());
                activeStream = null;
                refreshSubmit();
            };
            recorder.start();
            dot.style.visibility = 'visible';
            resetTimer();
            timer = setInterval(() => { seconds++; time.textContent = fmtTime(seconds); }, 1000);
            recBtn.textContent = '⏹ Остановить';
            recBtn.classList.add('danger');
        });

        fileInput.addEventListener('change', () => {
            if (fileInput.files[0]) {
                blob = null;
                audio.hidden = true;
                if (fileName) fileName.textContent = fileInput.files[0].name + ' · ' + humanSize(fileInput.files[0].size);
            } else if (fileName) {
                fileName.textContent = '';
            }
            refreshSubmit();
        });

        attachSubmit(panel.querySelector('#v-form'), submitBtn, () => {
            let file = fileInput.files[0];
            if (!file && blob) {
                file = new File([blob], 'voice.webm', { type: blob.type });
            }
            if (!file) { toast('Запишите или выберите аудио', 'err'); return; }
            const contract = contractJson();
            if (contract === false) return;
            const fd = new FormData();
            fd.append('file', file);
            if (val('v-source')) fd.append('sourceId', val('v-source'));
            if (val('v-title')) fd.append('title', val('v-title'));
            fd.append('language', 'ru');
            fd.append('buildContract', String(!!contract));
            if (contract) fd.append('contract', JSON.stringify(contract));
            submit(submitBtn, () => api.upload('/api/v1/ingest/voice', fd));
        });

        return () => {
            clearInterval(timer);
            if (recorder && recorder.state === 'recording') {
                try { recorder.stop(); } catch { /* ignore */ }
            }
            if (activeStream) activeStream.getTracks().forEach((t) => t.stop());
        };
    }

    if (tab === 'video') {
        const drop = panel.querySelector('#vid-drop');
        const input = panel.querySelector('#vid-file');
        const fname = panel.querySelector('#vid-fname');
        const preview = panel.querySelector('#vid-preview');
        const submitBtn = panel.querySelector('#vid-submit');
        const refresh = () => {
            submitBtn.disabled = !input.files[0];
            if (input.files[0]) {
                preview.src = URL.createObjectURL(input.files[0]);
                preview.hidden = false;
            }
        };
        drop.addEventListener('click', () => input.click());
        drop.addEventListener('dragover', (e) => { e.preventDefault(); drop.classList.add('over'); });
        drop.addEventListener('dragleave', () => drop.classList.remove('over'));
        drop.addEventListener('drop', (e) => {
            e.preventDefault();
            drop.classList.remove('over');
            if (e.dataTransfer.files.length) { input.files = e.dataTransfer.files; show(); }
        });
        input.addEventListener('change', show);
        function show() {
            fname.textContent = input.files[0] ? input.files[0].name + ' · ' + humanSize(input.files[0].size) : '';
            refresh();
        }
        attachSubmit(panel.querySelector('#vid-form'), submitBtn, () => {
            if (!input.files[0]) { toast('Выберите видеофайл', 'err'); return; }
            const contract = contractJson();
            if (contract === false) return;
            const fd = new FormData();
            fd.append('file', input.files[0]);
            if (val('vid-source')) fd.append('sourceId', val('vid-source'));
            if (val('vid-title')) fd.append('title', val('vid-title'));
            fd.append('language', 'ru');
            fd.append('buildContract', String(!!contract));
            if (contract) fd.append('contract', JSON.stringify(contract));
            submit(submitBtn, () => api.upload('/api/v1/ingest/video', fd));
        });
    }

    return null;
}

// ---------- Результат конвейера ----------

function renderResult(container, result) {
    const ok = result.status === 'COMPLETED';
    const steps = (result.steps || []).map((s) => {
        const failed = s.status === 'FAILED';
        const type = s.step?.type || '';
        return `<div class="step ${failed ? 'failed' : ''}">
            <span class="dot"></span>
            <span class="nm">${esc(STEP_LABELS[type] || type)}</span>
            <span class="desc">${esc(failed ? (s.message || 'ошибка') : stepDetail(s.detail))}</span>
            <span class="ms">${s.durationMs ?? 0} мс</span>
        </div>`;
    }).join('');

    const summary = result.extractionSummary && Object.keys(result.extractionSummary).length
        ? `<div class="card mt">
             <div class="section-title">Сводка</div>
             <div class="grid cols-4">${Object.entries(result.extractionSummary).map(([k, v]) => `
                <div class="stat"><div class="num" style="font-size:22px">${esc(formatValue(v))}</div>
                <div class="lbl">${esc(SUMMARY_LABELS[k] || k)}</div></div>`).join('')}</div>
           </div>` : '';

    const draft = result.contractDraft
        ? `<div class="card mt">
             <div class="card-head"><h3>📄 Черновик: ${esc(result.contractDraft.title)}</h3></div>
             <p class="small muted">Секций: ${(result.contractDraft.sections || []).length} · источников: ${(result.contractDraft.sources || []).length}</p>
             <a class="btn soft sm" href="#/contracts">Открыть в разделе «Договоры»</a>
           </div>` : '';

    const errors = (result.errors && result.errors.length)
        ? `<div class="notice err mt">${result.errors.map(esc).join('<br/>')}</div>` : '';

    container.innerHTML = `
        <div class="card">
            <div class="card-head">
                <h3>${ok ? '✅' : '⚠️'} Конвейер ${esc(result.status)}</h3>
                <div class="spacer"></div>
                ${badge('job ' + shortId(result.jobId), 'brand')}
                ${result.contentId ? badge('content ' + shortId(result.contentId)) : ''}
            </div>
            <div class="steps">${steps || '<span class="muted">Нет шагов</span>'}</div>
            ${errors}
        </div>
        ${summary}
        ${draft}`;
}

function renderError(container, ex) {
    container.innerHTML = `<div class="notice err"><strong>Ошибка:</strong> ${esc(ex.message)}
        ${ex.code ? `<div class="small">код: ${esc(ex.code)}</div>` : ''}</div>`;
}

function stepDetail(detail) {
    if (!detail || typeof detail !== 'object') return '';
    const parts = [];
    const map = {
        contentId: 'контент', sourceType: 'тип', chars: 'символов',
        entities: 'сущностей', facts: 'фактов', relations: 'связей',
        items: 'элементов', model: 'модель', query: 'запрос',
        sections: 'секций', sources: 'источников', title: 'заголовок'
    };
    Object.entries(detail).forEach(([k, v]) => {
        if (k === 'diagnostics') return;
        if (v === null || v === undefined) return;
        parts.push(`${map[k] || k}: ${formatValue(v)}`);
    });
    return parts.join(' · ');
}

function formatValue(v) {
    if (v === null || v === undefined) return '—';
    if (typeof v === 'object') return Array.isArray(v) ? v.length + ' шт.' : '•';
    return String(v);
}

function shortId(id) {
    if (!id) return '—';
    return id.length > 10 ? id.slice(0, 8) + '…' : id;
}

function humanSize(bytes) {
    if (bytes < 1024) return bytes + ' Б';
    if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' КБ';
    return (bytes / 1024 / 1024).toFixed(1) + ' МБ';
}

function fmtTime(total) {
    const m = String(Math.floor(total / 60)).padStart(2, '0');
    const s = String(total % 60).padStart(2, '0');
    return `${m}:${s}`;
}
