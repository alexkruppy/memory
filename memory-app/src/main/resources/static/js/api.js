// Тонкая обёртка над fetch: сессия (JWT), обработка ошибок, загрузка файлов.

const TOKEN_KEY = 'memory.token';
const USER_KEY = 'memory.user';

export class ApiError extends Error {
    constructor(status, code, message, data) {
        super(message);
        this.status = status;
        this.code = code;
        this.data = data;
    }
}

export const session = {
    get token() {
        return localStorage.getItem(TOKEN_KEY);
    },
    get user() {
        try {
            return JSON.parse(localStorage.getItem(USER_KEY) || 'null');
        } catch {
            return null;
        }
    },
    get isAuthenticated() {
        return !!localStorage.getItem(TOKEN_KEY);
    },
    set(token, user) {
        localStorage.setItem(TOKEN_KEY, token);
        localStorage.setItem(USER_KEY, JSON.stringify(user || null));
    },
    clear() {
        localStorage.removeItem(TOKEN_KEY);
        localStorage.removeItem(USER_KEY);
    }
};

async function request(path, { method = 'GET', body, headers = {} } = {}) {
    const h = { Accept: 'application/json', ...headers };
    if (session.token) {
        h['Authorization'] = 'Bearer ' + session.token;
    }
    let payload = body;
    if (body !== undefined && body !== null && !(body instanceof FormData)) {
        h['Content-Type'] = 'application/json';
        payload = JSON.stringify(body);
    }
    let res;
    try {
        res = await fetch(path, { method, headers: h, body: payload });
    } catch (e) {
        throw new ApiError(0, 'NETWORK', 'Сеть недоступна: ' + e.message);
    }
    if (res.status === 401) {
        session.clear();
        if (!location.hash.startsWith('#/login')) {
            location.hash = '#/login';
        }
        throw new ApiError(401, 'UNAUTHORIZED', 'Требуется вход в систему');
    }
    const text = await res.text();
    let data = null;
    if (text) {
        try {
            data = JSON.parse(text);
        } catch {
            data = text;
        }
    }
    if (!res.ok) {
        const code = (data && data.code) || 'ERROR';
        const message = (data && data.message) || ('Ошибка ' + res.status);
        throw new ApiError(res.status, code, message, data);
    }
    return data;
}

// Запрос файла: возвращает blob и имя файла из заголовка Content-Disposition.
async function requestBlob(path, { method = 'GET', body, signal } = {}) {
    const h = {};
    if (session.token) {
        h['Authorization'] = 'Bearer ' + session.token;
    }
    let payload;
    if (body !== undefined && body !== null) {
        h['Content-Type'] = 'application/json';
        payload = JSON.stringify(body);
    }
    let res;
    try {
        res = await fetch(path, { method, headers: h, body: payload, signal });
    } catch (e) {
        if (e && e.name === 'AbortError') throw e;
        throw new ApiError(0, 'NETWORK', 'Сеть недоступна: ' + e.message);
    }
    if (res.status === 401) {
        session.clear();
        if (!location.hash.startsWith('#/login')) {
            location.hash = '#/login';
        }
        throw new ApiError(401, 'UNAUTHORIZED', 'Требуется вход в систему');
    }
    if (!res.ok) {
        let code = 'DOWNLOAD_FAILED';
        let message = 'Ошибка ' + res.status;
        const text = await res.text();
        if (text) {
            try {
                const data = JSON.parse(text);
                if (data && data.code) code = data.code;
                if (data && data.message) message = data.message;
            } catch {
                // не-JSON тело — оставляем сообщение по умолчанию
            }
        }
        throw new ApiError(res.status, code, message);
    }
    const blob = await res.blob();
    return { blob, filename: filenameFromDisposition(res.headers.get('Content-Disposition')) };
}

function filenameFromDisposition(value) {
    if (!value) return null;
    const encoded = /filename\*=UTF-8''([^;]+)/i.exec(value);
    if (encoded) {
        try {
            return decodeURIComponent(encoded[1]);
        } catch {
            return encoded[1];
        }
    }
    const plain = /filename="?([^";]+)"?/i.exec(value);
    return plain ? plain[1] : null;
}

export const api = {
    get: (path) => request(path),
    post: (path, body) => request(path, { method: 'POST', body }),
    upload: (path, formData) => request(path, { method: 'POST', body: formData }),
    download: (path, body) => requestBlob(path, { method: 'POST', body }),

    // --- доменные вызовы ---
    login: (username, password) => request('/api/v1/auth/login', { method: 'POST', body: { username, password } }),
    me: () => request('/api/v1/auth/me'),
    logout: () => request('/api/v1/auth/logout', { method: 'POST' }),

    meta: () => request('/api/v1/meta'),
    stats: () => request('/api/v1/meta/stats'),

    ingestText: (payload) => request('/api/v1/ingest/text', { method: 'POST', body: payload }),

    ask: (question, topK = 8, freeStyle = false, history = [], temperature = null) => {
        const body = { question, topK, freeStyle, history };
        if (temperature !== null && temperature !== undefined && temperature !== '') {
            body.temperature = temperature;
        }
        return request('/api/v1/ask', { method: 'POST', body });
    },

    askHistory: (mode = 'memory') =>
        request('/api/v1/ask/history?mode=' + encodeURIComponent(mode)),

    clearAskHistory: (mode = 'memory') =>
        request('/api/v1/ask/history?mode=' + encodeURIComponent(mode), { method: 'DELETE' }),

    askVoice: (file, topK = 8, freeStyle = false, history = [], temperature = null) => {
        const fd = new FormData();
        fd.append('file', file, file.name || 'question.webm');
        fd.append('topK', String(topK));
        fd.append('freeStyle', String(!!freeStyle));
        fd.append('language', 'ru');
        if (history && history.length) fd.append('history', JSON.stringify(history));
        if (temperature !== null && temperature !== undefined && temperature !== '') {
            fd.append('temperature', String(temperature));
        }
        return request('/api/v1/ask/voice', { method: 'POST', body: fd });
    },

    // Озвучка ответа серверным Silero TTS: возвращает WAV как blob.
    speech: (text, signal) => requestBlob('/api/v1/tts', { method: 'POST', body: { text }, signal }),

    search: (q, opts = {}) => {
        const p = new URLSearchParams({ q, topK: opts.topK ?? 10 });
        if (opts.types) p.set('types', opts.types);
        if (opts.entityId) p.set('entityId', opts.entityId);
        if (opts.graphDepth != null) p.set('graphDepth', opts.graphDepth);
        return request('/api/v1/search?' + p.toString());
    },

    entities: (limit = 200) => request('/api/v1/knowledge/entities?limit=' + limit),
    facts: (limit = 200, query) =>
        request('/api/v1/knowledge/facts?limit=' + limit + (query ? '&query=' + encodeURIComponent(query) : '')),
    relations: (limit = 200) => request('/api/v1/knowledge/relations?limit=' + limit),
    mergeCandidates: (status = 'PENDING', limit = 200) =>
        request('/api/v1/knowledge/merge-candidates?status=' + encodeURIComponent(status) + '&limit=' + limit),
    scanMergeCandidates: () => request('/api/v1/knowledge/merge-candidates/scan', { method: 'POST' }),
    approveMergeCandidate: (id) =>
        request('/api/v1/knowledge/merge-candidates/' + encodeURIComponent(id) + '/approve', { method: 'POST' }),
    rejectMergeCandidate: (id) =>
        request('/api/v1/knowledge/merge-candidates/' + encodeURIComponent(id) + '/reject', { method: 'POST' }),
    mergeEntities: (sourceId, targetId) =>
        request('/api/v1/knowledge/entities/' + encodeURIComponent(sourceId) + '/merge/'
            + encodeURIComponent(targetId), { method: 'POST' }),
    ontology: () => request('/api/v1/ontology'),

    content: (limit = 50) => request('/api/v1/content?limit=' + limit),
    contentById: (id) => request('/api/v1/content/' + encodeURIComponent(id)),

    drafts: (limit = 50) => request('/api/v1/contract/drafts?limit=' + limit),
    draft: (id) => request('/api/v1/contract/drafts/' + encodeURIComponent(id)),
    makeDraft: (payload) => request('/api/v1/contract/draft', { method: 'POST', body: payload }),
    exportDraft: (draft, format = 'docx') =>
        requestBlob('/api/v1/contract/export?format=' + encodeURIComponent(format), { method: 'POST', body: draft })
};
