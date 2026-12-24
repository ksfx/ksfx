// Sidebar and start page, "For professionals": fills in whether each application runs (green dot = answers
// right now) and adds what answers on an address of the workspace without having a name yet.
(function () {
    var boxes = Array.prototype.slice.call(document.querySelectorAll('.ksfx-apps-live'));

    if (!boxes.length) {
        return;
    }

    var box = boxes[0];

    function json(url) {
        return fetch(url, { credentials: 'same-origin', headers: { 'Accept': 'application/json' } })
            .then(function (r) { return r.ok ? r.json() : null; });
    }

    function el(tag, cls, text) {
        var e = document.createElement(tag);
        if (cls) { e.className = cls; }
        if (text != null) { e.textContent = text; }
        return e;
    }

    function link(cls, href, text, blank) {
        var a = el('a', cls, text);
        a.href = href;
        if (blank) { a.target = '_blank'; a.rel = 'noopener'; }
        return a;
    }

    function refreshNamed() {
        if (!document.querySelector('.ksfx-apps-live [data-app]')) { return; }
        json(box.dataset.statusUrl).then(function (state) {
            if (!state) { return; }
            document.querySelectorAll('.ksfx-apps-live [data-app]').forEach(function (row) {
                var on = state[row.dataset.app] === true;
                var dot = row.querySelector('.ksfx-sb-dot');
                dot.classList.toggle('ksfx-sb-dot--on', on);
                dot.classList.toggle('ksfx-sb-dot--off', !on);
                row.querySelector('.ksfx-live-state').textContent = on ? box.dataset.on : box.dataset.off;
                row.setAttribute('aria-label', row.title + ': ' + (on ? box.dataset.on : box.dataset.off));
            });
        }).catch(function () { /* the dots stay grey */ });
    }

    function refreshUnnamed() {
        if (!box.dataset.unnamedUrl) { return; }
        json(box.dataset.unnamedUrl).then(function (list) {
            if (!list) { return; }
            boxes.forEach(function (b) {
                b.querySelectorAll('[data-unnamed]').forEach(function (old) { old.remove(); });
                var start = b.id === 'startApps';
                var before = b.querySelector('.ksfx-apps-all');

                list.forEach(function (u) {
                    var nameUrl = b.dataset.nameUrl + '?port=' + encodeURIComponent(u.port) + '#appForm';
                    var row;

                    if (start) {
                        row = el('div', 'ksfx-row');
                        var dot = el('span', 'ksfx-sb-dot ksfx-sb-dot--on');
                        var grow = el('div', 'ksfx-grow');
                        grow.appendChild(el('div', 'ksfx-t ksfx-clip', u.label));
                        grow.appendChild(el('div', 'ksfx-s', box.dataset.on + ' · ' + b.dataset.unnamedHint));
                        row.appendChild(dot);
                        row.appendChild(grow);
                        row.appendChild(link('ksfx-btn', u.url, b.dataset.open, true));
                        if (b.dataset.canWrite === 'true') { row.appendChild(link('ksfx-btn', nameUrl, b.dataset.nameIt)); }
                    } else {
                        row = link('ksfx-sb-app', u.url, null, true);
                        row.title = u.label;
                        row.appendChild(el('span', 'ksfx-sb-dot ksfx-sb-dot--on'));
                        row.appendChild(el('span', 'ksfx-sb-app-name', u.label));
                        row.appendChild(el('span', 'ksfx-sb-app-state', box.dataset.on));
                    }

                    row.setAttribute('data-unnamed', u.port);
                    b.insertBefore(row, before);
                });
            });

            var block = document.getElementById('startAppsBlock');
            if (block && (list.length || block.querySelector('[data-app]'))) { block.hidden = false; }
        }).catch(function () { /* nothing added */ });
    }

    function refresh() { refreshNamed(); refreshUnnamed(); }

    refresh();
    setInterval(function () { if (!document.hidden) { refresh(); } }, 30000);
})();
