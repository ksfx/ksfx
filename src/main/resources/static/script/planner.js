/*
 * Planner Gantt (KSFX issue #23, step 2) - plain SVG, no library: grouped rows (assignee/tracker/
 * label), day/week/month scale, dependency arrows, today line, drag to move/resize, drag from the
 * end dot onto another bar to add a dependency, unplanned issues dropped from the sidebar.
 * All dates are whole days (YYYY-MM-DD, local calendar, no time zones involved).
 */
(function () {
    'use strict';

    var mount = document.getElementById('plannerGantt');
    if (!mount) return;

    var SVG_NS = 'http://www.w3.org/2000/svg';
    var DAY_MS = 86400000;
    var ROW_H = 30, GROUP_H = 26, HEADER_H = 44, LABEL_W = 260;
    var DAY_W = { day: 30, week: 14, month: 4 };
    var PAD_DAYS = { day: 7, week: 14, month: 31 };
    var MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

    var state = { data: null, scale: 'week', rangeStart: 0, days: 0, rows: [], pos: {} };
    var statusEl = document.getElementById('plannerStatus');

    // ---- day arithmetic: a day is an integer (days since 1970-01-01, UTC based so DST never shifts it) ----
    function toDay(iso) { if (!iso) return null; var p = iso.split('-'); return Math.round(Date.UTC(+p[0], +p[1] - 1, +p[2]) / DAY_MS); }
    function toIso(day) { return new Date(day * DAY_MS).toISOString().slice(0, 10); }
    function dateOf(day) { return new Date(day * DAY_MS); }
    function weekday(day) { return (dateOf(day).getUTCDay() + 6) % 7; } // 0 = Monday
    function isoWeek(day) {
        var thursday = day + 3 - weekday(day); // the ISO week belongs to the year of its Thursday
        var jan1 = Math.round(Date.UTC(dateOf(thursday).getUTCFullYear(), 0, 1) / DAY_MS);
        return 1 + Math.floor((thursday - jan1) / 7);
    }
    function fmt(day) { var d = dateOf(day); return pad(d.getUTCDate()) + '.' + pad(d.getUTCMonth() + 1) + '.' + d.getUTCFullYear(); }
    function pad(n) { return n < 10 ? '0' + n : '' + n; }

    function span(issue) {
        var dur = (!issue.milestone && issue.estimateDays > 0) ? issue.estimateDays : 1;
        var s = toDay(issue.startDate), e = toDay(issue.dueDate);
        if (issue.milestone) return e == null ? null : { start: e, end: e, exact: true };
        if (s == null && e == null) return null;
        if (s == null) return { start: e - dur + 1, end: e, exact: false };
        if (e == null) return { start: s, end: s + dur - 1, exact: false };
        return { start: s, end: e, exact: true };
    }

    // ---- networking ----
    function request(method, url, params) {
        var headers = { 'Accept': 'application/json' };
        headers[mount.dataset.csrfHeader] = mount.dataset.csrfToken;
        var body;
        if (params) {
            headers['Content-Type'] = 'application/x-www-form-urlencoded';
            body = Object.keys(params).map(function (k) { return encodeURIComponent(k) + '=' + encodeURIComponent(params[k]); }).join('&');
        }
        return fetch(url, { method: method, headers: method === 'GET' ? { 'Accept': 'application/json' } : headers, body: body, credentials: 'same-origin' })
            .then(function (r) {
                return r.json().catch(function () { return {}; }).then(function (json) {
                    if (!r.ok) throw new Error(json.error || ('Request failed (' + r.status + ')'));
                    return json;
                });
            });
    }
    function issueUrl(id, action) { return mount.dataset.issueUrl + id + '/' + action; }
    function flash(text, isError) {
        statusEl.textContent = text || '';
        statusEl.className = 'planner-status' + (isError ? ' planner-status--error' : '');
        if (text && !isError) setTimeout(function () { if (statusEl.textContent === text) statusEl.textContent = ''; }, 2500);
    }

    function load(keepScroll) {
        var scroller = mount.querySelector('.planner-timeline');
        var scrollLeft = scroller ? scroller.scrollLeft : null;
        return request('GET', mount.dataset.dataUrl).then(function (data) {
            var first = state.data == null;
            state.data = data;
            if (first) state.scale = data.scale || 'week';
            render();
            if (keepScroll && scrollLeft != null) mount.querySelector('.planner-timeline').scrollLeft = scrollLeft;
            else scrollToDay(toDay(data.today) - PAD_DAYS[state.scale]);
        }).catch(function (e) { mount.innerHTML = ''; flash(e.message, true); });
    }

    // ---- rows ----
    function groupOf(issue, grouping) {
        if (grouping === 'assignee') return issue.assigneeName ? { key: issue.assignee, label: issue.assigneeName, icon: issue.assigneeIsAgent ? 'fa-android' : 'fa-user-o' } : { key: 'none', label: 'Unassigned', icon: 'fa-question', last: true };
        if (grouping === 'tracker') return { key: 't' + issue.trackerId, label: issue.trackerName, icon: 'fa-list' };
        if (grouping === 'label') {
            if (!issue.labels.length) return { key: 'none', label: 'No label', icon: 'fa-tag', last: true };
            var name = issue.labels.map(function (l) { return l.name; }).sort(function (a, b) { return a.localeCompare(b); })[0];
            return { key: 'l' + name.toLowerCase(), label: name, icon: 'fa-tag' };
        }
        return null;
    }

    function buildRows() {
        var planned = [], groups = {}, order = [];
        state.data.issues.forEach(function (i) { if (i.span) planned.push(i); });
        planned.sort(function (a, b) { return a.span.start - b.span.start || a.span.end - b.span.end || a.id - b.id; });
        var rows = [];
        if (state.data.grouping === 'none') {
            planned.forEach(function (i) { rows.push({ issue: i }); });
            return rows;
        }
        planned.forEach(function (i) {
            var g = groupOf(i, state.data.grouping);
            if (!groups[g.key]) { groups[g.key] = { group: g, issues: [] }; order.push(groups[g.key]); }
            groups[g.key].issues.push(i);
        });
        order.sort(function (a, b) { return (a.group.last ? 1 : 0) - (b.group.last ? 1 : 0) || a.group.label.localeCompare(b.group.label); });
        order.forEach(function (g) {
            rows.push({ group: g.group, count: g.issues.length });
            g.issues.forEach(function (i) { rows.push({ issue: i }); });
        });
        return rows;
    }

    // ---- rendering ----
    function el(name, attrs, parent) {
        var n = document.createElementNS(SVG_NS, name);
        for (var k in attrs) if (attrs[k] != null) n.setAttribute(k, attrs[k]);
        if (parent) parent.appendChild(n);
        return n;
    }
    function x(day) { return (day - state.rangeStart) * DAY_W[state.scale]; }
    function dayAt(px) { return state.rangeStart + Math.floor(px / DAY_W[state.scale]); }

    function computeRange() {
        var today = toDay(state.data.today), min = today, max = today;
        state.data.issues.forEach(function (i) { if (i.span) { min = Math.min(min, i.span.start); max = Math.max(max, i.span.end); } });
        var padDays = PAD_DAYS[state.scale];
        var start = min - padDays, end = max + padDays * 3;
        if (state.scale === 'week') start -= weekday(start);
        if (state.scale === 'month') { var d = dateOf(start); start = toDay(d.getUTCFullYear() + '-' + pad(d.getUTCMonth() + 1) + '-01'); }
        var minDays = { day: 42, week: 120, month: 365 }[state.scale];
        // wide enough to fill the screen too
        var screenDays = Math.ceil(((mount.clientWidth || 900) - LABEL_W) / DAY_W[state.scale]);
        state.rangeStart = start;
        state.days = Math.max(end - start + 1, minDays, screenDays);
    }

    function render() {
        state.data.issues.forEach(function (i) { i.span = span(i); });
        computeRange();
        state.rows = buildRows();
        state.pos = {};
        mount.innerHTML = '';
        renderUnplanned();
        document.querySelectorAll('.planner-scale button').forEach(function (b) { b.classList.toggle('active', b.dataset.scale === state.scale); });

        if (!state.rows.length) {
            var empty = document.createElement('div');
            empty.className = 'planner-empty';
            empty.textContent = state.data.issues.length ? 'No issue of this plan has dates yet.' + (state.data.canWrite ? ' Drag one from "Unplanned" onto the chart.' : '')
                : 'This plan shows no issues - check its filters or create issues first.';
            mount.appendChild(empty);
        }

        var width = state.days * DAY_W[state.scale];
        var height = HEADER_H;
        state.rows.forEach(function (r) { r.y = height; r.h = r.group ? GROUP_H : ROW_H; height += r.h; });
        height = Math.max(height, HEADER_H + 4 * ROW_H);

        var labels = document.createElement('div');
        labels.className = 'planner-labels';
        labels.style.width = LABEL_W + 'px';
        var head = document.createElement('div');
        head.className = 'planner-labels-head';
        head.style.height = HEADER_H + 'px';
        head.textContent = { assignee: 'Assignee / issue', tracker: 'Tracker / issue', label: 'Label / issue', none: 'Issue' }[state.data.grouping] || 'Issue';
        labels.appendChild(head);

        var timeline = document.createElement('div');
        timeline.className = 'planner-timeline';
        var svg = el('svg', { width: width, height: height, 'class': 'planner-svg' });
        timeline.appendChild(svg);
        mount.appendChild(labels);
        mount.appendChild(timeline);

        var defs = el('defs', {}, svg);
        ['', '-conflict'].forEach(function (suffix) {
            var m = el('marker', { id: 'plannerArrow' + suffix, viewBox: '0 0 8 8', refX: 7, refY: 4, markerWidth: 7, markerHeight: 7, orient: 'auto-start-reverse' }, defs);
            el('path', { d: 'M0,0 L8,4 L0,8 z', 'class': 'planner-arrowhead' + suffix }, m);
        });

        var grid = el('g', { 'class': 'planner-grid' }, svg);
        renderGrid(grid, height);

        state.rows.forEach(function (r) {
            var label = document.createElement(r.group ? 'div' : 'a');
            label.style.height = r.h + 'px';
            if (r.group) {
                label.className = 'planner-label planner-label--group';
                label.innerHTML = '<i class="fa ' + r.group.icon + '"></i> ';
                label.appendChild(document.createTextNode(r.group.label + ' '));
                var c = document.createElement('span'); c.className = 'planner-count'; c.textContent = r.count; label.appendChild(c);
                el('rect', { x: 0, y: r.y, width: width, height: r.h, 'class': 'planner-group-band' }, grid);
            } else {
                label.className = 'planner-label';
                label.href = mount.dataset.baseUrl.replace(/\/$/, '') + r.issue.url;
                label.title = r.issue.ref + ' - ' + r.issue.title;
                var ref = document.createElement('span'); ref.className = 'planner-label-ref'; ref.textContent = r.issue.ref;
                label.appendChild(ref);
                label.appendChild(document.createTextNode(' ' + r.issue.title));
                el('line', { x1: 0, x2: width, y1: r.y + r.h, y2: r.y + r.h, 'class': 'planner-row-line' }, grid);
            }
            labels.appendChild(label);
        });

        var today = toDay(state.data.today);
        el('line', { x1: x(today) + DAY_W[state.scale] / 2, x2: x(today) + DAY_W[state.scale] / 2, y1: HEADER_H, y2: height, 'class': 'planner-today' }, svg);

        var arrows = el('g', { 'class': 'planner-arrows' }, svg);
        var bars = el('g', { 'class': 'planner-bars' }, svg);
        state.rows.forEach(function (r) { if (r.issue) renderBar(bars, r); });
        renderArrows(arrows);

        if (state.data.canWrite) enableDrop(timeline);
    }

    function renderGrid(g, height) {
        var w = DAY_W[state.scale], last = state.rangeStart + state.days;
        el('rect', { x: 0, y: 0, width: state.days * w, height: HEADER_H, 'class': 'planner-header-bg' }, g);
        for (var d = state.rangeStart; d < last; d++) {
            var date = dateOf(d), wd = weekday(d), dom = date.getUTCDate();
            if (state.scale !== 'month' && wd >= 5) el('rect', { x: x(d), y: HEADER_H, width: w, height: height - HEADER_H, 'class': 'planner-weekend' }, g);
            var top = state.scale === 'month' ? (date.getUTCMonth() === 0 && dom === 1) : dom === 1;
            if (top || d === state.rangeStart) {
                el('line', { x1: x(d), x2: x(d), y1: 0, y2: HEADER_H / 2, 'class': 'planner-header-line' }, g);
                text(g, x(d) + 4, 15, state.scale === 'month' ? String(date.getUTCFullYear()) : MONTHS[date.getUTCMonth()] + ' ' + date.getUTCFullYear(), 'planner-header-text');
            }
            var unit = state.scale === 'day' ? true : state.scale === 'week' ? wd === 0 : dom === 1;
            if (unit) {
                el('line', { x1: x(d), x2: x(d), y1: HEADER_H / 2, y2: height, 'class': 'planner-grid-line' }, g);
                var label = state.scale === 'day' ? String(dom) : state.scale === 'week' ? 'W' + isoWeek(d) : MONTHS[date.getUTCMonth()];
                text(g, x(d) + (state.scale === 'day' ? w / 2 : 4), 36, label, 'planner-header-text planner-header-text--small', state.scale === 'day' ? 'middle' : null);
            }
        }
    }

    function text(parent, tx, ty, content, cls, anchor) {
        var t = el('text', { x: tx, y: ty, 'class': cls, 'text-anchor': anchor }, parent);
        t.textContent = content;
        return t;
    }

    function renderBar(g, row) {
        var i = row.issue, w = DAY_W[state.scale];
        var cls = 'planner-bar planner-bar--' + i.status.toLowerCase() + (i.overdue ? ' planner-bar--overdue' : '') + (i.span.exact ? '' : ' planner-bar--estimated');
        var group = el('g', { 'class': cls, 'data-id': i.id }, g);
        var title = el('title', {}, group);
        title.textContent = i.ref + ' - ' + i.title + '\n' + (i.milestone ? 'Milestone ' + fmt(i.span.end) : fmt(i.span.start) + ' - ' + fmt(i.span.end))
            + (i.span.exact ? '' : ' (estimated)') + (i.assigneeName ? '\n' + i.assigneeName : '') + (i.overdue ? '\nOverdue' : '');
        var cy = row.y + row.h / 2, x1 = x(i.span.start), x2 = x(i.span.end + 1);
        if (i.milestone) {
            var mx = x1 + w / 2, r = 8;
            el('path', { d: 'M' + mx + ',' + (cy - r) + ' L' + (mx + r) + ',' + cy + ' L' + mx + ',' + (cy + r) + ' L' + (mx - r) + ',' + cy + ' z', 'class': 'planner-bar-shape' }, group);
            text(group, mx + r + 5, cy + 4, i.title, 'planner-bar-text planner-bar-text--outside');
            state.pos[i.id] = { x1: mx - r, x2: mx + r, y: cy, row: row };
        } else {
            var barW = Math.max(x2 - x1, 4);
            el('rect', { x: x1, y: row.y + 6, width: barW, height: row.h - 12, rx: 4, 'class': 'planner-bar-shape' }, group);
            var inside = barW > 80;
            var label = text(group, inside ? x1 + 6 : x1 + barW + 6, cy + 4, i.title, 'planner-bar-text' + (inside ? '' : ' planner-bar-text--outside'));
            if (inside) {
                var clip = el('clipPath', { id: 'plannerClip' + i.id }, group);
                el('rect', { x: x1, y: row.y, width: barW - 4, height: row.h }, clip);
                label.setAttribute('clip-path', 'url(#plannerClip' + i.id + ')');
            }
            if (state.data.canWrite) {
                el('rect', { x: x1 - 2, y: row.y + 6, width: 7, height: row.h - 12, 'class': 'planner-handle', 'data-edge': 'start' }, group);
                el('rect', { x: x1 + barW - 5, y: row.y + 6, width: 7, height: row.h - 12, 'class': 'planner-handle', 'data-edge': 'end' }, group);
            }
            state.pos[i.id] = { x1: x1, x2: x1 + barW, y: cy, row: row };
        }
        if (state.data.canWrite) el('circle', { cx: state.pos[i.id].x2 + 6, cy: cy, r: 4, 'class': 'planner-connector' }, group);
        enableBarDrag(group, i);
    }

    function renderArrows(g) {
        state.data.dependencies.forEach(function (dep) {
            var a = state.pos[dep.from], b = state.pos[dep.to];
            if (!a || !b) return;
            var from = issueById(dep.from), to = issueById(dep.to);
            var conflict = to.status !== 'CLOSED' && to.span.start <= from.span.end;
            var sx = a.x2, sy = a.y, ex = b.x1, ey = b.y, d;
            if (ex >= sx + 16) d = 'M' + sx + ',' + sy + ' H' + (sx + 8) + ' V' + ey + ' H' + (ex - 1);
            else {
                var midY = b.row.y > a.row.y ? b.row.y : b.row.y + b.row.h;
                d = 'M' + sx + ',' + sy + ' H' + (sx + 8) + ' V' + midY + ' H' + (ex - 10) + ' V' + ey + ' H' + (ex - 1);
            }
            el('path', { d: d, 'class': 'planner-arrow' + (conflict ? ' planner-arrow--conflict' : ''), 'marker-end': 'url(#plannerArrow' + (conflict ? '-conflict' : '') + ')' }, g);
        });
    }

    function issueById(id) {
        for (var k = 0; k < state.data.issues.length; k++) if (state.data.issues[k].id === id) return state.data.issues[k];
        return null;
    }

    function renderUnplanned() {
        var list = document.getElementById('plannerUnplanned');
        var items = state.data.issues.filter(function (i) { return !span(i) && i.status !== 'CLOSED'; });
        document.getElementById('plannerUnplannedCount').textContent = items.length;
        list.innerHTML = '';
        if (!items.length) {
            var none = document.createElement('li'); none.className = 'planner-unplanned-empty'; none.textContent = 'Everything is planned.'; list.appendChild(none);
        }
        items.forEach(function (i) {
            var li = document.createElement('li');
            li.className = 'planner-unplanned-item';
            var a = document.createElement('a');
            a.href = mount.dataset.baseUrl.replace(/\/$/, '') + i.url;
            a.textContent = i.title;
            var ref = document.createElement('span'); ref.className = 'planner-label-ref'; ref.textContent = i.ref + (i.estimateDays ? ' · ' + i.estimateDays + 'd' : '');
            li.appendChild(ref); li.appendChild(a);
            if (state.data.canWrite) {
                li.draggable = true;
                li.addEventListener('dragstart', function (e) { e.dataTransfer.setData('text/plain', 'issue:' + i.id); e.dataTransfer.effectAllowed = 'move'; });
                var btn = document.createElement('button');
                btn.type = 'button'; btn.className = 'planner-icon-btn planner-plan-today'; btn.title = 'Plan from today'; btn.setAttribute('aria-label', 'Plan from today');
                btn.innerHTML = '<i class="fa fa-calendar-plus-o"></i>';
                btn.addEventListener('click', function () { planFrom(i, toDay(state.data.today)); });
                li.appendChild(btn);
            }
            list.appendChild(li);
        });
    }

    // ---- editing ----
    function planFrom(issue, day) {
        var dur = issue.estimateDays > 0 ? issue.estimateDays : 1;
        save(issue, issue.milestone ? { startDate: '', dueDate: toIso(day) } : { startDate: toIso(day), dueDate: toIso(day + dur - 1) });
    }

    function save(issue, params) {
        flash('Saving…');
        return request('POST', issueUrl(issue.id, 'schedule'), params).then(function (res) {
            if (res.conflicts && res.conflicts.length) {
                var names = res.conflicts.map(function (c) { return c.ref + ' ' + c.title; }).join('\n');
                if (confirm('These dependent issues now start before ' + issue.ref + ' ends:\n\n' + names + '\n\nMove them (and their own successors) along?')) {
                    return request('POST', issueUrl(issue.id, 'shift-successors'), {}).then(function (r) { flash('Saved, ' + r.moved + ' dependent issue(s) moved.'); });
                }
            }
            flash('Saved.');
        }).catch(function (e) { flash(e.message, true); }).then(function () { return load(true); });
    }

    function svgPoint(svg, evt) {
        var rect = svg.getBoundingClientRect();
        return { x: evt.clientX - rect.left, y: evt.clientY - rect.top };
    }

    function enableBarDrag(group, issue) {
        group.addEventListener('pointerdown', function (evt) {
            if (evt.button !== 0) return;
            var svg = group.ownerSVGElement, start = svgPoint(svg, evt);
            var target = evt.target, connector = target.classList.contains('planner-connector');
            var edge = target.dataset ? target.dataset.edge : null;
            var mode = !state.data.canWrite ? 'click' : connector ? 'link' : edge ? edge : 'move';
            if (issue.milestone && (mode === 'start' || mode === 'end')) mode = 'move';
            var w = DAY_W[state.scale], moved = false, delta = 0, line = null;
            var origin = { start: issue.span.start, end: issue.span.end };
            group.setPointerCapture(evt.pointerId);
            evt.preventDefault();

            function onMove(e) {
                var p = svgPoint(svg, e);
                if (Math.abs(p.x - start.x) > 3 || Math.abs(p.y - start.y) > 3) moved = true;
                if (mode === 'click') return;
                if (mode === 'link') {
                    if (!line) line = el('line', { 'class': 'planner-link-line', x1: state.pos[issue.id].x2 + 6, y1: state.pos[issue.id].y }, svg);
                    line.setAttribute('x2', p.x); line.setAttribute('y2', p.y);
                    return;
                }
                delta = Math.round((p.x - start.x) / w);
                var s = origin.start, en = origin.end;
                if (mode === 'move') { s += delta; en += delta; }
                if (mode === 'start') s = Math.min(origin.start + delta, origin.end);
                if (mode === 'end') en = Math.max(origin.end + delta, origin.start);
                group.setAttribute('transform', mode === 'move' ? 'translate(' + (delta * w) + ',0)' : '');
                if (mode !== 'move') {
                    var shape = group.querySelector('.planner-bar-shape');
                    shape.setAttribute('x', x(s)); shape.setAttribute('width', Math.max(x(en + 1) - x(s), 4));
                }
                flash(issue.milestone ? fmt(en) : fmt(s) + ' - ' + fmt(en));
                group.dataset.s = s; group.dataset.e = en;
            }

            function onUp(e) {
                group.removeEventListener('pointermove', onMove);
                group.removeEventListener('pointerup', onUp);
                group.removeEventListener('pointercancel', onUp);
                if (line) line.remove();
                if (!moved) { window.location.href = mount.dataset.baseUrl.replace(/\/$/, '') + issue.url; return; }
                if (mode === 'click') return;
                if (mode === 'link') {
                    var p = svgPoint(svg, e), hit = null;
                    for (var id in state.pos) {
                        var pos = state.pos[id];
                        if (p.y >= pos.row.y && p.y < pos.row.y + pos.row.h && +id !== issue.id) hit = +id;
                    }
                    if (hit == null) { flash(''); return; }
                    flash('Saving…');
                    request('POST', issueUrl(hit, 'depends-on/' + issue.id), {}).then(function () { flash('Dependency added.'); })
                        .catch(function (err) { flash(err.message, true); }).then(function () { load(true); });
                    return;
                }
                var s = +group.dataset.s, en = +group.dataset.e;
                if (isNaN(s) || (s === origin.start && en === origin.end)) { render(); flash(''); return; }
                save(issue, issue.milestone ? { startDate: '', dueDate: toIso(en) } : { startDate: toIso(s), dueDate: toIso(en) });
            }

            group.addEventListener('pointermove', onMove);
            group.addEventListener('pointerup', onUp);
            group.addEventListener('pointercancel', onUp);
        });
    }

    function enableDrop(timeline) {
        timeline.addEventListener('dragover', function (e) { e.preventDefault(); e.dataTransfer.dropEffect = 'move'; timeline.classList.add('planner-drop'); });
        timeline.addEventListener('dragleave', function () { timeline.classList.remove('planner-drop'); });
        timeline.addEventListener('drop', function (e) {
            e.preventDefault();
            timeline.classList.remove('planner-drop');
            var payload = e.dataTransfer.getData('text/plain');
            if (payload.indexOf('issue:') !== 0) return;
            var issue = issueById(+payload.substring(6));
            if (!issue) return;
            var p = svgPoint(timeline.querySelector('svg'), e);
            planFrom(issue, dayAt(p.x));
        });
    }

    function scrollToDay(day) {
        var t = mount.querySelector('.planner-timeline');
        if (t) t.scrollLeft = Math.max(0, x(day));
    }

    // ---- toolbar + sidebar ----
    document.querySelectorAll('.planner-scale button').forEach(function (b) {
        b.addEventListener('click', function () {
            if (!state.data || state.scale === b.dataset.scale) return;
            state.scale = b.dataset.scale;
            render();
            scrollToDay(toDay(state.data.today) - PAD_DAYS[state.scale]);
            if (mount.dataset.scaleUrl) request('POST', mount.dataset.scaleUrl, { scale: state.scale }).catch(function () {});
        });
    });
    document.getElementById('plannerTodayBtn').addEventListener('click', function () {
        if (state.data) scrollToDay(toDay(state.data.today) - PAD_DAYS[state.scale]);
    });

    var switcher = document.getElementById('plannerSwitcher');
    switcher.addEventListener('change', function () { window.location.href = mount.dataset.baseUrl + 'planner/' + switcher.value; });

    var newBtn = document.getElementById('plannerNewBtn');
    if (newBtn) newBtn.addEventListener('click', function () {
        var name = prompt('Name of the new plan:');
        if (!name || !name.trim()) return;
        document.getElementById('plannerCreateName').value = name.trim();
        document.getElementById('plannerCreateForm').submit();
    });
    var deleteBtn = document.getElementById('plannerDeleteBtn');
    if (deleteBtn) deleteBtn.addEventListener('click', function () {
        if (confirm('Delete the plan "' + deleteBtn.dataset.planName + '"? The issues and their dates stay as they are.')) document.getElementById('plannerDeleteForm').submit();
    });

    var resizeTimer;
    window.addEventListener('resize', function () { clearTimeout(resizeTimer); resizeTimer = setTimeout(function () { if (state.data) render(); }, 200); });

    load(false);
})();
