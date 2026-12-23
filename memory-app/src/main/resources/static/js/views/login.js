import { api, session } from '../api.js';
import { esc } from '../ui.js';

export async function mountLogin(root) {
    root.className = '';
    root.innerHTML = `
    <div class="login-wrap">
        <section class="login-hero">
            <div>
                <div class="login-logo">
                    <img class="brand-logo" src="/assets/logo.webp" alt="Логотип TAIMGEN" width="66" height="45"/>
                    <span class="brand-copy"><strong>TAIMGEN</strong><small>Teal AI Management Generation</small></span>
                </div>
                <h1>Одна память<br/>для всей компании</h1>
                <p>Соединяем документы, голос, видео и переписку в единую память компании.
                   ИИ отвечает с цитатами и источниками, а знания и опыт остаются в организации.</p>
                <div class="chips">
                    <span class="chip">📝 Текст</span>
                    <span class="chip">📎 Документы</span>
                    <span class="chip">🎙️ Голос</span>
                    <span class="chip">🎬 Видео</span>
                    <span class="chip">🔊 Голосовые ответы</span>
                </div>
            </div>
            <div class="login-tech">TAIMGEN · Teal AI Management Generation · проект Intelline</div>
        </section>
        <section class="login-form-side">
            <div class="login-card">
                <div class="login-brand-mobile">
                    <img class="brand-logo" src="/assets/logo.webp" alt="Логотип TAIMGEN" width="46" height="32"/>
                    <span class="brand-copy"><strong>TAIMGEN</strong><small>Teal AI Management Generation</small></span>
                </div>
                <h2>Вход в систему</h2>
                <p class="sub">Доверие. Память. Преемственность.</p>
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
