import { api, session } from '../api.js';
import { esc } from '../ui.js';

export async function mountLogin(root) {
    root.className = '';
    root.innerHTML = `
    <div class="login-wrap">
        <section class="login-hero">
            <div>
                <div class="logo"><span class="mark">М</span><span>Память</span></div>
                <h1>Корпоративная память,<br/>которая помнит всё</h1>
                <p>Принимайте knowledge из текста, документов, голоса и видео.
                   Система извлекает сущности и факты, строит граф связей и готовит
                   черновики договоров со ссылками на источники.</p>
                <div class="chips">
                    <span class="chip">📝 Текст</span>
                    <span class="chip">📎 Документы</span>
                    <span class="chip">🎙️ Голос</span>
                    <span class="chip">🎬 Видео</span>
                    <span class="chip">🔎 Гибридный поиск</span>
                </div>
            </div>
            <div class="small" style="color:#a5b4fc">GigaChat · pgvector · Neo4j · Whisper</div>
        </section>
        <section class="login-form-side">
            <div class="login-card">
                <h2>Вход в систему</h2>
                <p class="sub">Войдите, чтобы работать с памятью организации.</p>
                <div class="notice err" id="login-error" hidden></div>
                <form id="login-form" autocomplete="on">
                    <div class="field">
                        <label for="username">Логин</label>
                        <input class="input" id="username" name="username" autocomplete="username" required autofocus/>
                    </div>
                    <div class="field">
                        <label for="password">Пароль</label>
                        <input class="input" id="password" name="password" type="password" autocomplete="current-password" required/>
                    </div>
                    <button class="btn block" type="submit">Войти</button>
                </form>
                <p class="small muted mt">По умолчанию: <span class="mono">admin / admin123</span> — смените пароль в продакшене.</p>
            </div>
        </section>
    </div>`;

    const form = root.querySelector('#login-form');
    const errorBox = root.querySelector('#login-error');
    const button = form.querySelector('button[type=submit]');

    form.addEventListener('submit', async (e) => {
        e.preventDefault();
        errorBox.hidden = true;
        button.disabled = true;
        button.textContent = 'Вход…';
        try {
            const res = await api.login(form.username.value.trim(), form.password.value);
            session.set(res.token, res.user);
            location.hash = '#/dashboard';
        } catch (ex) {
            errorBox.innerHTML = esc(ex.message);
            errorBox.hidden = false;
            button.disabled = false;
            button.textContent = 'Войти';
        }
    });
}
