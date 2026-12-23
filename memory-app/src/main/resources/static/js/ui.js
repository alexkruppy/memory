// Небольшие UI-хелперы: построение DOM, форматирование, тосты, бейджи.

export function esc(value) {
    if (value === null || value === undefined) return '';
    return String(value)
        .replaceAll('&', '&amp;')
        .replaceAll('<', '&lt;')
        .replaceAll('>', '&gt;')
        .replaceAll('"', '&quot;')
        .replaceAll("'", '&#39;');
}

export function el(html) {
    const t = document.createElement('template');
    t.innerHTML = html.trim();
    return t.content.firstElementChild;
}

export function $(sel, root = document) {
    return root.querySelector(sel);
}

export function on(root, sel, event, handler) {
    root.addEventListener(event, (e) => {
        const target = e.target.closest(sel);
        if (target && root.contains(target)) {
            handler(e, target);
        }
    });
}

export function fmtDate(iso) {
    if (!iso) return '—';
    const d = new Date(iso);
    if (isNaN(d)) return '—';
    return d.toLocaleDateString('ru-RU', { day: '2-digit', month: '2-digit', year: 'numeric' });
}

export function fmtDateTime(iso) {
    if (!iso) return '—';
    const d = new Date(iso);
    if (isNaN(d)) return '—';
    return d.toLocaleString('ru-RU', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' });
}

export function truncate(text, len = 160) {
    if (!text) return '';
    return text.length > len ? text.slice(0, len).trimEnd() + '…' : text;
}

export function pct(value) {
    const num = Number(value);
    if (isNaN(num)) return 0;
    return Math.max(0, Math.min(100, Math.round(num * 100)));
}

const KIND_LABELS = {
    PERSON: 'Человек', ORGANIZATION: 'Организация', COMPANY: 'Компания', CONTRACT: 'Договор',
    DOCUMENT: 'Документ', DATE: 'Дата', MONEY: 'Сумма', LOCATION: 'Место', PRODUCT: 'Продукт',
    ROLE: 'Роль', EVENT: 'Событие', OTHER: 'Прочее',
    // типы фактов
    ATTRIBUTE: 'Атрибут', RELATIONSHIP: 'Отношение', TEMPORAL: 'Время', FINANCIAL: 'Финансы',
    OBLIGATION: 'Обязательство', STATUS: 'Статус', MISC: 'Прочее',
    // типы связей
    WORKS_AT: 'Работает в', OWNS: 'Владеет', PART_OF: 'Входит в', SIGNED: 'Подписал',
    WORKS_FOR: 'Работает на', RELATED_TO: 'Связано с', LOCATED_IN: 'Находится в',
    PARENT_OF: 'Родитель', MEMBER_OF: 'Участник', CONTRACT_PARTY: 'Сторона договора'
};

export function kindLabel(kind) {
    if (!kind) return '—';
    return KIND_LABELS[kind] || kind;
}

const SOURCE_LABELS = { TEXT: 'Текст', DOCUMENT: 'Документ', AUDIO: 'Аудио', EMAIL: 'Письмо', NOTE: 'Заметка' };
export function sourceLabel(type) {
    return SOURCE_LABELS[type] || type || '—';
}

const CHANNEL_LABELS = { text: 'Текст', document: 'Документ', voice: 'Голос', video: 'Видео' };
export function channelLabel(ch) {
    return CHANNEL_LABELS[ch] || ch || '';
}

export function badge(text, variant = '') {
    return `<span class="badge ${variant}">${esc(text)}</span>`;
}

export function scoreBars(componentScores) {
    if (!componentScores) return '';
    const entries = Object.entries(componentScores);
    if (!entries.length) return '';
    const bars = entries.map(([name, val]) => `
        <div class="score">
            <span class="bar"><span style="width:${pct(val)}%"></span></span>
            <span>${esc(name)} ${pct(val)}%</span>
        </div>`).join('');
    return `<div class="scores">${bars}</div>`;
}

export function toast(message, type = 'ok') {
    let box = document.querySelector('.toasts');
    if (!box) {
        box = el('<div class="toasts"></div>');
        document.body.appendChild(box);
    }
    const node = el(`<div class="toast ${type}">${esc(message)}</div>`);
    box.appendChild(node);
    setTimeout(() => {
        node.style.transition = 'opacity .3s';
        node.style.opacity = '0';
        setTimeout(() => node.remove(), 320);
    }, 3600);
}

export function emptyState(icon, title, hint = '') {
    return `<div class="empty"><div class="big">${icon}</div><div><strong>${esc(title)}</strong></div>
        ${hint ? `<div class="small muted">${esc(hint)}</div>` : ''}</div>`;
}

export function spinner(label = 'Загрузка…') {
    return `<div class="empty"><div class="spinner"></div><div class="small muted">${esc(label)}</div></div>`;
}

export function notice(message, type = 'info') {
    return `<div class="notice ${type}">${message}</div>`;
}

export function qs(params) {
    const p = new URLSearchParams();
    Object.entries(params).forEach(([k, v]) => {
        if (v !== null && v !== undefined && v !== '') p.set(k, v);
    });
    return p.toString();
}

// Отправляет форму по Enter из любого поля ввода. В textarea Enter тоже отправляет,
// а Shift+Enter оставляет перенос строки (Ctrl/Cmd+Enter работает всегда).
export function bindFormEnter(form, { submitOnTextarea = true } = {}) {
    if (!form) return;
    form.addEventListener('keydown', (e) => {
        if (e.key !== 'Enter' || e.isComposing || e.keyCode === 229 || e.altKey || e.defaultPrevented) return;
        const target = e.target;
        if (!(target instanceof HTMLElement)) return;
        const tag = target.tagName;
        if (tag !== 'INPUT' && tag !== 'TEXTAREA') return;
        if (tag === 'INPUT' && ['checkbox', 'radio', 'file', 'button', 'submit', 'reset', 'range', 'color'].includes(target.type)) return;

        const wantsSubmit = tag === 'INPUT'
            ? true
            : Boolean(e.ctrlKey || e.metaKey) || (submitOnTextarea && !e.shiftKey);
        if (!wantsSubmit) return;

        const buttons = Array.from(form.querySelectorAll('button[type="submit"], button:not([type])'))
            .filter((b) => !b.disabled);
        if (form.querySelector('button[type="submit"]') && !buttons.length) return;

        e.preventDefault();
        const submitter = buttons[0] || null;
        if (typeof form.requestSubmit === 'function') {
            if (submitter) form.requestSubmit(submitter);
            else form.requestSubmit();
        } else if (submitter) {
            submitter.click();
        } else {
            form.dispatchEvent(new Event('submit', { cancelable: true, bubbles: true }));
        }
    });
}

// Инициирует скачивание blob-файла в браузере.
export function downloadBlob(blob, filename, fallback = 'document') {
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename || fallback;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1500);
}
