/*
 * Model and permission-mode dropdowns of the access form and the agent form. The lists come from
 * the server per provider and auth mode (AgenticAccessController.options -> AgentModelCatalog:
 * Claude and Codex ask their installed CLI, Gemini has a maintained list).
 *
 * The model is still submitted by the plain text input (its name stays "model" / "defaultModel"):
 * the dropdown writes into it, and "Other model..." shows it for anything not in the list - a list
 * is a help, never a limit. Without the server's answer the text input is simply shown.
 *
 * KsfxModelSelect({
 *   optionsUrl, modelSelect, modelInput, permissionSelect,
 *   context: function () -> {provider, authMode, inheritModel, inheritPermission, inherit: bool}
 * }) -> {refresh: function (userChange)}
 */
window.KsfxModelSelect = function (config) {
    var OTHER = '__other__';
    var modelSelect = config.modelSelect;
    var modelInput = config.modelInput;
    var permissionSelect = config.permissionSelect;
    var lastProvider = null;
    var request = 0;

    function option(value, label) {
        var element = document.createElement('option');
        element.value = value;
        element.textContent = label;
        return element;
    }

    function showInput(shown) {
        modelInput.hidden = !shown;
        modelInput.classList.toggle('mt-2', shown && !modelSelect.hidden);
    }

    function buildModels(data, context, userChange) {
        var current = modelInput.value.trim();
        var values = data.models.map(function (m) { return m.value; });

        // Another provider's model makes no sense here - back to the default.
        if (userChange && current && values.indexOf(current) < 0 && lastProvider !== context.provider) {
            current = '';
            modelInput.value = '';
        }

        modelSelect.innerHTML = '';
        modelSelect.appendChild(option('', context.inherit
            ? 'From the access: ' + (context.inheritModel || data.defaultLabel)
            : data.defaultLabel));
        data.models.forEach(function (m) { modelSelect.appendChild(option(m.value, m.label)); });
        modelSelect.appendChild(option(OTHER, 'Other model…'));

        if (!current) {
            modelSelect.value = '';
            showInput(false);
        } else if (values.indexOf(current) >= 0) {
            modelSelect.value = current;
            showInput(false);
        } else {
            modelSelect.value = OTHER;
            showInput(true);
        }

        modelSelect.hidden = false;
    }

    function buildPermissions(data, context) {
        if (!permissionSelect) {
            return;
        }

        var current = permissionSelect.value;
        var labels = {};
        data.permissionModes.forEach(function (p) { labels[p.value] = p.label; });

        permissionSelect.innerHTML = '';
        if (context.inherit) {
            var inherited = context.inheritPermission || 'default';
            permissionSelect.appendChild(option('', 'From the access: ' + (labels[inherited] || inherited)));
        }
        data.permissionModes.forEach(function (p) { permissionSelect.appendChild(option(p.value, p.label)); });
        if (current && !labels[current]) {
            permissionSelect.appendChild(option(current, current + ' (not a KSFX mode - choose another)'));
        }
        permissionSelect.value = current || (context.inherit ? '' : 'default');
    }

    function refresh(userChange) {
        var context = config.context();

        if (!context.provider) {
            modelSelect.hidden = true;
            showInput(true);
            return;
        }

        var mine = ++request;
        var url = config.optionsUrl + '?provider=' + encodeURIComponent(context.provider) + '&authMode=' + encodeURIComponent(context.authMode || 'API_KEY');

        fetch(url, {credentials: 'same-origin'})
            .then(function (response) {
                if (!response.ok) { throw new Error('HTTP ' + response.status); }
                return response.json();
            })
            .then(function (data) {
                if (mine !== request) { return; } // an older answer after a newer request
                buildModels(data, context, userChange);
                buildPermissions(data, context);
                lastProvider = context.provider;
            })
            .catch(function () {
                modelSelect.hidden = true;
                showInput(true);
            });
    }

    modelSelect.addEventListener('change', function () {
        if (modelSelect.value === OTHER) {
            showInput(true);
            modelInput.focus();
        } else {
            modelInput.value = modelSelect.value;
            showInput(false);
        }
    });

    lastProvider = config.context().provider;
    refresh(false);

    return {refresh: refresh};
};
