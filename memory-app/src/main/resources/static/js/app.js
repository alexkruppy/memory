// Точка входа SPA: маршрутизация по hash, каркас (сайдбар + топбар) и монтаж вьюх.
import { session } from './api.js';
import { el, esc } from './ui.js';
import { mountLogin } from './views/login.js';
import { mountDashboard } from './views/dashboard.js';
import { mountIngest } from './views/ingest.js';
import { mountKnowledge } from './views/knowledge.js';
import { mountSearch } from './views/search.js';
import { mountAsk } from './views/ask.js';
import { mountContracts } from './views/contracts.js';
import { mountSettings } from './views/settings.js';

const ROUTES = {
    dashboard: { title: 'Обзор', sub: 'Состояние памяти и быстрые действия', icon: '📊', mount: mountDashboard },
    ingest: { title: 'Загрузка', sub: 'Текст, документы, голос и видео', icon: '➕', mount: mountIngest },
    knowledge: { title: 'Знания', sub: 'Сущности, факты и связи', icon: '🧠', mount: mountKnowledge },
    ask: { title: 'Ответы', sub: 'Ответы на вопросы по памяти с цитатами', icon: '💬', mount: mountAsk },
    search: { title: 'Поиск', sub: 'Гибридный поиск: вектор + текст + граф', icon: '🔎', mount: mountSearch },
    contracts: { title: 'Договоры', sub: 'Черновики на основе памяти', icon: '📄', mount: mountContracts },
    settings: { title: 'Настройки', sub: 'Провайдеры, хранилища и профиль', icon: '⚙️', mount: mountSettings }
};

const NAV = [
    { route: 'dashboard', icon: '📊', label: 'Обзор' },
    { route: 'ingest', icon: '➕', label: 'Загрузка' },
    { route: 'knowledge', icon: '🧠', label: 'Знания' },
    { route: 'ask', icon: '💬', label: 'Ответы' },
    { route: 'search', icon: '🔎', label: 'Поиск' },
    { route: 'contracts', icon: '📄', label: 'Договоры' },
    { route: 'settings', icon: '⚙️', label: 'Настройки' }
];

const root = document.getElementById('app');

function currentRoute() {
    const hash = location.hash.replace(/^#\/?/, '');
    const name = hash.split('?')[0] || '';
    return name;
}

function shell(routeName) {
    const user = session.user || {};
    const initials = (user.displayName || user.username || '?').trim().charAt(0).toUpperCase();
    const navLinks = NAV.map((n) => `
        <a href="#/${n.route}" class="${n.route === routeName ? 'active' : ''}">
            <span class="ico">${n.icon}</span><span>${esc(n.label)}</span>
        </a>`).join('');
    const meta = ROUTES[routeName] || ROUTES.dashboard;

    root.className = 'app';
    root.innerHTML = `
        <aside class="sidebar">
            <div class="brand">
                <img class="brand-logo" src="/assets/logo.webp" alt="Логотип TAIMGEN" width="48" height="33"/>
                <span class="brand-copy"><strong>TAIMGEN</strong><small>Teal AI Management Generation</small></span>
            </div>
            <nav class="nav">
                <div class="group">Работа</div>
                ${navLinks}
            </nav>
            <div class="foot"><strong>TAIMGEN</strong><br/>Доверие. Память. Преемственность.<br/>проект Intelline</div>
        </aside>
        <div class="main">
            <header class="topbar">
                <div>
                    <h1>${esc(meta.title)}</h1>
                    <div class="sub">${esc(meta.sub)}</div>
                </div>
                <div class="spacer"></div>
                <div class="userbox">
                    <div class="who">
                        <div class="name">${esc(user.displayName || user.username || 'Гость')}</div>
                        <div class="tenant">${esc(user.tenant || '')}${user.role ? ' · ' + esc(user.role) : ''}</div>
                    </div>
                    <div class="avatar">${esc(initials)}</div>
                    <button class="btn ghost sm" id="logout">Выйти</button>
                </div>
            </header>
            <main class="content" id="view"></main>
        </div>`;

    root.querySelector('#logout').addEventListener('click', async () => {
        try { await import('./api.js').then((m) => m.api.logout()); } catch { /* ignore */ }
        session.clear();
        location.hash = '#/login';
    });
}

let currentCleanup = null;
const viewCleanups = new WeakMap();

export async function navigate() {
    const route = currentRoute();

    if (!session.isAuthenticated) {
        if (route !== 'login') {
            location.hash = '#/login';
            return;
        }
        root.className = '';
        currentCleanup = await mountLogin(root);
        return;
    }

    if (route === 'login' || route === '') {
        location.hash = '#/dashboard';
        return;
    }

    const meta = ROUTES[route];
    if (!meta) {
        location.hash = '#/dashboard';
        return;
    }

    shell(route);
    const view = root.querySelector('#view');
    const cleanup = await meta.mount(view, { route, navigate });
    if (typeof cleanup === 'function') {
        viewCleanups.set(view, cleanup);
    }
}

window.addEventListener('hashchange', () => {
    // очистка предыдущего вью (например, остановка записи звука)
    const prev = root.querySelector('#view');
    if (prev && viewCleanups.has(prev)) {
        try { viewCleanups.get(prev)(); } catch { /* ignore */ }
    }
    navigate();
});

let started = false;
function start() {
    if (started) return;
    started = true;
    if (!location.hash) {
        location.hash = session.isAuthenticated ? '#/dashboard' : '#/login';
    }
    navigate();
}

if (document.readyState === 'loading') {
    window.addEventListener('DOMContentLoaded', start);
} else {
    start();
}
