import { api } from '../api.js';
import { esc, kindLabel, badge, pct, emptyState, spinner, truncate, fmtDate } from '../ui.js';

export async function mountKnowledge(root) {
    root.innerHTML = `
        <div class="row mb">
            <div class="tabs" id="ktabs">
                <button data-t="graph" class="active">Граф</button>
                <button data-t="entities">Сущности</button>
                <button data-t="facts">Факты</button>
                <button data-t="relations">Связи</button>
                <button data-t="duplicates">Дубли</button>
                <button data-t="ontology">Онтология</button>
            </div>
            <div class="spacer" style="flex:1"></div>
            <input class="input" id="kfilter" placeholder="Фильтр..." style="max-width:280px"/>
            <button class="btn ghost sm" id="krefresh">Обновить</button>
        </div>
        <div id="kbody">${spinner()}</div>`;

    const tabs = root.querySelector('#ktabs');
    const body = root.querySelector('#kbody');
    const filter = root.querySelector('#kfilter');
    let current = 'graph';
    let cache = { entities: [], facts: [], relations: [], candidates: [], ontology: null };

    async function load(kind) {
        body.innerHTML = spinner();
        try {
            const needEntities = ['graph', 'entities'].includes(kind);
            const needRelations = ['graph', 'relations'].includes(kind);
            const needFacts = ['graph', 'facts'].includes(kind);
            const [entities, relations, facts, candidates, ontology] = await Promise.all([
                needEntities ? (cache.entities.length ? Promise.resolve(cache.entities) : api.entities(500)) : Promise.resolve(null),
                needRelations ? (cache.relations.length ? Promise.resolve(cache.relations) : api.relations(500)) : Promise.resolve(null),
                needFacts ? (cache.facts.length ? Promise.resolve(cache.facts) : api.facts(500)) : Promise.resolve(null),
                kind === 'duplicates' ? api.mergeCandidates('PENDING', 200) : Promise.resolve(null),
                kind === 'ontology' ? (cache.ontology ? Promise.resolve(cache.ontology) : api.ontology()) : Promise.resolve(null),
            ]);
            if (entities) cache.entities = entities;
            if (relations) cache.relations = relations;
            if (facts) cache.facts = facts;
            if (candidates) cache.candidates = candidates;
            if (ontology) cache.ontology = ontology;
            render(kind);
        } catch (e) {
            body.innerHTML = `<div class="notice err">${esc(e.message)}</div>`;
        }
    }

    async function refresh() {
        body.innerHTML = spinner();
        try {
            const [entities, relations, facts] = await Promise.all([api.entities(500), api.relations(500), api.facts(500)]);
            cache.entities = entities;
            cache.relations = relations;
            cache.facts = facts;
            if (current === 'duplicates') cache.candidates = await api.mergeCandidates('PENDING', 200);
            if (current === 'ontology') cache.ontology = await api.ontology();
            render(current);
        } catch (e) {
            body.innerHTML = `<div class="notice err">${esc(e.message)}</div>`;
        }
    }

    function filtered(list) {
        const need = (filter.value || '').trim().toLowerCase();
        if (!need) return list;
        return list.filter((r) => JSON.stringify(r).toLowerCase().includes(need));
    }

    function abortGraph() {
        if (root._graphAbort) {
            root._graphAbort.abort();
            root._graphAbort = null;
        }
    }

    function render(kind) {
        if (kind === 'graph') return renderGraph();
        if (kind === 'ontology') return renderOntology();
        abortGraph();
        if (kind === 'duplicates') return renderDuplicates();
        const rows = filtered(cache[kind] || []);
        if (!rows.length) {
            body.innerHTML = emptyState('Пусто', 'Нет данных для отображения', 'Загрузите материалы во вкладке «Загрузка», затем обновите.');
            return;
        }
        if (kind === 'entities') {
            body.innerHTML = `<div class="card flush"><div class="table-wrap"><table class="data">
                <thead><tr><th>Сущность</th><th>Тип</th><th>Онтология</th><th>Алиасы</th><th>Уверенность</th><th>Источник</th></tr></thead>
                <tbody>${rows.map((e) => {
                    const ontologyLabel = e.attributes?.ontologyLabel || '—';
                    const ontologyPath = e.attributes?.ontologyPath || '';
                    return `
                    <tr>
                        <td><strong>${esc(e.name)}</strong><div class="small muted mono">${esc(e.id)}</div></td>
                        <td>${badge(kindLabel(e.kind), 'brand')}</td>
                        <td>${esc(ontologyLabel)}${ontologyPath ? `<div class="small muted mono">${esc(ontologyPath)}</div>` : ''}</td>
                        <td class="small muted">${esc((e.aliases || []).join(', ') || '—')}</td>
                        <td>${confCell(e.confidence)}</td>
                        <td class="small mono">${esc(e.sourceId || '—')}</td>
                    </tr>`;
                }).join('')}</tbody></table></div></div>`;
        } else if (kind === 'facts') {
            body.innerHTML = `<div class="card flush"><div class="table-wrap"><table class="data">
                <thead><tr><th>Субъект</th><th>Предикат</th><th>Значение</th><th>Уверенность</th><th>Дата</th></tr></thead>
                <tbody>${rows.map((f) => `
                    <tr>
                        <td>${esc(f.subjectName || f.subjectId)}</td>
                        <td>${badge(esc(f.predicate))}</td>
                        <td class="pre">${esc(truncate(f.objectText || f.value || '', 140))}</td>
                        <td>${confCell(f.confidence)}</td>
                        <td class="small muted">${fmtDate(f.createdAt)}</td>
                    </tr>`).join('')}</tbody></table></div></div>`;
        } else {
            body.innerHTML = `<div class="card flush"><div class="table-wrap"><table class="data">
                <thead><tr><th>Откуда</th><th>Тип связи</th><th>Куда</th><th>Уверенность</th></tr></thead>
                <tbody>${rows.map((r) => `
                    <tr>
                        <td><strong>${esc(r.fromEntityName || r.fromEntityId)}</strong></td>
                        <td>${badge(kindLabel(r.kind || r.predicate), 'brand')}</td>
                        <td><strong>${esc(r.toEntityName || r.toEntityId)}</strong></td>
                        <td>${confCell(r.confidence)}</td>
                    </tr>`).join('')}</tbody></table></div></div>`;
        }
    }

    function renderDuplicates() {
        const rows = filtered(cache.candidates || []);
        const header = `<div class="card mb">
            <div class="row" style="justify-content:space-between;gap:12px;align-items:center;flex-wrap:wrap">
                <div>
                    <div style="font-weight:600;font-size:16px">Проверка дублей и опечаток</div>
                    <div class="small muted">Уверенные совпадения объединяются автоматически, спорные пары ждут решения. В очереди: ${(cache.candidates || []).length}.</div>
                </div>
                <button class="btn sm" id="scanDuplicates">Найти дубли в базе</button>
            </div>
        </div>`;
        if (!rows.length) {
            body.innerHTML = header + emptyState('Дублей нет', 'Очередь проверки пуста',
                'Нажмите «Найти дубли в базе» или загрузите новые материалы — система проверит написания и онтологию.');
            wireDuplicateActions();
            return;
        }
        body.innerHTML = header + `<div class="card flush"><div class="table-wrap"><table class="data">
            <thead><tr><th>Новая сущность</th><th>Похожа на</th><th>Сходство</th><th>Причина</th><th>Действия</th></tr></thead>
            <tbody>${rows.map((c) => `
                <tr>
                    <td><strong>${esc(c.sourceName || c.sourceEntityId)}</strong>
                        <div class="small muted">${esc(kindLabel(c.sourceKind))} · <span class="mono">${esc(c.sourceEntityId)}</span></div></td>
                    <td><strong>${esc(c.targetName || c.targetEntityId)}</strong>
                        <div class="small muted">${esc(kindLabel(c.targetKind))} · <span class="mono">${esc(c.targetEntityId)}</span></div></td>
                    <td>${pct(c.score)}%</td>
                    <td class="small muted">${esc(c.reason || '')}</td>
                    <td>
                        <div class="row" style="gap:6px;flex-wrap:wrap">
                            <button class="btn sm" data-merge-action="approve" data-id="${esc(c.id)}">Объединить</button>
                            <button class="btn ghost sm" data-merge-action="reject" data-id="${esc(c.id)}">Разные</button>
                        </div>
                    </td>
                </tr>`).join('')}</tbody></table></div></div>`;
        wireDuplicateActions();
    }

    function wireDuplicateActions() {
        const scan = body.querySelector('#scanDuplicates');
        if (scan) {
            scan.addEventListener('click', async () => {
                scan.disabled = true;
                scan.textContent = 'Поиск...';
                try {
                    await api.scanMergeCandidates();
                    await refresh();
                } catch (e) {
                    scan.disabled = false;
                    scan.textContent = 'Найти дубли в базе';
                    const notice = document.createElement('div');
                    notice.className = 'notice err';
                    notice.style.marginBottom = '12px';
                    notice.textContent = e.message;
                    body.prepend(notice);
                }
            });
        }
        body.querySelectorAll('[data-merge-action]').forEach((btn) => {
            btn.addEventListener('click', async () => {
                const action = btn.dataset.mergeAction;
                const id = btn.dataset.id;
                body.querySelectorAll('[data-merge-action], #scanDuplicates').forEach((b) => { b.disabled = true; });
                try {
                    if (action === 'approve') {
                        await api.approveMergeCandidate(id);
                    } else {
                        await api.rejectMergeCandidate(id);
                    }
                    await refresh();
                } catch (e) {
                    body.querySelectorAll('[data-merge-action], #scanDuplicates').forEach((b) => { b.disabled = false; });
                    const notice = document.createElement('div');
                    notice.className = 'notice err';
                    notice.style.marginBottom = '12px';
                    notice.textContent = e.message;
                    body.prepend(notice);
                }
            });
        });
    }

    function renderOntology() {
        const o = cache.ontology;
        if (!o) {
            body.innerHTML = emptyState('Онтология недоступна', 'Нет данных', 'Обновите страницу.');
            return;
        }
        const need = (filter.value || '').trim().toLowerCase();
        const matches = (value) => !need || JSON.stringify(value).toLowerCase().includes(need);
        const classes = (o.classes || []).filter(matches);
        const relations = (o.relations || []).filter(matches);
        const terms = (o.terms || []).filter(matches);
        body.innerHTML = `
            <div class="card mb">
                <div style="font-weight:600;font-size:16px">Онтология · версия ${esc(o.version || '—')}</div>
                <div class="small muted" style="margin-top:4px">${esc(o.description || '')}</div>
                <div class="small muted" style="margin-top:6px">Классов: ${(o.classes || []).length} · Терминов: ${(o.terms || []).length} · Типов связей: ${(o.relations || []).length}</div>
            </div>
            <div class="card flush mb"><div class="table-wrap"><table class="data">
                <thead><tr><th>Класс</th><th>Название</th><th>Родитель</th><th>Тип сущности</th><th>Путь</th></tr></thead>
                <tbody>${classes.map((c) => `
                    <tr><td class="mono">${esc(c.id)}</td><td>${esc(c.label)}</td><td class="mono">${esc(c.parent || '—')}</td>
                        <td>${badge(kindLabel(c.kind), 'brand')}</td><td class="small muted mono">${esc(c.path || c.id)}</td></tr>`).join('')}</tbody>
            </table></div></div>
            <div class="card flush mb"><div class="table-wrap"><table class="data">
                <thead><tr><th>Термин</th><th>Класс</th><th>Тип</th><th>Синонимы и варианты</th></tr></thead>
                <tbody>${terms.map((t) => `
                    <tr><td><strong>${esc(t.canonical)}</strong></td><td class="mono">${esc(t.classId)}</td>
                        <td>${badge(kindLabel(t.kind), 'brand')}</td>
                        <td class="small muted">${esc((t.aliases || []).join(', ') || '—')}</td></tr>`).join('')}</tbody>
            </table></div></div>
            <div class="card flush"><div class="table-wrap"><table class="data">
                <thead><tr><th>Связь</th><th>Название</th><th>Тип</th><th>Домен</th><th>Диапазон</th></tr></thead>
                <tbody>${relations.map((r) => `
                    <tr><td class="mono">${esc(r.id)}</td><td>${esc(r.label || '—')}</td>
                        <td>${badge(kindLabel(r.kind), 'brand')}</td>
                        <td class="small muted">${esc((r.domains || []).join(', ') || '—')}</td>
                        <td class="small muted">${esc((r.ranges || []).join(', ') || '—')}</td></tr>`).join('')}</tbody>
            </table></div></div>`;
    }

    function colorFor(kind) {
        const k = (kind || '').toUpperCase();
        if (k.includes('PERSON') || k.includes('ЧЕЛ') || k.includes('PER')) return '#8b6cff';
        if (k.includes('ORG') || k.includes('COMP')) return '#00e5ff';
        if (k.includes('CONTRACT') || k.includes('DOC') || k.includes('ДОГ')) return '#ffbe5c';
        if (k.includes('MONEY') || k.includes('AMOUNT') || k.includes('СУМ')) return '#ff4dd8';
        if (k.includes('DATE') || k.includes('TERM') || k.includes('DEADLINE') || k.includes('СРОК')) return '#b18cff';
        return '#5edfff';
    }

    function edgeColor(kind) {
        const k = (kind || '').toUpperCase();
        if (k.includes('PARTY') || k.includes('CONTRACT') || k.includes('СДЕЛК')) return '#ffbe5c';
        if (k.includes('WORK') || k.includes('MEMBER') || k.includes('REPRESENT') || k.includes('РАБОТ')) return '#8b6cff';
        if (k.includes('OWNS') || k.includes('PAY') || k.includes('ВЛАД')) return '#36e6b4';
        if (k.includes('RELATED') || k.includes('MENTION') || k.includes('СВЯЗ')) return '#7f9cbf';
        return '#3e6d9e';
    }

    function renderGraph() {
        const entities = filtered(cache.entities);
        const rels = filtered(cache.relations);
        if (!entities.length) {
            abortGraph();
            body.innerHTML = emptyState('Граф пуст', 'Пока нет сущностей для визуализации', 'Загрузите текст, документ, аудио или видео — система извлечёт сущности и связи.');
            return;
        }
        const byId = new Map(entities.map((e) => [e.id, e]));
        for (const r of rels) {
            if (!byId.has(r.fromEntityId)) byId.set(r.fromEntityId, { id: r.fromEntityId, name: r.fromEntityName || r.fromEntityId, kind: 'UNKNOWN' });
            if (!byId.has(r.toEntityId)) byId.set(r.toEntityId, { id: r.toEntityId, name: r.toEntityName || r.toEntityId, kind: 'UNKNOWN' });
        }
        const nodes = Array.from(byId.values());
        const edges = rels.filter((r) => byId.has(r.fromEntityId) && byId.has(r.toEntityId));

        const w = Math.max(900, body.clientWidth || 900);
        const h = 640;
        const cx = w / 2, cy = h / 2;
        const n = nodes.length;
        const radius = n === 1 ? 0 : Math.max(110, Math.min(w, h) * 0.34);

        const degree = new Map(nodes.map((node) => [node.id, 0]));
        for (const r of edges) {
            degree.set(r.fromEntityId, (degree.get(r.fromEntityId) || 0) + 1);
            degree.set(r.toEntityId, (degree.get(r.toEntityId) || 0) + 1);
        }

        const pos = new Map();
        nodes.forEach((node, i) => {
            const a = (Math.PI * 2 * i) / Math.max(n, 1) - Math.PI / 2;
            const x = cx + radius * Math.cos(a);
            const y = cy + radius * Math.sin(a);
            pos.set(node.id, { x, y, baseX: x, baseY: y });
        });

        // Простая детерминированная force-directed раскладка: отталкивание узлов,
        // притяжение по связям и слабое стягивание к центру.
        if (n > 1) {
            const iterations = n <= 30 ? 240 : (n <= 80 ? 140 : 70);
            const k = Math.sqrt((w * h) / n) * 0.55;
            const pad = 74;
            for (let it = 0; it < iterations; it++) {
                const disp = new Map(nodes.map((node) => [node.id, { x: 0, y: 0 }]));
                for (let i = 0; i < n; i++) {
                    for (let j = i + 1; j < n; j++) {
                        const a = pos.get(nodes[i].id), b = pos.get(nodes[j].id);
                        let dx = a.x - b.x, dy = a.y - b.y;
                        let d = Math.hypot(dx, dy);
                        if (d < 0.01) {
                            dx = (i - j) * 0.13 + 0.7;
                            dy = (i + j) * 0.09 + 0.3;
                            d = Math.hypot(dx, dy) || 1;
                        }
                        const force = (k * k) / d * 0.35;
                        const fx = (dx / d) * force, fy = (dy / d) * force;
                        const da = disp.get(nodes[i].id), db = disp.get(nodes[j].id);
                        da.x += fx; da.y += fy;
                        db.x -= fx; db.y -= fy;
                    }
                }
                for (const r of edges) {
                    const a = pos.get(r.fromEntityId), b = pos.get(r.toEntityId);
                    if (!a || !b) continue;
                    const dx = b.x - a.x, dy = b.y - a.y;
                    const d = Math.max(1, Math.hypot(dx, dy));
                    const force = (d - k) * 0.08;
                    const fx = (dx / d) * force, fy = (dy / d) * force;
                    const da = disp.get(r.fromEntityId), db = disp.get(r.toEntityId);
                    if (da && db) {
                        da.x += fx; da.y += fy;
                        db.x -= fx; db.y -= fy;
                    }
                }
                for (const node of nodes) {
                    const p = pos.get(node.id), dd = disp.get(node.id);
                    dd.x += (cx - p.x) * 0.008;
                    dd.y += (cy - p.y) * 0.008;
                    const len = Math.max(1, Math.hypot(dd.x, dd.y));
                    const step = Math.min(len, 24) * 0.45;
                    p.x += (dd.x / len) * step;
                    p.y += (dd.y / len) * step;
                    p.x = Math.max(pad, Math.min(w - pad, p.x));
                    p.y = Math.max(pad + 10, Math.min(h - pad, p.y));
                }
            }
            // Вписываем итоговую раскладку в DOM-область графа.
            let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity;
            for (const p of pos.values()) {
                minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
                minY = Math.min(minY, p.y); maxY = Math.max(maxY, p.y);
            }
            const bw = Math.max(1, maxX - minX), bh = Math.max(1, maxY - minY);
            const fitScale = Math.min(1, (w - 170) / bw, (h - 170) / bh);
            const ox = (w - bw * fitScale) / 2 - minX * fitScale;
            const oy = (h - bh * fitScale) / 2 - minY * fitScale;
            for (const p of pos.values()) {
                p.x = p.x * fitScale + ox;
                p.y = p.y * fitScale + oy;
                p.baseX = p.x;
                p.baseY = p.y;
            }
        } else {
            const p = pos.get(nodes[0].id);
            p.x = cx; p.y = cy; p.baseX = cx; p.baseY = cy;
        }

        const radiusOf = (id) => 15 + Math.min(12, (degree.get(id) || 0) * 2.4);
        const showEdgeLabels = edges.length <= 40;

        const kinds = [];
        const kindSeen = new Set();
        for (const node of nodes) {
            const key = node.kind || 'UNKNOWN';
            if (!kindSeen.has(key)) {
                kindSeen.add(key);
                kinds.push(key);
            }
        }

        const edgeSvg = edges.map((r) => {
            const a = pos.get(r.fromEntityId), b = pos.get(r.toEntityId);
            if (!a || !b) return '';
            const mx = (a.x + b.x) / 2, my = (a.y + b.y) / 2;
            const label = kindLabel(r.kind || r.predicate || 'связь');
            const labelSvg = showEdgeLabels
                ? `<text x="${mx}" y="${my - 4}" text-anchor="middle" font-size="10" fill="#b6c6e0" style="paint-order:stroke;stroke:#0b1220;stroke-width:3px;stroke-linejoin:round;pointer-events:none">${esc(label)}</text>`
                : '';
            return `
              <g class="graph-edge" data-from="${esc(r.fromEntityId)}" data-to="${esc(r.toEntityId)}">
                <line x1="${a.x}" y1="${a.y}" x2="${b.x}" y2="${b.y}" stroke="${edgeColor(r.kind || r.predicate)}" stroke-opacity="0.68" stroke-width="1.8"/>
                ${labelSvg}
              </g>`;
        }).join('');

        const nodeSvg = nodes.map((node) => {
            const p = pos.get(node.id);
            const color = colorFor(node.kind);
            const r = radiusOf(node.id);
            const label = truncate(node.name || node.id, 28);
            return `
              <g class="graph-node" data-id="${esc(node.id)}" style="cursor:grab">
                <circle class="node-hit" cx="${p.x}" cy="${p.y}" r="${r + 8}" fill="transparent"/>
                <circle class="node-halo" cx="${p.x}" cy="${p.y}" r="${r + 5}" fill="${color}" fill-opacity="0.08"/>
                <circle class="node-ring" cx="${p.x}" cy="${p.y}" r="${r}" fill="${color}" fill-opacity="0.2" stroke="${color}" stroke-width="2"/>
                <circle cx="${p.x}" cy="${p.y}" r="4.5" fill="${color}"/>
                <text x="${p.x}" y="${p.y - r - 8}" text-anchor="middle" font-size="11" fill="#e6eefc" style="paint-order:stroke;stroke:#0b1220;stroke-width:3px;stroke-linejoin:round;pointer-events:none">${esc(label)}</text>
                <text x="${p.x}" y="${p.y + r + 15}" text-anchor="middle" font-size="9" fill="#9fb3d9" style="paint-order:stroke;stroke:#0b1220;stroke-width:3px;stroke-linejoin:round;pointer-events:none">${esc(kindLabel(node.kind))}</text>
              </g>`;
        }).join('');

        const legend = kinds.slice(0, 8).map((kind) => `
            <span style="display:inline-flex;align-items:center;gap:6px" class="small muted">
                <span style="width:10px;height:10px;border-radius:50%;background:${colorFor(kind)};display:inline-block"></span>${esc(kindLabel(kind))}
            </span>`).join('');

        body.innerHTML = `
          <div class="card">
            <div class="row mb" style="justify-content:space-between;align-items:center;gap:12px;flex-wrap:wrap">
              <div>
                <div style="font-weight:600;font-size:16px">Граф знаний</div>
                <div class="small muted">Сущности: ${nodes.length} · Связи: ${edges.length}. Узлы можно перетаскивать, клик — детали.</div>
              </div>
              <div class="graph-toolbar" style="display:flex;gap:6px;align-items:center;flex-wrap:wrap">
                <button class="btn ghost sm" id="graph-zoom-in" title="Приблизить">＋</button>
                <button class="btn ghost sm" id="graph-zoom-out" title="Отдалить">－</button>
                <button class="btn ghost sm" id="graph-fit" title="Вписать граф в экран">Показать весь граф</button>
                <button class="btn ghost sm" id="graph-reset" title="Сбросить масштаб и сдвиг">Сброс вида</button>
                <button class="btn ghost sm" id="graph-relayout" title="Вернуть узлы на раскладку">Сбросить раскладку</button>
              </div>
            </div>
            <div id="graph-wrap" style="width:100%;height:${h}px;overflow:hidden;border:1px solid rgba(0,229,255,.16);border-radius:12px;background:radial-gradient(circle at 50% 30%, rgba(0,229,255,.09) 0%, #070c1d 68%);position:relative;box-shadow:inset 0 0 46px rgba(0,229,255,.035)">
              <svg id="graph-svg" viewBox="0 0 ${w} ${h}" preserveAspectRatio="xMidYMid meet" style="display:block;width:100%;height:100%;user-select:none;cursor:grab">
                <g id="graph-viewport">
                  ${edgeSvg}
                  ${nodeSvg}
                </g>
              </svg>
            </div>
            <div class="row mt" style="justify-content:space-between;gap:12px;align-items:center;flex-wrap:wrap">
              <div class="small muted">Масштаб: колесо мыши · Сдвиг сцены: перетаскивание за фон · Узлы: перетаскивание мышкой</div>
              <div class="row" style="gap:12px;flex-wrap:wrap">${legend}</div>
            </div>
            <div id="graph-details" class="notice" style="margin-top:12px">Выберите узел графа, чтобы увидеть детали сущности и связанные факты.</div>
          </div>`;

        wireGraphInteractions(root, nodes, cache.facts, pos, w, h);
    }

    function wireGraphInteractions(root, nodes, facts, pos, w, h) {
        const svg = root.querySelector('#graph-svg');
        const viewport = root.querySelector('#graph-viewport');
        const details = root.querySelector('#graph-details');
        if (!svg || !viewport) return;
        abortGraph();
        const ac = new AbortController();
        root._graphAbort = ac;
        const signal = ac.signal;

        let scale = 1, tx = 0, ty = 0;
        let panning = false, panStart = null;
        let nodeDrag = null;
        let suppressClickUntil = 0;
        let selectedId = null;

        const apply = () => viewport.setAttribute('transform', `translate(${tx} ${ty}) scale(${scale})`);
        const clampScale = (value) => Math.min(4, Math.max(0.3, value));
        const svgPoint = (e) => {
            const ctm = svg.getScreenCTM();
            if (!ctm) return { x: e.clientX, y: e.clientY };
            const pt = svg.createSVGPoint();
            pt.x = e.clientX;
            pt.y = e.clientY;
            const p = pt.matrixTransform(ctm.inverse());
            return { x: p.x, y: p.y };
        };
        const graphPoint = (e) => {
            const p = svgPoint(e);
            return { x: (p.x - tx) / scale, y: (p.y - ty) / scale };
        };
        const updateEdges = (id) => {
            svg.querySelectorAll('.graph-edge').forEach((g) => {
                const from = g.getAttribute('data-from');
                const to = g.getAttribute('data-to');
                if (from !== id && to !== id) return;
                const a = pos.get(from), b = pos.get(to);
                if (!a || !b) return;
                const line = g.querySelector('line');
                const label = g.querySelector('text');
                if (line) {
                    line.setAttribute('x1', a.x);
                    line.setAttribute('y1', a.y);
                    line.setAttribute('x2', b.x);
                    line.setAttribute('y2', b.y);
                }
                if (label) {
                    label.setAttribute('x', (a.x + b.x) / 2);
                    label.setAttribute('y', (a.y + b.y) / 2 - 4);
                }
            });
        };
        const selectNode = (id) => {
            selectedId = id;
            svg.querySelectorAll('.graph-node').forEach((g) => {
                const on = g.getAttribute('data-id') === id;
                g.classList.toggle('selected', on);
                const ring = g.querySelector('.node-ring');
                if (ring) ring.setAttribute('stroke-width', on ? '4' : '2');
            });
        };
        const zoomBy = (factor) => {
            const gx = (w / 2 - tx) / scale;
            const gy = (h / 2 - ty) / scale;
            scale = clampScale(scale * factor);
            tx = w / 2 - gx * scale;
            ty = h / 2 - gy * scale;
            apply();
        };
        const fit = () => {
            const pts = Array.from(pos.values());
            if (!pts.length) return;
            let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity;
            for (const p of pts) {
                minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
                minY = Math.min(minY, p.y); maxY = Math.max(maxY, p.y);
            }
            const bw = Math.max(1, maxX - minX), bh = Math.max(1, maxY - minY);
            const padding = 80;
            scale = clampScale(Math.min((w - padding * 2) / bw, (h - padding * 2) / bh));
            const ccx = (minX + maxX) / 2, ccy = (minY + maxY) / 2;
            tx = w / 2 - ccx * scale;
            ty = h / 2 - ccy * scale;
            apply();
        };
        const resetView = () => {
            scale = 1; tx = 0; ty = 0;
            apply();
        };

        root.querySelector('#graph-zoom-in')?.addEventListener('click', () => zoomBy(1.2), { signal });
        root.querySelector('#graph-zoom-out')?.addEventListener('click', () => zoomBy(1 / 1.2), { signal });
        root.querySelector('#graph-fit')?.addEventListener('click', fit, { signal });
        root.querySelector('#graph-reset')?.addEventListener('click', resetView, { signal });
        root.querySelector('#graph-relayout')?.addEventListener('click', () => renderGraph(), { signal });

        svg.addEventListener('wheel', (e) => {
            e.preventDefault();
            const p = svgPoint(e);
            const gx = (p.x - tx) / scale;
            const gy = (p.y - ty) / scale;
            const factor = e.deltaY < 0 ? 1.1 : 0.9;
            scale = clampScale(scale * factor);
            tx = p.x - gx * scale;
            ty = p.y - gy * scale;
            apply();
        }, { passive: false, signal });

        svg.addEventListener('mousedown', (e) => {
            if (e.button !== 0) return;
            if (e.target.closest('.graph-node')) return;
            panning = true;
            const p = svgPoint(e);
            panStart = { x: p.x - tx, y: p.y - ty };
            svg.style.cursor = 'grabbing';
            e.preventDefault();
        }, { signal });

        svg.querySelectorAll('.graph-node').forEach((el) => {
            el.addEventListener('mousedown', (e) => {
                if (e.button !== 0) return;
                e.stopPropagation();
                e.preventDefault();
                const id = el.getAttribute('data-id');
                const cur = pos.get(id);
                if (!cur) return;
                nodeDrag = {
                    id: id,
                    el: el,
                    startPointer: graphPoint(e),
                    startX: cur.x,
                    startY: cur.y,
                    moved: false
                };
                el.style.cursor = 'grabbing';
                el.classList.add('dragging');
            }, { signal });
        });

        window.addEventListener('mousemove', (e) => {
            if (nodeDrag) {
                const p = graphPoint(e);
                const dx = p.x - nodeDrag.startPointer.x;
                const dy = p.y - nodeDrag.startPointer.y;
                if (Math.abs(dx) + Math.abs(dy) > 3) nodeDrag.moved = true;
                const cur = pos.get(nodeDrag.id);
                if (!cur) return;
                cur.x = nodeDrag.startX + dx;
                cur.y = nodeDrag.startY + dy;
                nodeDrag.el.setAttribute('transform', `translate(${cur.x - cur.baseX} ${cur.y - cur.baseY})`);
                updateEdges(nodeDrag.id);
                return;
            }
            if (!panning || !panStart) return;
            const p = svgPoint(e);
            tx = p.x - panStart.x;
            ty = p.y - panStart.y;
            apply();
        }, { signal });

        window.addEventListener('mouseup', () => {
            if (nodeDrag) {
                if (nodeDrag.moved) suppressClickUntil = Date.now() + 300;
                nodeDrag.el.style.cursor = 'grab';
                nodeDrag.el.classList.remove('dragging');
                nodeDrag = null;
            }
            if (panning) {
                panning = false;
                svg.style.cursor = 'grab';
            }
            panStart = null;
        }, { signal });

        svg.querySelectorAll('.graph-node').forEach((el) => {
            el.addEventListener('click', () => {
                if (Date.now() < suppressClickUntil) return;
                const id = el.getAttribute('data-id');
                const node = nodes.find((n) => n.id === id);
                if (!node) return;
                selectNode(id);
                const related = (facts || []).filter((f) => f.subjectId === id || f.objectEntityId === id).slice(0, 8);
                details.innerHTML = `
                  <div style="display:flex;justify-content:space-between;gap:12px;flex-wrap:wrap">
                    <div>
                      <div style="font-weight:700;font-size:15px">${esc(node.name || node.id)}</div>
                      <div class="small muted">Тип: ${esc(kindLabel(node.kind))} · ID: <span class="mono">${esc(node.id)}</span></div>
                      ${node.attributes?.ontologyLabel ? `<div class="small muted">Онтология: ${esc(node.attributes.ontologyLabel)}${node.attributes.ontologyPath ? ` · <span class="mono">${esc(node.attributes.ontologyPath)}</span>` : ''}</div>` : ''}
                      ${node.sourceId ? `<div class="small muted">Источник: <span class="mono">${esc(node.sourceId)}</span></div>` : ''}
                    </div>
                    <div>${confCell(node.confidence ?? 0)}</div>
                  </div>
                  ${related.length ? `<div style="margin-top:10px"><div class="small muted" style="margin-bottom:6px">Связанные факты</div>
                    <ul style="margin:0;padding-left:18px">${related.map((f) => `<li class="small"><strong>${esc(f.subjectName || '')}</strong> ${esc(f.predicate || '')}: ${esc(truncate(f.objectText || f.value || '', 120))}</li>`).join('')}</ul></div>`
                    : `<div class="small muted" style="margin-top:8px">Связанные факты не найдены (откройте вкладку «Факты» для полного списка).</div>`}
                `;
            }, { signal });
        });
    }

    tabs.addEventListener('click', (e) => {
        const btn = e.target.closest('button[data-t]');
        if (!btn) return;
        tabs.querySelectorAll('button').forEach((b) => b.classList.toggle('active', b === btn));
        current = btn.dataset.t;
        load(current);
    });
    filter.addEventListener('input', () => render(current));
    root.querySelector('#krefresh').addEventListener('click', () => refresh());

    await load('graph');

    return () => abortGraph();
}

function confCell(value) {
    const p = pct(value);
    return `<div class="score"><span class="bar"><span style="width:${p}%"></span></span><span>${p}%</span></div>`;
}
