/*
 * Secrets overlay of the chat toolbar (AgenticSecretOverlayController) - same fragment-swap pattern
 * as agentic-schedule.js. Values are not in the list HTML: "show" and "copy" fetch one value.
 */
(function () {
    'use strict';

    var overlay = document.getElementById('agenticSecretOverlay');

    if (!overlay || !document.getElementById('agenticSecretBtn')) {
        return;
    }

    var endpoint = overlay.dataset.secretsEndpoint;
    var csrfHeader = overlay.dataset.csrfHeader;
    var csrfToken = overlay.dataset.csrfToken;
    var body = document.getElementById('agenticSecretBody');
    var newBtn = document.getElementById('agenticSecretNewBtn');
    var scope = 'agent';

    function swapBody(html) {
        body.innerHTML = html;
        var list = document.getElementById('agenticSecretList');
        if (list) {
            newBtn.hidden = list.dataset.canWrite !== 'true';
        }
    }

    function request(url, options) {
        return fetch(url, options || { headers: { 'X-Requested-With': 'fetch' } }).then(function (response) {
            if (!response.ok) {
                return response.text().then(function (text) {
                    throw new Error('HTTP ' + response.status + (text ? ' - ' + text.substring(0, 200) : ''));
                });
            }
            return response;
        });
    }

    function fail(error) {
        alert(error.message);
    }

    function post(url, formData) {
        var options = { method: 'POST', headers: {} };
        options.headers[csrfHeader] = csrfToken;
        if (formData) { options.body = formData; }
        return request(url, options).then(function (r) { return r.text(); }).then(swapBody).catch(fail);
    }

    function loadList() {
        request(endpoint + '/list?scope=' + scope).then(function (r) { return r.text(); }).then(swapBody).catch(fail);
    }

    function loadForm(id) {
        request(endpoint + '/edit' + (id ? '?id=' + encodeURIComponent(id) : '')).then(function (r) { return r.text(); }).then(swapBody).catch(fail);
    }

    function fetchValue(id) {
        return request(endpoint + '/value/' + encodeURIComponent(id)).then(function (r) { return r.json(); }).then(function (data) { return data.value; });
    }

    document.getElementById('agenticSecretBtn').addEventListener('click', function () {
        overlay.hidden = false;
        loadList();
    });
    document.getElementById('agenticSecretCloseBtn').addEventListener('click', function () { overlay.hidden = true; });
    overlay.addEventListener('click', function (event) {
        if (event.target === overlay) { overlay.hidden = true; }
    });
    newBtn.addEventListener('click', function () { loadForm(null); });

    overlay.querySelectorAll('[data-secret-scope]').forEach(function (button) {
        button.addEventListener('click', function () {
            scope = button.dataset.secretScope;
            overlay.querySelectorAll('[data-secret-scope]').forEach(function (b) { b.classList.toggle('active', b === button); });
            loadList();
        });
    });

    body.addEventListener('click', function (event) {
        var show = event.target.closest('[data-secret-show]');
        if (show) {
            var masked = body.querySelector('[data-secret-value-for="' + show.dataset.secretShow + '"]');
            if (masked.dataset.shown) {
                masked.textContent = '••••••••';
                delete masked.dataset.shown;
                show.querySelector('i').className = 'fa fa-eye';
                return;
            }
            fetchValue(show.dataset.secretShow).then(function (value) {
                masked.textContent = value;
                masked.dataset.shown = '1';
                show.querySelector('i').className = 'fa fa-eye-slash';
            }).catch(fail);
            return;
        }

        var copy = event.target.closest('[data-secret-copy]');
        if (copy) {
            fetchValue(copy.dataset.secretCopy).then(function (value) {
                return navigator.clipboard.writeText(value);
            }).then(function () {
                copy.querySelector('i').className = 'fa fa-check';
                setTimeout(function () { copy.querySelector('i').className = 'fa fa-clipboard'; }, 1500);
            }).catch(fail);
            return;
        }

        var edit = event.target.closest('[data-secret-edit]');
        if (edit) {
            loadForm(edit.dataset.secretEdit);
            return;
        }

        var del = event.target.closest('[data-secret-delete]');
        if (del) {
            if (confirm((window.T || function (x) { return x; })('Delete this? Teammates using it lose it with their next answer.') + ' ' + del.dataset.secretDeleteName)) {
                post(endpoint + '/delete/' + encodeURIComponent(del.dataset.secretDelete) + '?scope=' + scope);
            }
            return;
        }

        if (event.target.id === 'agenticSecretSaveBtn') {
            // simple level: nobody types a variable name - it comes from "what is it for"
            var f = document.getElementById('agenticSecretForm'), n = document.getElementById('secretName'), d = document.getElementById('secretDescription');
            if (f.dataset.simple === 'true' && !n.value.trim() && d.value.trim()) {
                var base = d.value.trim().normalize('NFD').replace(/[\u0300-\u036f]/g, '').toUpperCase().replace(/[^A-Z0-9]+/g, '_').replace(/^_+|_+$/g, '');
                n.value = ('APP_' + (base || 'CREDENTIAL')).substring(0, 64);
            }
            post(endpoint + '/save?scope=' + scope, new FormData(document.getElementById('agenticSecretForm')));
            return;
        }

        if (event.target.id === 'agenticSecretCancelBtn') {
            loadList();
        }
    });
})();
