import { api } from '../api.js';
import { esc, badge, emptyState, spinner, toast, fmtDateTime, truncate } from '../ui.js';

export async function mountContracts(root) {
    root.innerHTML = `
        <div class="grid cols-2" style="align-items:start">
            <div class="card">
                <div class="card-head"><h3>Новый черновик</h3></div>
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
                </div>
                <div class="field">
                    <label>Сколько источников использовать (topK)</label>
                    <input class="input" id="c-topk" type="number" min="1" max="50" value="10"/>
                </div>
                <button class="btn block" id="c-go">Собрать черновик</button>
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

    async function loadList() {
        list.innerHTML = spinner();
        try {
            const items = await api.drafts(50);
            if (!items.length) {
                list.innerHTML = emptyState('📄', 'Черновиков пока нет', 'Соберите первый черновик слева.');
                return;
            }
            list.innerHTML = `<div class="table-wrap"><table class="data">
                <thead><tr><th>Договор</th><th>Тип</th><th>Разделов</th><th>Дата</th></tr></thead>
                <tbody>${items.map((d) => `
                    <tr>
                        <td><strong>${esc(truncate(d.title, 70))}</strong><div class="small muted">${esc((d.parties || []).join(', '))}</div></td>
                        <td>${badge(esc(d.contractType || '—'))}</td>
                        <td>${(d.sections || []).length}</td>
                        <td class="small muted">${fmtDateTime(d.generatedAt)}</td>
                    </tr>`).join('')}</tbody></table></div>
                <div class="small muted" style="padding:12px 20px">Нажмите «Собрать черновик» — новые черновики сохраняются автоматически.</div>`;
        } catch (e) {
            list.innerHTML = `<div class="notice err" style="margin:20px">${esc(e.message)}</div>`;
        }
    }

    root.querySelector('#c-refresh').addEventListener('click', loadList);

    root.querySelector('#c-go').addEventListener('click', async () => {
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

    await loadList();
}

function renderDraft(box, draft) {
    box.innerHTML = `
        <div class="card" style="background:var(--panel-2)">
            <div class="card-head"><h3>${esc(draft.title)}</h3>
                <div class="spacer"></div>${badge(draft.status || 'DRAFT', 'ok')}</div>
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
}
