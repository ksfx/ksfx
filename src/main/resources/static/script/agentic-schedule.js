/*
 * Schedule overlay for the "Agentic" feature (see AgenticScheduleOverlayController). Same
 * swap-the-body-with-a-server-rendered-fragment pattern as agentic-file-browser.js - every action
 * (list, edit, save, delete) comes back as a fragment this script drops into the overlay wholesale.
 * Kept in its own file for the same reason the file browser is: this overlay works or doesn't,
 * independent of anything else on the chat page.
 */
(function () {
    'use strict';

    var T = window.T || function (x) { return x; };
    var simple = document.documentElement.classList.contains('ksfx-simple');
    var overlay = document.getElementById('agenticScheduleOverlay');

    if (!overlay) {
        return;
    }

    var schedulesEndpoint = overlay.dataset.schedulesEndpoint;
    var csrfHeader = overlay.dataset.csrfHeader;
    var csrfToken = overlay.dataset.csrfToken;

    var body = document.getElementById('agenticScheduleBody');
    var openBtn = document.getElementById('agenticScheduleBtn');
    var closeBtn = document.getElementById('agenticScheduleCloseBtn');
    var newBtn = document.getElementById('agenticScheduleNewBtn');

    // "This agent" / "Whole project". The endpoint carries the open agent's id; a row of another
    // agent (project view) is edited through that agent's endpoint (data-sched-agent).
    var scope = overlay.dataset.scope || 'agent';
    // The Schedules page (workspace/schedules.html) shows the same list as part of the page.
    var inline = overlay.dataset.inline === 'true';
    var baseEndpoint = schedulesEndpoint.replace(/\/\d+$/, '/');
    function endpointFor(agentId) {
        return agentId ? baseEndpoint + agentId : schedulesEndpoint;
    }
    var formAgent = null;

    function swapBody(html) {
        body.innerHTML = html;
        var list = document.getElementById('agenticScheduleList');
        if (list) {
            if (newBtn) { newBtn.hidden = list.dataset.canManage !== 'true'; }
        }
        initWhen();
    }

    // "When?" in words. The picker and the cron field show the same thing: a cron the picker
    // understands sets the picker, a choice in the picker writes the cron. Anything else is
    // "something else" and stays what the professional typed.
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

    function initWhen() {
        var freq = document.getElementById('scheduleFreq');
        if (!freq) return;
        var cron = document.getElementById('scheduleCron'), dow = document.getElementById('scheduleDow'), dom = document.getElementById('scheduleDom'),
            time = document.getElementById('scheduleTime'), minute = document.getElementById('scheduleMinute'), box = document.getElementById('scheduleCronBox');

        function show() {
            var v = freq.value;
            dow.hidden = v !== 'week';
            document.getElementById('scheduleDomWrap').hidden = v !== 'month';
            document.getElementById('scheduleTimeWrap').hidden = v === 'hour' || v === 'custom';
            document.getElementById('scheduleMinuteWrap').hidden = v !== 'hour';
            if (v === 'custom') box.open = true;
        }

        function write() {
            var v = freq.value;
            if (v === 'custom') { show(); return; }
            var t = (time.value || '09:00').split(':'), h = +t[0], m = +t[1];
            var d = Math.min(28, Math.max(1, parseInt(dom.value, 10) || 1)), mi = Math.min(59, Math.max(0, parseInt(minute.value, 10) || 0));
            cron.value = v === 'hour' ? '0 ' + mi + ' * * * ?'
                : v === 'day' ? '0 ' + m + ' ' + h + ' * * ?'
                : v === 'weekdays' ? '0 ' + m + ' ' + h + ' ? * MON-FRI'
                : v === 'week' ? '0 ' + m + ' ' + h + ' ? * ' + dow.value
                : '0 ' + m + ' ' + h + ' ' + d + ' * ?';
            show();
        }

        function read() {
            var p = parseCron(cron.value);
            if (!p) { freq.value = cron.value.trim() ? 'custom' : 'day'; if (!cron.value.trim()) write(); show(); return; }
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

    function showError(message) {
        alert(message);
    }

    // Same lesson as the file browser and voice input: surface the server's own reason instead of
    // a bare "HTTP 400", so a failure is diagnosable from the browser alone.
    function failWithBody(response) {
        return response.text().then(function (bodyText) {
            throw new Error('HTTP ' + response.status + (bodyText ? ' - ' + bodyText.substring(0, 200) : ''));
        });
    }

    function loadList() {
        fetch(schedulesEndpoint + '/list?scope=' + scope, { headers: { 'X-Requested-With': 'fetch' } })
            .then(function (response) {
                if (!response.ok) { return failWithBody(response); }
                return response.text();
            })
            .then(swapBody)
            .catch(function (error) { showError(error.message); });
    }

    function loadForm(id, agentId) {
        formAgent = agentId || null;
        var url = endpointFor(formAgent) + '/edit' + (id ? '?id=' + encodeURIComponent(id) : '');

        fetch(url, { headers: { 'X-Requested-With': 'fetch' } })
            .then(function (response) {
                if (!response.ok) { return failWithBody(response); }
                return response.text();
            })
            .then(swapBody)
            .catch(function (error) { showError(error.message); });
    }

    function saveForm() {
        var form = document.getElementById('agenticScheduleForm');

        if (!form) {
            return;
        }

        // simple level: the short name is optional - without one it is the start of the job
        var nameEl = document.getElementById('scheduleName'), promptEl = document.getElementById('scheduleTaskPrompt');
        if (simple && nameEl && !nameEl.value.trim() && promptEl.value.trim()) {
            var words = promptEl.value.trim().replace(/\s+/g, ' ');
            nameEl.value = words.length > 40 ? words.substring(0, 40).replace(/\s+\S*$/, '') + '…' : words;
        }

        var options = { method: 'POST', headers: {} };
        options.headers[csrfHeader] = csrfToken;
        options.body = new FormData(form);

        fetch(endpointFor(form.dataset.schedAgent) + '/save?scope=' + scope, options)
            .then(function (response) {
                if (!response.ok) { return failWithBody(response); }
                return response.text();
            })
            .then(swapBody) // either the refreshed list (success) or the form again (validation errors)
            .catch(function (error) { showError(error.message); });
    }

    function deleteSchedule(id, agentId) {
        var options = { method: 'POST', headers: {} };
        options.headers[csrfHeader] = csrfToken;

        fetch(endpointFor(agentId) + '/delete/' + encodeURIComponent(id) + '?scope=' + scope, options)
            .then(function (response) {
                if (!response.ok) { return failWithBody(response); }
                return response.text();
            })
            .then(swapBody)
            .catch(function (error) { showError(error.message); });
    }

    if (openBtn) {
        openBtn.addEventListener('click', function () {
            overlay.hidden = false;
            loadList();
        });
    }

    if (closeBtn) {
        closeBtn.addEventListener('click', function () {
            overlay.hidden = true;
        });
    }

    if (inline) {
        loadList();
        // "New schedule" for a chosen teammate, when the page shows everyone's
        document.addEventListener('click', function (event) {
            var el = event.target.closest('[data-sched-new-for]');
            if (el) { loadForm(null, el.dataset.schedNewFor); }
        });
    }

    // Click on the dark backdrop area (not the panel itself) closes too.
    overlay.addEventListener('click', function (event) {
        if (!inline && event.target === overlay) {
            overlay.hidden = true;
        }
    });

    overlay.querySelectorAll('[data-sched-scope]').forEach(function (button) {
        button.addEventListener('click', function () {
            scope = button.dataset.schedScope;
            overlay.querySelectorAll('[data-sched-scope]').forEach(function (b) { b.classList.toggle('active', b === button); });
            loadList();
        });
    });

    if (newBtn) {
        newBtn.addEventListener('click', function () {
            loadForm(null);
        });
    }

    // Edit/delete row actions and the form's own Save/Cancel buttons all live inside the swapped
    // fragment, so one delegated listener on the stable overlay body instead of rebinding after
    // every swap.
    body.addEventListener('click', function (event) {
        var editEl = event.target.closest('[data-sched-edit]');

        if (editEl) {
            loadForm(editEl.dataset.schedEdit, editEl.dataset.schedAgent);
            return;
        }

        var deleteEl = event.target.closest('[data-sched-delete]');

        if (deleteEl) {
            var name = deleteEl.dataset.schedDeleteName;

            if (!confirm(T('Delete this schedule?') + ' ' + name)) {
                return;
            }

            deleteSchedule(deleteEl.dataset.schedDelete, deleteEl.dataset.schedAgent);
            return;
        }

        if (event.target.id === 'agenticScheduleSaveBtn') {
            saveForm();
            return;
        }

        if (event.target.id === 'agenticScheduleCancelBtn') {
            loadList();
        }
    });
})();
