import { api } from '../api.js';
import { esc, kindLabel, badge, pct, emptyState, spinner, truncate, fmtDate, toast } from '../ui.js';

export async function mountKnowledge(root) {
    root.innerHTML = `
        <div class="row mb">
            <div class="tabs" id="ktabs">
                <button data-t="entities" class="active">🏷️ Сущности</button>
                <button data-t="facts">✅ Факты</button>
                <button data-t="relations">🔗 Связи</button>
            </div>
            <div class="spacer" style="flex:1"></div>
            <input class="input" id="kfilter" placeholder="Фильтр по подстроке…" style="max-width:280px"/>
            <button class="btn ghost sm" id="krefresh">Обновить</button>
        </div>
        <div class="card flush" id="ktable">${spinner()}</div>`;

    const tabs = root.querySelector('#ktabs');
    const table = root.querySelector('#ktable');
    const filter = root.querySelector('#kfilter');
    let current = 'entities';
    let cache = { entities: [], facts: [], relations: [] };

    async function load(kind) {
        table.innerHTML = spinner();
        try {
            if (kind === 'entities') cache.entities = await api.entities(500);
            if (kind === 'facts') cache.facts = await api.facts(500);
            if (kind === 'relations') cache.relations = await api.relations(500);
            render(kind);
        } catch (e) {
            table.innerHTML = `<div class="notice err">${esc(e.message)}</div>`;
        }
    }

    function render(kind) {
        const need = (filter.value || '').trim().toLowerCase();
        const rows = (cache[kind] || []).filter((r) => !need || JSON.stringify(r).toLowerCase().includes(need));
        if (!rows.length) {
            table.innerHTML = emptyState('🗂️', 'Ничего не найдено', 'Загрузите материалы — знания появятся здесь.');
            return;
        }
        if (kind === 'entities') {
            table.innerHTML = `<div class="table-wrap"><table class="data">
                <thead><tr><th>Сущность</th><th>Тип</th><th>Синонимы</th><th>Уверенность</th><th>Источник</th></tr></thead>
                <tbody>${rows.map((e) => `
                    <tr>
                        <td><strong>${esc(e.name)}</strong><div class="small muted mono">${esc(e.id)}</div></td>
                        <td>${badge(kindLabel(e.kind), 'brand')}</td>
                        <td class="small muted">${esc((e.aliases || []).join(', ') || '—')}</td>
                        <td>${confCell(e.confidence)}</td>
                        <td class="small mono">${esc(e.sourceId || '—')}</td>
                    </tr>`).join('')}</tbody></table></div>`;
        } else if (kind === 'facts') {
            table.innerHTML = `<div class="table-wrap"><table class="data">
                <thead><tr><th>Субъект</th><th>Предикат</th><th>Значение</th><th>Уверенность</th><th>Дата</th></tr></thead>
                <tbody>${rows.map((f) => `
                    <tr>
                        <td>${esc(f.subjectName || f.subjectId)}</td>
                        <td>${badge(esc(f.predicate))}</td>
                        <td class="pre">${esc(truncate(f.objectText || f.value || '', 140))}</td>
                        <td>${confCell(f.confidence)}</td>
                        <td class="small muted">${fmtDate(f.createdAt)}</td>
                    </tr>`).join('')}</tbody></table></div>`;
        } else {
            table.innerHTML = `<div class="table-wrap"><table class="data">
                <thead><tr><th>Откуда</th><th>Тип связи</th><th>Куда</th><th>Уверенность</th></tr></thead>
                <tbody>${rows.map((r) => `
                    <tr>
                        <td><strong>${esc(r.fromEntityName || r.fromEntityId)}</strong></td>
                        <td>${badge(kindLabel(r.kind), 'brand')}</td>
                        <td><strong>${esc(r.toEntityName || r.toEntityId)}</strong></td>
                        <td>${confCell(r.confidence)}</td>
                    </tr>`).join('')}</tbody></table></div>`;
        }
    }

    tabs.addEventListener('click', (e) => {
        const btn = e.target.closest('button[data-t]');
        if (!btn) return;
        tabs.querySelectorAll('button').forEach((b) => b.classList.toggle('active', b === btn));
        current = btn.dataset.t;
        load(current);
    });
    filter.addEventListener('input', () => render(current));
    root.querySelector('#krefresh').addEventListener('click', () => load(current));

    await load('entities');
}

function confCell(value) {
    const p = pct(value);
    return `<div class="score"><span class="bar"><span style="width:${p}%"></span></span><span>${p}%</span></div>`;
}
