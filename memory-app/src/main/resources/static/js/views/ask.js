import { api } from '../api.js';
import { esc, badge, emptyState, spinner, toast, truncate, scoreBars } from '../ui.js';

const TYPE_LABELS = { ENTITY: 'Сущность', FACT: 'Факт', RELATION: 'Связь', CONTENT: 'Материал' };

export async function mountAsk(root) {
    root.innerHTML = `
        <div class="card">
            <div class="card-head">
                <h3>Вопрос к корпоративной памяти</h3>
                <div class="spacer"></div>
                <span class="badge brand">ответы с цитатами</span>
            </div>
            <div class="field">
                <label>Что вы хотите узнать?</label>
                <textarea class="textarea" id="a-q" style="min-height:92px"
                    placeholder="Например: какие условия оплаты согласованы с ООО «Ромашка» и в каких документах это указано?"></textarea>
            </div>
            <div class="row" style="gap:10px;align-items:flex-end;flex-wrap:wrap">
                <div class="field" style="margin:0;max-width:170px">
                    <label>Фрагментов (topK)</label>
                    <input class="input" id="a-topk" type="number" min="1" max="20" value="8"/>
                </div>
                <div class="spacer"></div>
                <button class="btn" id="a-go">Спросить память</button>
            </div>
            <div class="small muted mt">Гибридный поиск (вектор + полнотекст + граф) находит фрагменты, а модель формирует ответ и ссылается на источники.</div>
        </div>
        <div id="a-out" class="mt"></div>`;

    const q = root.querySelector('#a-q');
    const topk = root.querySelector('#a-topk');
    const out = root.querySelector('#a-out');
    const btn = root.querySelector('#a-go');

    async function run() {
        const question = q.value.trim();
        if (!question) {
            toast('Введите вопрос', 'err');
            return;
        }
        btn.disabled = true;
        const original = btn.textContent;
        btn.innerHTML = '<span class="spinner sm"></span> Думаем…';
        out.innerHTML = spinner('Ищем по памяти и готовим ответ…');
        try {
            const res = await api.ask(question, Number(topk.value) || 8);
            renderAnswer(out, res);
        } catch (e) {
            out.innerHTML = `<div class="notice err">${esc(e.message)}</div>`;
        } finally {
            btn.disabled = false;
            btn.textContent = original;
        }
    }

    btn.addEventListener('click', run);
    q.addEventListener('keydown', (e) => {
        if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) run();
    });

    const initialQuestion = new URLSearchParams(location.hash.split('?')[1] || '').get('q') || '';
    if (initialQuestion) {
        q.value = initialQuestion;
        run();
    } else {
        out.innerHTML = emptyState('💬', 'Задайте вопрос', 'Память ответит по загруженным документам, заметкам, аудио и видео и покажет цитаты.');
    }
}

function renderAnswer(out, res) {
    const citations = res.citations || [];
    const answer = esc(res.answer || '').replaceAll('\n', '<br/>');
    const meta = res.deterministic
        ? badge('детерминированный ответ', '')
        : badge('LLM', 'brand');
    out.innerHTML = `
        <div class="card">
            <div class="card-head">
                <h3>Ответ</h3>
                <div class="spacer"></div>
                ${meta}
                ${res.model ? `<span class="small muted mono">${esc(res.model)}</span>` : ''}
            </div>
            <div class="pre" style="font-size:15px;line-height:1.6">${answer}</div>
            <div class="small muted mt">Источников: ${citations.length}${res.diagnostics && res.diagnostics.retrieved != null ? ' · найдено фрагментов: ' + esc(res.diagnostics.retrieved) : ''}</div>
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
                        ${c.quote ? `<blockquote style="margin:8px 0 0;padding:8px 12px;border-left:3px solid var(--brand-soft);background:#fff;border-radius:0 8px 8px 0">${esc(truncate(c.quote, 320))}</blockquote>` : ''}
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
