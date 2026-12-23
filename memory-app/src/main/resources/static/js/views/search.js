import { api } from '../api.js';
import { esc, badge, scoreBars, emptyState, spinner, toast, truncate, bindFormEnter } from '../ui.js';

const TYPE_LABELS = {
    ENTITY: 'Сущность', FACT: 'Факт', RELATION: 'Связь', CONTENT: 'Материал', CHUNK: 'Фрагмент'
};

export async function mountSearch(root, { params } = {}) {
    const initial = new URLSearchParams(location.hash.split('?')[1] || '').get('q') || '';

    root.innerHTML = `
        <div class="card">
            <form id="search-form">
                <div class="row">
                    <input class="input grow" id="q" placeholder="Что найти в памяти? Например: «условия поставки оборудования»" value="${esc(initial)}"/>
                    <select class="select" id="types" style="max-width:180px">
                        <option value="">Все типы</option>
                        <option value="CONTENT">Материалы</option>
                        <option value="ENTITY">Сущности</option>
                        <option value="FACT">Факты</option>
                        <option value="RELATION">Связи</option>
                    </select>
                    <input class="input" id="topk" type="number" min="1" max="50" value="10" style="max-width:90px" title="Сколько результатов"/>
                    <button class="btn" id="go" type="submit">Найти</button>
                </div>
            </form>
            <div class="small muted mt">Гибридный поиск объединяет векторное сходство, полнотекстовый поиск и обход графа (RRF).</div>
        </div>
        <div id="out" class="mt"></div>`;

    const form = root.querySelector('#search-form');
    const q = root.querySelector('#q');
    const types = root.querySelector('#types');
    const topk = root.querySelector('#topk');
    const out = root.querySelector('#out');

    async function run() {
        const query = q.value.trim();
        if (!query) { toast('Введите запрос', 'err'); return; }
        out.innerHTML = spinner('Ищем…');
        try {
            const res = await api.search(query, { topK: Number(topk.value) || 10, types: types.value || undefined });
            renderResults(out, res);
        } catch (e) {
            out.innerHTML = `<div class="notice err">${esc(e.message)}</div>`;
        }
    }

    form.addEventListener('submit', (e) => {
        e.preventDefault();
        run();
    });
    bindFormEnter(form);

    if (initial) run();
    else out.innerHTML = emptyState('🔎', 'Введите запрос', 'Поиск идёт по сущностям, фактам и связям текущего тенанта.');
}

function renderResults(out, res) {
    const items = res.items || [];
    if (!items.length) {
        out.innerHTML = emptyState('🕳️', 'Ничего не найдено', 'Попробуйте изменить запрос или загрузить больше материалов.');
        return;
    }
    const diag = res.diagnostics && Object.keys(res.diagnostics).length
        ? `<details class="quote"><summary>Диагностика поиска</summary><blockquote>${esc(JSON.stringify(res.diagnostics, null, 2))}</blockquote></details>`
        : '';
    out.innerHTML = `
        <div class="card">
            <div class="card-head"><h3>Найдено: ${items.length}</h3>
                <div class="spacer"></div>
                <a class="btn soft sm" href="#/ask?q=${encodeURIComponent(res.query || '')}">💬 Спросить ИИ по запросу</a>
                <span class="badge brand">${esc(res.query || '')}</span></div>
            <div class="grid" style="gap:12px">
                ${items.map((it) => `
                    <div class="card" style="box-shadow:none;background:var(--panel-2)">
                        <div class="card-head" style="margin-bottom:6px">
                            ${badge(TYPE_LABELS[it.itemType] || it.itemType, 'brand')}
                            <strong>${esc(truncate(it.title || it.id, 90))}</strong>
                            <div class="spacer"></div>
                            <span class="badge ok">${Math.round((it.score || 0) * 100)}%</span>
                        </div>
                        ${it.text ? `<div class="pre small">${esc(truncate(it.text, 320))}</div>` : ''}
                        ${it.quote ? `<blockquote class="cite-quote">${esc(truncate(it.quote, 240))}</blockquote>` : ''}
                        ${scoreBars(it.componentScores)}
                        <div class="small muted mt">
                            источник: <span class="mono">${esc(it.sourceId || '—')}</span>
                            ${it.locator ? ` · место: <span class="badge">${esc(it.locator)}</span>` : ''}
                            ${it.contentId ? ` · <a href="#/ask?q=${encodeURIComponent(res.query || '')}">спросить</a>` : ''}
                        </div>
                    </div>`).join('')}
            </div>
            ${diag}
        </div>`;
}
