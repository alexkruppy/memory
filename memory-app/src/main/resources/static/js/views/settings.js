import { api, session } from '../api.js';
import { esc, spinner } from '../ui.js';

export async function mountSettings(root) {
    const user = session.user || {};
    root.innerHTML = `
        <div class="grid cols-2" style="align-items:start">
            <div class="card">
                <div class="card-head"><h3>Профиль</h3></div>
                <dl class="kv">
                    <dt>Пользователь</dt><dd>${esc(user.username || '—')}</dd>
                    <dt>Отображаемое имя</dt><dd>${esc(user.displayName || '—')}</dd>
                    <dt>Тенант</dt><dd>${esc(user.tenant || '—')}</dd>
                    <dt>Роль</dt><dd>${esc(user.role || '—')}</dd>
                </dl>
                <div class="mt"><button class="btn ghost" id="relogin">Выйти и войти заново</button></div>
            </div>
            <div class="card">
                <div class="card-head"><h3>Провайдеры и хранилища</h3><div class="spacer"></div>
                    <button class="btn ghost sm" id="meta-refresh">Обновить</button></div>
                <div id="meta">${spinner()}</div>
            </div>
        </div>
        <div class="card mt">
            <div class="card-head"><h3>API и интеграции</h3></div>
            <p class="small muted">Для машинного доступа используйте заголовок <span class="mono">X-API-Key</span>.
               Интерактивная документация доступна по адресу <a href="/swagger-ui.html" target="_blank" rel="noopener">/swagger-ui.html</a>.</p>
            <dl class="kv mt">
                <dt>Вход</dt><dd class="mono">POST /api/v1/auth/login</dd>
                <dt>Профиль</dt><dd class="mono">GET /api/v1/auth/me</dd>
                <dt>Приём текста</dt><dd class="mono">POST /api/v1/ingest/text</dd>
                <dt>Документ</dt><dd class="mono">POST /api/v1/ingest/document</dd>
                <dt>Голос</dt><dd class="mono">POST /api/v1/ingest/voice</dd>
                <dt>Видео</dt><dd class="mono">POST /api/v1/ingest/video</dd>
                <dt>Поиск</dt><dd class="mono">GET /api/v1/search?q=…</dd>
            </dl>
        </div>`;

    async function loadMeta() {
        const box = root.querySelector('#meta');
        box.innerHTML = spinner();
        try {
            const meta = await api.meta();
            box.innerHTML = `
                <dl class="kv">
                    <dt>Приложение</dt><dd>${esc(meta.application)}</dd>
                    <dt>LLM</dt><dd><strong>${esc(meta.llm?.provider)}</strong> · ${esc(meta.llm?.model || '—')}</dd>
                    <dt>Температура LLM</dt><dd>${esc(temperatureInfo(meta.llm?.temperature))}</dd>
                    <dt>Эмбеддинги</dt><dd><strong>${esc(meta.embedding?.model || meta.embedding?.provider)}</strong>${meta.embedding?.dimensions ? ` · ${meta.embedding.dimensions}D` : ''}</dd>
                    <dt>Речь → текст</dt><dd><strong>${esc(meta.stt?.model || meta.stt?.provider)}</strong></dd>
                    <dt>Хранилище</dt><dd>${esc(meta.store?.mode)}</dd>
                    <dt>Векторы</dt><dd>${esc(meta.store?.vector)}</dd>
                    <dt>Граф</dt><dd>${esc(meta.store?.graph)}</dd>
                    <dt>Каналы</dt><dd>${esc((meta.features?.channels || []).join(', '))}</dd>
                </dl>`;
        } catch (e) {
            box.innerHTML = `<div class="notice err">${esc(e.message)}</div>`;
        }
    }

    root.querySelector('#meta-refresh').addEventListener('click', loadMeta);
    root.querySelector('#relogin').addEventListener('click', async () => {
        try { await api.logout(); } catch { /* ignore */ }
        session.clear();
        location.hash = '#/login';
    });

    await loadMeta();
}

function temperatureInfo(info) {
    if (!info) return '—';
    const source = info.source === 'configured' ? 'общая настройка' : 'значения промптов';
    return `${source}: память ${tempNumber(info.memory)} / свободный стиль ${tempNumber(info.free)}`
        + ` (диапазон ${tempNumber(info.min)}–${tempNumber(info.max)})`;
}

function tempNumber(value) {
    const number = Number(value);
    return Number.isFinite(number) ? String(number) : '—';
}
