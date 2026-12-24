import { api } from '../api.js';
import { esc, fmtDateTime, sourceLabel, truncate, emptyState, spinner, toast, badge } from '../ui.js';

const STAT_CARDS = [
    { key: 'content', label: 'Материалов', icon: '📥' },
    { key: 'entities', label: 'Сущностей', icon: '🏷️' },
    { key: 'facts', label: 'Фактов', icon: '✅' },
    { key: 'relations', label: 'Связей', icon: '🔗' },
    { key: 'drafts', label: 'Черновиков', icon: '📄' }
];

export async function mountDashboard(root) {
    root.innerHTML = `
        <div class="grid cols-4" id="stats">${STAT_CARDS.map(() => spinner('')).join('')}</div>
        <div class="grid cols-2 mt" style="align-items:start">
            <div class="card">
                <div class="card-head"><h3>Быстрые действия</h3></div>
                <div class="grid" style="gap:10px">
                    <a class="btn soft" href="#/ingest">➕ Загрузить материал</a>
                    <a class="btn ghost" href="#/ask">💬 Спросить память</a>
                    <a class="btn ghost" href="#/search">🔎 Найти в памяти</a>
                    <a class="btn ghost" href="#/contracts">📄 Собрать черновик договора</a>
                    <a class="btn ghost" href="#/knowledge">🧠 Открыть граф знаний</a>
                </div>
                <div id="meta-summary" class="mt small muted"></div>
            </div>
            <div class="card">
                <div class="card-head"><h3>Последние материалы</h3><div class="spacer"></div>
                    <a class="btn link sm" href="#/knowledge">Все знания →</a></div>
                <div id="recent">${spinner()}</div>
            </div>
        </div>`;

    const statsBox = root.querySelector('#stats');
    const recentBox = root.querySelector('#recent');
    const metaBox = root.querySelector('#meta-summary');

    // Статистика
    try {
        const stats = await api.stats();
        statsBox.innerHTML = STAT_CARDS.map((c) => `
            <div class="card stat">
                <div class="ico">${c.icon}</div>
                <div class="num">${Number(stats[c.key] ?? 0).toLocaleString('ru-RU')}</div>
                <div class="lbl">${esc(c.label)}</div>
            </div>`).join('');
    } catch (e) {
        statsBox.innerHTML = STAT_CARDS.map(() => `<div class="card stat"><div class="num">—</div></div>`).join('');
    }

    // Конфигурация
    try {
        const meta = await api.meta();
        metaBox.innerHTML =
            `LLM: <strong>${esc(meta.llm?.provider)}</strong> · ${esc(meta.llm?.model || '—')}<br/>` +
            `Эмбеддинги: <strong>${esc(meta.embedding?.model || meta.embedding?.provider)}</strong>` +
            (meta.embedding?.dimensions ? ` (${meta.embedding.dimensions}D)` : '') + `<br/>` +
            `Распознавание речи: <strong>${esc(meta.stt?.model || meta.stt?.provider)}</strong><br/>` +
            `Хранилище: ${esc(meta.store?.mode)} / ${esc(meta.store?.vector)} / ${esc(meta.store?.graph)}`;
    } catch { /* ignore */ }

    // Последние материалы
    try {
        const items = await api.content(8);
        if (!items || !items.length) {
            recentBox.innerHTML = emptyState('📭', 'Материалов пока нет', 'Загрузите первый текст, документ или запись.');
        } else {
            recentBox.innerHTML = `<div class="table-wrap"><table class="data">
                <thead><tr><th>Материал</th><th>Тип</th><th>Дата</th></tr></thead>
                <tbody>${items.map((c) => `
                    <tr>
                        <td><a href="#/search?q=${encodeURIComponent(c.sourceId)}">${esc(truncate(c.title || c.sourceId, 60))}</a>
                            <div class="small muted">${esc(c.sourceId)}</div></td>
                        <td>${sourceBadge(c.sourceType, c.metadata)}</td>
                        <td class="small muted">${fmtDateTime(c.createdAt)}</td>
                    </tr>`).join('')}</tbody></table></div>`;
        }
    } catch (e) {
        recentBox.innerHTML = `<div class="notice err">${esc(e.message)}</div>`;
    }
}

function sourceBadge(sourceType, metadata) {
    const channel = metadata && metadata.channel;
    if (channel) {
        const cls = { text: 'text', document: 'doc', voice: 'audio', video: 'video' }[channel] || '';
        const label = { text: 'Текст', document: 'Документ', voice: 'Голос', video: 'Видео' }[channel] || channel;
        return badge(label, cls);
    }
    const cls = { TEXT: 'text', DOCUMENT: 'doc', AUDIO: 'audio' }[sourceType] || '';
    return badge(sourceLabel(sourceType), cls);
}
