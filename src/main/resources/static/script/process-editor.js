/*
 * Process template editor (see ProcessController.editTemplate): renders field and step rows from
 * #processEditorData, keeps them in plain arrays and posts them back as JSON (fieldsJson /
 * stepsJson). The server validates everything again (ProcessService.saveTemplate).
 */
(function () {
    'use strict';

    var T = window.T || function (x) { return x; };

    var form = document.getElementById('processEditor');
    var dataEl = document.getElementById('processEditorData');
    if (!form || !dataEl) return;

    var data = JSON.parse(dataEl.textContent || '{}');
    var fields = data.fields || [];
    var steps = data.steps || [];
    var roles = data.roles || [];
    var FIELD_TYPES = [['text', T('Text')], ['longtext', T('Long text')], ['number', T('Number')], ['date', T('Date')]];

    var fieldsEl = document.getElementById('processFields');
    var stepsEl = document.getElementById('processSteps');

    function h(tag, attrs, children) {
        var e = document.createElement(tag);
        for (var k in attrs || {}) {
            if (k === 'text') e.textContent = attrs[k];
            else if (k === 'checked' || k === 'selected' || k === 'disabled') e[k] = !!attrs[k];
            else if (attrs[k] != null) e.setAttribute(k, attrs[k]);
        }
        (children || []).forEach(function (c) { if (c) e.appendChild(c); });
        return e;
    }

    function select(options, value, onChange) {
        var s = h('select');
        options.forEach(function (o) { s.appendChild(h('option', { value: o[0], text: o[1], selected: String(o[0]) === String(value) })); });
        s.addEventListener('change', function () { onChange(s.value); });
        return s;
    }

    function labelled(text, control) { return h('label', { 'class': 'process-field process-field--inline' }, [h('span', { text: text }), control]); }

    function moveButtons(list, i, render) {
        var up = h('button', { type: 'button', 'class': 'process-icon-btn', title: T('Move up'), disabled: i === 0 }, [h('i', { 'class': 'fa fa-arrow-up' })]);
        var down = h('button', { type: 'button', 'class': 'process-icon-btn', title: T('Move down'), disabled: i === list.length - 1 }, [h('i', { 'class': 'fa fa-arrow-down' })]);
        var del = h('button', { type: 'button', 'class': 'process-icon-btn process-icon-btn--danger', title: T('Remove') }, [h('i', { 'class': 'fa fa-trash-o' })]);
        up.addEventListener('click', function () { var t = list[i - 1]; list[i - 1] = list[i]; list[i] = t; render(); });
        down.addEventListener('click', function () { var t = list[i + 1]; list[i + 1] = list[i]; list[i] = t; render(); });
        del.addEventListener('click', function () { list.splice(i, 1); render(); });
        return h('span', { 'class': 'process-row-tools' }, [up, down, del]);
    }

    function renderFields() {
        fieldsEl.innerHTML = '';
        if (!fields.length) fieldsEl.appendChild(h('p', { 'class': 'process-muted', text: T('No fields - a case then only has a title.') }));
        fields.forEach(function (f, i) {
            var label = h('input', { type: 'text', value: f.label || '', placeholder: T('Label, e.g. Amount'), maxlength: 255 });
            label.addEventListener('input', function () { f.label = label.value; });
            var required = h('input', { type: 'checkbox', checked: f.required });
            required.addEventListener('change', function () { f.required = required.checked; });
            fieldsEl.appendChild(h('div', { 'class': 'process-row' }, [
                labelled(T('Label'), label),
                labelled(T('Type'), select(FIELD_TYPES, f.type || 'text', function (v) { f.type = v; })),
                h('label', { 'class': 'process-check' }, [required, document.createTextNode(' ' + T('required'))]),
                moveButtons(fields, i, renderFields)
            ]));
        });
    }

    function renderSteps() {
        stepsEl.innerHTML = '';
        if (!steps.length) stepsEl.appendChild(h('p', { 'class': 'process-muted', text: T('No steps yet - add a task or an approval.') }));
        var roleOptions = [['', T('- no role -')]].concat(roles.map(function (r) { return [r.id, r.name]; }));
        steps.forEach(function (s, i) {
            var approval = s.type === 'APPROVAL';
            var name = h('input', { type: 'text', value: s.name || '', placeholder: approval ? T('e.g. Approve payment') : T('e.g. Check invoice'), maxlength: 255 });
            name.addEventListener('input', function () { s.name = name.value; });
            var duration = h('input', { type: 'number', min: 1, max: 365, value: s.durationDays || 1, 'class': 'process-input-small' });
            duration.addEventListener('input', function () { s.durationDays = parseInt(duration.value, 10) || 1; });
            var parallel = h('input', { type: 'checkbox', checked: s.parallel, disabled: i === 0 });
            parallel.addEventListener('change', function () { s.parallel = parallel.checked; renderSteps(); });
            var instructions = h('textarea', { rows: 2, placeholder: T('Instructions for whoever does this step - agents get them too (optional)') });
            instructions.value = s.instructions || '';
            instructions.addEventListener('input', function () { s.instructions = instructions.value; });

            var top = h('div', { 'class': 'process-row' }, [
                h('span', { 'class': 'process-step-no', text: (i + 1) + '.' }),
                h('span', { 'class': 'process-kind' + (approval ? ' process-kind--approval' : ''), text: approval ? T('Approval') : T('Task') }),
                labelled(T('Name'), name),
                labelled(approval ? T('Approved by role') : T('Responsible role'), select(roleOptions, s.roleId == null ? '' : s.roleId, function (v) { s.roleId = v === '' ? null : parseInt(v, 10); renderSteps(); })),
                labelled(T('Days'), duration),
                h('label', { 'class': 'process-check', title: T('Runs at the same time as the step above') }, [parallel, document.createTextNode(' ' + T('parallel'))]),
                moveButtons(steps, i, renderSteps)
            ]);
            var row = h('div', { 'class': 'process-step-row' + (s.parallel ? ' process-step-row--parallel' : '') }, [top]);

            if (approval) {
                var fourEyes = h('input', { type: 'checkbox', checked: s.fourEyes !== false });
                fourEyes.addEventListener('change', function () { s.fourEyes = fourEyes.checked; renderSteps(); });
                var agents = h('input', { type: 'checkbox', checked: s.agentsMayApprove });
                agents.addEventListener('change', function () { s.agentsMayApprove = agents.checked; });
                var earlier = [['', T('closest earlier task')]];
                for (var k = 0; k < i; k++) earlier.push([k + 1, (k + 1) + '. ' + (steps[k].name || '?')]);
                row.appendChild(h('div', { 'class': 'process-row process-row--sub' }, [
                    labelled(T('Needs'), select([['ONE', T('one approval')], ['ALL', T('everyone in the role')]], s.approvalsRequired || 'ONE', function (v) { s.approvalsRequired = v; })),
                    h('label', { 'class': 'process-check', title: T('Whoever started the case or did one of its tasks may not approve') }, [fourEyes, document.createTextNode(' ' + T('four-eyes principle'))]),
                    h('label', { 'class': 'process-check', title: T('Agents holding the role may approve too - otherwise only humans') }, [agents, document.createTextNode(' ' + T('agents may approve'))]),
                    labelled(T('Rejected → back to'), select(earlier, s.rejectToPosition == null ? '' : s.rejectToPosition, function (v) { s.rejectToPosition = v === '' ? null : parseInt(v, 10); }))
                ]));
            }

            // Four eyes needs a second person: whoever starts the case may not approve it. With a
            // single person in the role the case would wait for nobody (seen in the UX walkthrough).
            var role = roles.filter(function (r) { return String(r.id) === String(s.roleId); })[0];
            if (approval && s.fourEyes !== false && role && role.humans < 2) {
                row.appendChild(h('div', { 'class': 'process-row process-row--sub process-warning', text: role.humans === 1 ? T('Only one person holds this role. With the four-eyes principle on, a case started by that person waits for nobody - add a second person to the role or switch four eyes off.') : T('Only agents hold this role. With the four-eyes principle on, nobody can approve - add a person to the role.') }));
            }

            row.appendChild(h('div', { 'class': 'process-row process-row--sub' }, [instructions]));
            stepsEl.appendChild(row);
        });
    }

    function addStep(type) {
        steps.push({ name: '', type: type, roleId: null, durationDays: 1, parallel: false, approvalsRequired: 'ONE', fourEyes: true, rejectToPosition: null, agentsMayApprove: false, instructions: '' });
        renderSteps();
        var inputs = stepsEl.querySelectorAll('.process-step-row:last-child input[type=text]');
        if (inputs.length) inputs[0].focus();
    }

    document.getElementById('processAddField').addEventListener('click', function () { fields.push({ label: '', type: 'text', required: false }); renderFields(); });
    document.getElementById('processAddTask').addEventListener('click', function () { addStep('TASK'); });
    document.getElementById('processAddApproval').addEventListener('click', function () { addStep('APPROVAL'); });

    form.addEventListener('submit', function () {
        document.getElementById('processFieldsJson').value = JSON.stringify(fields);
        document.getElementById('processStepsJson').value = JSON.stringify(steps);
    });

    renderFields();
    renderSteps();
})();
