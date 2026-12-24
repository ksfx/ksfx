// Sidebar, "For professionals": fills in whether each application runs (green dot = answers right now).
(function () {
    var box = document.getElementById('ksfxSbApps');

    if (!box || !box.querySelector('[data-app]')) {
        return;
    }

    function refresh() {
        fetch(box.dataset.statusUrl, { credentials: 'same-origin', headers: { 'Accept': 'application/json' } })
            .then(function (r) { return r.ok ? r.json() : null; })
            .then(function (state) {
                if (!state) { return; }
                box.querySelectorAll('[data-app]').forEach(function (row) {
                    var on = state[row.dataset.app] === true;
                    var dot = row.querySelector('.ksfx-sb-dot');
                    dot.classList.toggle('ksfx-sb-dot--on', on);
                    dot.classList.toggle('ksfx-sb-dot--off', !on);
                    row.querySelector('.ksfx-sb-app-state').textContent = on ? box.dataset.on : box.dataset.off;
                    row.setAttribute('aria-label', row.title + ': ' + (on ? box.dataset.on : box.dataset.off));
                });
            })
            .catch(function () { /* the dots stay grey */ });
    }

    refresh();
    setInterval(function () { if (!document.hidden) { refresh(); } }, 30000);
})();
