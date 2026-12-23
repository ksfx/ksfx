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
    // Simple UI level: a step is a name and who does it; days, parallel and the approval rules sit
    // behind a "more" toggle per step (remembered while the page is open, not saved).
    var simple = document.documentElement.classList.contains('ksfx-simple');
    var opened = new WeakSet();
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

    // Simple level: "who does it" is a person or an AI teammate, picked directly. Behind it sits the
    // role that holds exactly that one member (created when saving, if there is none); roles with
    // several members appear as groups.
    var people = data.people || [], teammates = data.teammates || [];
    var soloRole = {};
    roles.forEach(function (r) { if ((r.members || []).length === 1 && soloRole[r.members[0]] == null) soloRole[r.members[0]] = r.id; });

    function whoSelect(s) {
        var sel = h('select');
        var current = s.roleId != null ? 'role:' + s.roleId : (s.assignee || '');
        function group(label, entries) {
            if (!entries.length) return;
            var g = h('optgroup', { label: label });
            entries.forEach(function (e) { g.appendChild(h('option', { value: e[0], text: e[1], selected: e[0] === current })); });
            sel.appendChild(g);
        }
        function direct(list) { return list.map(function (c) { return [soloRole[c.key] != null ? 'role:' + soloRole[c.key] : c.key, c.name]; }); }
        var shown = {};
        Object.keys(soloRole).forEach(function (k) { if (people.concat(teammates).some(function (c) { return c.key === k; })) shown[soloRole[k]] = true; });
        sel.appendChild(h('option', { value: '', text: T('- choose -') }));
        group(T('People'), direct(people));
        group(T('AI teammates'), direct(teammates));
        group(T('Groups'), roles.filter(function (r) { return !shown[r.id]; }).map(function (r) { return ['role:' + r.id, r.name]; }));
        sel.addEventListener('change', function () {
            var v = sel.value;
            s.roleId = v.indexOf('role:') === 0 ? parseInt(v.substring(5), 10) : null;
            s.assignee = v !== '' && s.roleId == null ? v : null;
            renderSteps();
        });
        return sel;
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
        if (!steps.length) stepsEl.appendChild(h('p', { 'class': 'process-muted', text: simple ? T('No steps yet. Add the first one below: what has to be done, and who does it.') : T('No steps yet - add a task or an approval.') }));
        var roleOptions = [['', T('- no role -')]].concat(roles.map(function (r) { return [r.id, r.name]; }));
        steps.forEach(function (s, i) {
            var approval = s.type === 'APPROVAL';
            var name = h('input', { type: 'text', value: s.name || '', placeholder: approval ? T('e.g. Approve payment') : T('e.g. Check invoice'), maxlength: 255 });
            name.addEventListener('input', function () { s.name = name.value; });
            var duration = h('input', { type: 'number', min: 1, max: 365, value: s.durationDays || 1, 'class': 'process-input-small' });
            duration.addEventListener('input', function () { s.durationDays = parseInt(duration.value, 10) || 1; });
            var parallel = h('input', { type: 'checkbox', checked: s.parallel, disabled: i === 0 });
            parallel.addEventListener('change', function () { s.parallel = parallel.checked; renderSteps(); });
            var instructions = h('textarea', { rows: 2, placeholder: simple ? T('What exactly should be done? (optional)') : T('Instructions for whoever does this step - agents get them too (optional)') });
            instructions.value = s.instructions || '';
            instructions.addEventListener('input', function () { s.instructions = instructions.value; });

            var adv = !simple || opened.has(s);
            var more = h('button', { type: 'button', 'class': 'process-icon-btn' + (adv ? ' process-icon-btn--on' : ''), title: T('More options') }, [h('i', { 'class': 'fa fa-sliders' })]);
            more.addEventListener('click', function () { if (opened.has(s)) opened.delete(s); else opened.add(s); renderSteps(); });
            var roleSelect = simple ? whoSelect(s) : select(roleOptions, s.roleId == null ? '' : s.roleId, function (v) { s.roleId = v === '' ? null : parseInt(v, 10); renderSteps(); });
            var top = h('div', { 'class': 'process-row' }, [
                h('span', { 'class': 'process-step-no', text: (i + 1) + '.' }),
                h('span', { 'class': 'process-kind' + (approval ? ' process-kind--approval' : ''), text: approval ? (simple ? T('Needs a yes') : T('Approval')) : (simple ? T('Step') : T('Task')) }),
                labelled(simple ? (approval ? T('What is decided?') : T('What is done?')) : T('Name'), name),
                labelled(simple ? (approval ? T('Who says yes?') : T('Who does it?')) : (approval ? T('Approved by role') : T('Responsible role')), roleSelect),
                adv ? labelled(T('Days'), duration) : null,
                adv ? h('label', { 'class': 'process-check', title: T('Runs at the same time as the step above') }, [parallel, document.createTextNode(' ' + (simple ? T('at the same time as the step above') : T('parallel')))]) : null,
                simple ? more : null,
                moveButtons(steps, i, renderSteps)
            ]);
            var row = h('div', { 'class': 'process-step-row' + (s.parallel ? ' process-step-row--parallel' : '') }, [top]);

            if (approval && adv) {
                var fourEyes = h('input', { type: 'checkbox', checked: s.fourEyes !== false });
                fourEyes.addEventListener('change', function () { s.fourEyes = fourEyes.checked; renderSteps(); });
                var agents = h('input', { type: 'checkbox', checked: s.agentsMayApprove });
                agents.addEventListener('change', function () { s.agentsMayApprove = agents.checked; });
                var earlier = [['', T('closest earlier task')]];
                for (var k = 0; k < i; k++) earlier.push([k + 1, (k + 1) + '. ' + (steps[k].name || '?')]);
                row.appendChild(h('div', { 'class': 'process-row process-row--sub' }, [
                    labelled(T('Needs'), select([['ONE', simple ? T('one yes') : T('one approval')], ['ALL', simple ? T('a yes from everyone') : T('everyone in the role')]], s.approvalsRequired || 'ONE', function (v) { s.approvalsRequired = v; })),
                    h('label', { 'class': 'process-check', title: T('Whoever started the case or did one of its tasks may not approve') }, [fourEyes, document.createTextNode(' ' + (simple ? T('whoever started the case may not say yes themselves') : T('four-eyes principle')))]),
                    h('label', { 'class': 'process-check', title: T('Agents holding the role may approve too - otherwise only humans') }, [agents, document.createTextNode(' ' + (simple ? T('AI teammates may say yes too') : T('agents may approve')))]),
                    labelled(T('Rejected → back to'), select(earlier, s.rejectToPosition == null ? '' : s.rejectToPosition, function (v) { s.rejectToPosition = v === '' ? null : parseInt(v, 10); }))
                ]));
            }

            // Four eyes needs a second person: whoever starts the case may not approve it. With a
            // single person in the role the case would wait for nobody (seen in the UX walkthrough).
            var role = roles.filter(function (r) { return String(r.id) === String(s.roleId); })[0];
            // a person or teammate picked directly, whose role is only created when saving
            if (!role && s.assignee) role = { humans: s.assignee.indexOf('user:') === 0 ? 1 : 0 };
            if (role && role.members && !role.members.length) {
                row.appendChild(h('div', { 'class': 'process-row process-row--sub process-warning', text: T('Nobody is in this group yet, so the step would wait for nobody. Add someone under "Who does what".') }));
            } else if (approval && s.fourEyes !== false && role && role.humans < 2) {
                row.appendChild(h('div', { 'class': 'process-row process-row--sub process-warning', text: role.humans === 1
                    ? (simple ? T('Only one person is named here. If that person starts the case, nobody is left to say yes - name a second person under "Who does what", or allow it under "More options".') : T('Only one person holds this role. With the four-eyes principle on, a case started by that person waits for nobody - add a second person to the role or switch four eyes off.'))
                    : (simple ? T('Only AI teammates are named here, so nobody can say yes - name a person under "Who does what", or allow AI teammates under "More options".') : T('Only agents hold this role. With the four-eyes principle on, nobody can approve - add a person to the role.')) }));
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
