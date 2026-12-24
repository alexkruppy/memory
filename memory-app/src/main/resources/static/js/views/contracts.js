import { api } from '../api.js';
import { esc, badge, emptyState, spinner, toast, fmtDateTime, truncate, downloadBlob, bindFormEnter } from '../ui.js';

// Форматы выгрузки черновика (порядок = порядок в выпадающем списке).
const EXPORT_FORMATS = [
    ['docx', 'Word (.docx)'],
    ['pdf', 'PDF (.pdf)'],
    ['md', 'Markdown (.md)'],
    ['txt', 'Текст (.txt)']
];

function exportOptions(selected = 'docx') {
    return EXPORT_FORMATS.map(([value, label]) =>
        `<option value="${value}"${value === selected ? ' selected' : ''}>${esc(label)}</option>`).join('');
}

async function downloadDraft(draft, format, btn) {
    const orig = btn ? btn.textContent : null;
    if (btn) { btn.disabled = true; btn.textContent = 'Готовим…'; }
    try {
        const { blob, filename } = await api.exportDraft(draft, format);
        const fallback = (draft.title || 'draft') + '.' + format;
        downloadBlob(blob, filename || fallback, fallback);
        toast('Файл сформирован', 'ok');
    } catch (e) {
        toast(e.message, 'err');
    } finally {
        if (btn) { btn.disabled = false; btn.textContent = orig; }
    }
}

export async function mountContracts(root) {
    root.innerHTML = `
        <div class="grid cols-2" style="align-items:start">
            <div class="card">
                <div class="card-head"><h3>Новый черновик</h3></div>
                <form id="c-form" autocomplete="off">
                    <div class="field">
                        <label>Тип договора *</label>
                        <input class="input" id="c-type" placeholder="напр. поставка, подряд, аренда"/>
                    </div>
                    <div class="field">
                        <label>Контрагент</label>
                        <input class="input" id="c-counter" placeholder="напр. ООО «Ромашка»"/>
                    </div>
                    <div class="field">
                        <label>Заголовок</label>
                        <input class="input" id="c-title" placeholder="необязательно"/>
                    </div>
                    <div class="field">
                        <label>Пожелания</label>
                        <textarea class="textarea" id="c-instr" style="min-height:100px" placeholder="ключевые условия, сроки, суммы, обязательные разделы"></textarea>
                        <div class="small muted" style="margin-top:5px">Enter — собрать черновик, Shift+Enter — новая строка.</div>
                    </div>
                    <div class="field">
                        <label>Сколько источников использовать (topK)</label>
                        <input class="input" id="c-topk" type="number" min="1" max="50" value="10"/>
                    </div>
                    <button class="btn block" id="c-go" type="submit">Собрать черновик</button>
                </form>
                <div id="c-result" class="mt"></div>
            </div>
            <div class="card flush">
                <div class="card-head" style="padding:20px 20px 0"><h3>Сохранённые черновики</h3>
                    <div class="spacer"></div><button class="btn ghost sm" id="c-refresh">Обновить</button></div>
                <div id="c-list">${spinner()}</div>
            </div>
        </div>`;

    const list = root.querySelector('#c-list');
    const resultBox = root.querySelector('#c-result');
    let currentItems = [];

    async function loadList() {
        list.innerHTML = spinner();
        try {
            const items = await api.drafts(50);
            currentItems = items;
            if (!items.length) {
                list.innerHTML = emptyState('📄', 'Черновиков пока нет', 'Соберите первый черновик слева.');
                return;
            }
            list.innerHTML = `<div class="table-wrap"><table class="data">
                <thead><tr><th>Договор</th><th>Тип</th><th>Разделов</th><th>Дата</th><th>Скачать</th></tr></thead>
                <tbody>${items.map((d, i) => `
                    <tr>
                        <td><strong>${esc(truncate(d.title, 70))}</strong><div class="small muted">${esc((d.parties || []).join(', '))}</div></td>
                        <td>${badge(esc(d.contractType || '—'))}</td>
                        <td>${(d.sections || []).length}</td>
                        <td class="small muted">${fmtDateTime(d.generatedAt)}</td>
                        <td><div style="display:flex;gap:6px;align-items:center;white-space:nowrap">
                            <select class="select" data-role="fmt" style="width:auto">${exportOptions()}</select>
                            <button class="btn ghost sm" data-role="dl" data-idx="${i}">Скачать</button>
                        </div></td>
                    </tr>`).join('')}</tbody></table></div>
                <div class="small muted" style="padding:12px 20px">Нажмите «Собрать черновик» — новые черновики сохраняются автоматически.</div>`;
        } catch (e) {
            list.innerHTML = `<div class="notice err" style="margin:20px">${esc(e.message)}</div>`;
        }
    }

    list.addEventListener('click', (e) => {
        const btn = e.target.closest('[data-role="dl"]');
        if (!btn) return;
        const idx = Number(btn.dataset.idx);
        const row = btn.closest('tr');
        const sel = row ? row.querySelector('[data-role="fmt"]') : null;
        if (currentItems[idx]) {
            downloadDraft(currentItems[idx], sel ? sel.value : 'docx', btn);
        }
    });

    root.querySelector('#c-refresh').addEventListener('click', loadList);

    const form = root.querySelector('#c-form');
    form.addEventListener('submit', async (e) => {
        e.preventDefault();
        const type = root.querySelector('#c-type').value.trim();
        if (!type) { toast('Укажите тип договора', 'err'); return; }
        const btn = root.querySelector('#c-go');
        btn.disabled = true;
        const orig = btn.textContent;
        btn.innerHTML = '<span class="spinner sm"></span> Готовим…';
        resultBox.innerHTML = '';
        try {
            const draft = await api.makeDraft({
                contractType: type,
                counterparty: root.querySelector('#c-counter').value.trim() || undefined,
                title: root.querySelector('#c-title').value.trim() || undefined,
                instructions: root.querySelector('#c-instr').value.trim() || undefined,
                topK: Number(root.querySelector('#c-topk').value) || 10
            });
            renderDraft(resultBox, draft);
            toast('Черновик готов', 'ok');
            await loadList();
        } catch (e) {
            resultBox.innerHTML = `<div class="notice err">${esc(e.message)}</div>`;
            toast(e.message, 'err');
        } finally {
            btn.disabled = false;
            btn.textContent = orig;
        }
    });
    bindFormEnter(form);

    await loadList();
}

function renderDraft(box, draft) {
    box.innerHTML = `
        <div class="card" style="background:var(--panel-2)">
            <div class="card-head"><h3>${esc(draft.title)}</h3>
                <div class="spacer"></div>
                <div style="display:flex;gap:6px;align-items:center">
                    <select class="select" id="d-format" style="width:auto">${exportOptions()}</select>
                    <button class="btn sm" id="d-download" type="button">Скачать</button>
                </div>
                ${badge(draft.status || 'DRAFT', 'ok')}</div>
            ${draft.parties && draft.parties.length ? `<p class="small muted">Стороны: ${esc(draft.parties.join(', '))}</p>` : ''}
            ${(draft.sections || []).map((s) => `
                <div class="mt">
                    <div class="section-title">${esc(s.heading)}</div>
                    <div class="pre">${esc(s.body)}</div>
                    ${(s.citations || []).length ? `<details class="quote"><summary>Источники (${s.citations.length})</summary>
                        <blockquote>${s.citations.map((c) => `• ${esc(c.sourceId)}${c.quote ? ': ' + esc(truncate(c.quote, 200)) : ''}`).join('<br/>')}</blockquote></details>` : ''}
                </div>`).join('')}
            ${(draft.sources || []).length ? `<div class="mt small muted">Использовано источников: ${draft.sources.length}</div>` : ''}
            ${draft.model ? `<div class="small muted">Модель: <span class="mono">${esc(draft.model)}</span></div>` : ''}
        </div>`;

    const btn = box.querySelector('#d-download');
    if (btn) {
        btn.addEventListener('click', () => {
            const fmt = box.querySelector('#d-format').value;
            downloadDraft(draft, fmt, btn);
        });
    }
}
