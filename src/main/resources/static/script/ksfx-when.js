/*
 * "When should it run?" picker of components/when.html. Same idea as the picker in the schedule
 * overlay (agentic-schedule.js), for full-page forms: the cron field stays the truth, the picker is
 * a way to fill it without knowing cron.
 */
(function () {
    'use strict';

    function two(n) { return (n < 10 ? '0' : '') + n; }

    function parseCron(cron) {
        var f = (cron || '').trim().split(/\s+/);
        if (f.length < 6 || f[0] !== '0' || f[4] !== '*' || (f.length === 7 && f[6] !== '*')) return null;
        var m = f[1], h = f[2], dom = f[3], dow = f[5];
        if (!/^\d{1,2}$/.test(m)) return null;
        var anyDom = dom === '*' || dom === '?', anyDow = dow === '*' || dow === '?';
        if (h === '*' && anyDom && anyDow) return { freq: 'hour', minute: +m };
        if (!/^\d{1,2}$/.test(h)) return null;
        var time = two(+h) + ':' + two(+m);
        if (anyDom && anyDow) return { freq: 'day', time: time };
        if (anyDom && dow === 'MON-FRI') return { freq: 'weekdays', time: time };
        if (anyDom && /^(MON|TUE|WED|THU|FRI|SAT|SUN)$/.test(dow)) return { freq: 'week', dow: dow, time: time };
        if (anyDow && /^\d{1,2}$/.test(dom) && +dom <= 28) return { freq: 'month', dom: +dom, time: time };
        return null;
    }

    function init(root) {
        if (root.dataset.ready) return;
        root.dataset.ready = '1';

        var cron = document.querySelector(root.dataset.cron);
        var enabled = root.dataset.enabled ? document.querySelector(root.dataset.enabled) : null;
        if (!cron) return;

        function q(c) { return root.querySelector('.ksfx-when-' + c); }
        var freq = q('freq'), dow = q('dow'), dom = q('dom'), time = q('time'), minute = q('minute');

        function show() {
            var v = freq.value;
            dow.hidden = v !== 'week';
            q('domwrap').hidden = v !== 'month';
            q('timewrap').hidden = v === 'hour' || v === 'custom' || v === 'never';
            q('minutewrap').hidden = v !== 'hour';
            if (v === 'custom') {
                var box = cron.closest('details');
                if (box) box.open = true;
            }
        }

        function setEnabled(on) {
            if (!enabled) return;
            if (enabled.type === 'checkbox') enabled.checked = on; else enabled.value = on ? 'true' : 'false';
        }

        function write() {
            var v = freq.value;
            if (v === 'custom') { show(); return; }
            if (v === 'never') { cron.value = ''; setEnabled(false); show(); return; }
            var t = (time.value || '09:00').split(':'), h = +t[0], m = +t[1];
            var d = Math.min(28, Math.max(1, parseInt(dom.value, 10) || 1)), mi = Math.min(59, Math.max(0, parseInt(minute.value, 10) || 0));
            cron.value = v === 'hour' ? '0 ' + mi + ' * * * ?'
                : v === 'day' ? '0 ' + m + ' ' + h + ' * * ?'
                : v === 'weekdays' ? '0 ' + m + ' ' + h + ' ? * MON-FRI'
                : v === 'week' ? '0 ' + m + ' ' + h + ' ? * ' + dow.value
                : '0 ' + m + ' ' + h + ' ' + d + ' * ?';
            setEnabled(true);
            show();
        }

        function read() {
            var value = cron.value.trim(), p = parseCron(value);
            if (!value) { freq.value = 'never'; show(); return; }
            if (!p) { freq.value = 'custom'; show(); return; }
            freq.value = p.freq;
            if (p.time) time.value = p.time;
            if (p.dow) dow.value = p.dow;
            if (p.dom) dom.value = p.dom;
            if (p.minute != null) minute.value = p.minute;
            show();
        }

        [freq, dow, dom, time, minute].forEach(function (el) { el.addEventListener('change', write); });
        cron.addEventListener('input', read);
        read();
    }

    function initAll() { Array.prototype.forEach.call(document.querySelectorAll('.ksfx-when'), init); }
    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', initAll); else initAll();
})();
