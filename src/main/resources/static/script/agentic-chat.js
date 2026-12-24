/*
 * Chat client for the "Agentic" feature: sends a message, consumes the SSE stream returned by
 * POST /agentic/chat/{id} via fetch()+ReadableStream (EventSource can't POST), and renders text,
 * tool-call activity and errors as they arrive. Kept in its own file, separate from
 * script/utils.js, so the Agentic module can be lifted out of KSFX later.
 */
(function () {
    'use strict';

    var root = document.getElementById('agenticChatRoot');

    if (!root) {
        return;
    }

    var chatEndpoint = root.dataset.chatEndpoint;
    var downloadEndpoint = root.dataset.downloadEndpoint;
    var olderMessagesEndpoint = root.dataset.olderMessagesEndpoint;
    var csrfHeader = root.dataset.csrfHeader;
    var csrfToken = root.dataset.csrfToken;

    // Must match AgentController.MESSAGE_PAGE_SIZE - no shared-constant channel between the two, so
    // this is the one place on the JS side that needs to stay in sync if that ever changes. Only
    // used to guess whether a "load older" response was a full page (there might be more) or a
    // partial/empty one (definitely the end) - see loadOlderMessages below.
    var MESSAGE_PAGE_SIZE = 25;

    // Fills the rest of the viewport below the sidebar/chat panes instead of the fixed
    // "calc(100vh - 300px)" the CSS used to hardcode - that guessed constant didn't account for
    // the page's actual chrome height (test-instance banner, nav wrapping to two lines on a
    // narrow window, etc.), so it under- or over-shot depending on the page/screen and left a
    // dead strip of unused space below the composer on some screens (see agentic-chat.css's
    // .agentic-sidebar/.agentic-chat-wrapper comments). Measuring the real position at runtime
    // instead is correct regardless of what's above it. Re-run on resize (viewport height/width
    // change, e.g. rotating a tablet or the nav wrapping differently) and window load (web fonts/
    // images loading late can still shift layout after DOMContentLoaded).
    //
    // Each element's own top, not a shared one from their common ancestor: .agentic-chat-wrapper
    // sits below .agentic-toolbar (the title row) inside .agentic-main, so it starts ~40px lower
    // than .agentic-sidebar does - sizing both off one shared top (originally .agentic-layout's)
    // undersized that gap for the wrapper, pushing its bottom edge that far past the viewport and
    // forcing the whole page to scroll just to reach the composer. Capped at maxHeight so a very
    // tall monitor doesn't turn this into a mostly-empty giant panel either.
    function sizeAgenticPanes() {
        var minHeight = window.innerWidth < 768 ? 240 : 360; // phones: header and footer take a larger share
        var maxHeight = 900;
        var chat = document.querySelector('.agentic-chat-wrapper');
        var sidebar = document.querySelector('.agentic-sidebar');
        var layout = document.querySelector('.agentic-layout');

        if (!chat) {
            return;
        }

        // First guess for the chat: from its top to the bottom of the window...
        var top = chat.getBoundingClientRect().top + window.pageYOffset;
        chat.style.height = Math.floor(Math.min(maxHeight, Math.max(minHeight, window.innerHeight - top))) + 'px';

        // ...then take off exactly what the page still sticks out below the window - the footer and
        // all the margins, whatever their size right now - so header, chat and footer fit together
        // and the page itself never scrolls. A few rounds: fractional pixels (zoom, high-DPI) can
        // leave a 1px rest - and a page that scrolls by one pixel still wobbles.
        for (var round = 0; round < 3; round++) {
            var overflow = Math.ceil(document.documentElement.scrollHeight - window.innerHeight);

            if (overflow <= 0) {
                break;
            }

            chat.style.height = Math.floor(Math.max(minHeight, parseFloat(chat.style.height) - overflow)) + 'px';
        }

        // The sidebar is a strip from the breadcrumb bar to the footer: from its own top (pulled up
        // over the breadcrumb's margin) down to the chat's bottom plus the layout's margin. Below the
        // mobile breakpoint it is a fixed slide-in overlay sized by CSS - left alone.
        if (sidebar && getComputedStyle(sidebar).position !== 'fixed') {
            var chatBottom = chat.getBoundingClientRect().bottom;
            var layoutMargin = layout ? parseFloat(getComputedStyle(layout).marginBottom) || 0 : 0;
            sidebar.style.height = Math.ceil(chatBottom + layoutMargin - sidebar.getBoundingClientRect().top) + 'px';
        }
    }

    sizeAgenticPanes();
    window.addEventListener('resize', sizeAgenticPanes);
    // Anything that appears above the chat after loading (the install hint on phones, a banner)
    // pushes the composer below the window - size again whenever the page's height changes. The
    // result is the same for the same page, so this settles after one extra round.
    if (window.ResizeObserver) {
        var sizingQueued = false;
        new ResizeObserver(function () {
            if (sizingQueued) { return; }
            sizingQueued = true;
            window.requestAnimationFrame(function () { sizingQueued = false; sizeAgenticPanes(); });
        }).observe(document.body);
    }
    window.addEventListener('load', sizeAgenticPanes);

    var messagesEl = document.getElementById('agenticMessages');
    var inputEl = document.getElementById('agenticInput');
    var sendBtn = document.getElementById('agenticSendBtn');
    var attachBtn = document.getElementById('agenticAttachBtn');
    var micBtn = document.getElementById('agenticMicBtn');
    var fileInputEl = document.getElementById('agenticFileInput');
    var pendingFilesEl = document.getElementById('agenticPendingFiles');
    var pendingFiles = [];
    // Set true by the voice-input 'result' handler below whenever any speech was recognized for
    // the message currently being composed; read (and reset) once in sendMessage() so the server
    // knows to run its own cleanup pass (see VoiceCleanupService)
    // instead of sending the raw, unpunctuated dictation straight to the agent.
    var wasVoiceInput = false;
    // No-op unless the SpeechRecognition setup below actually replaces it - called from
    // sendMessage() unconditionally (both the Send button and pressing Enter go through it) so a
    // still-running recording always gets stopped as part of sending, instead of silently
    // continuing to listen in the background until the user remembers to click the mic again.
    var stopVoiceInputIfListening = function () {};
    // Overridden by the voice block below; a recording in progress must not be lost to an automatic reload.
    var isVoiceInputListening = function () { return false; };

    // Chat messages are labelled with the sender's first name, not "You" (several members may read
    // the same chat): live bubbles use the logged-in user's label from the page.
    var ROLE_LABELS = { user: root.dataset.userLabel || 'User', assistant: 'Assistant', system: 'System', agent: 'Agent' };

    var TOOL_ICONS = {
        Bash: 'fa-terminal',
        Read: 'fa-file-text-o',
        Write: 'fa-pencil-square-o',
        Edit: 'fa-pencil',
        Grep: 'fa-search',
        Glob: 'fa-folder-open-o',
        WebFetch: 'fa-globe',
        WebSearch: 'fa-globe',
        Task: 'fa-sitemap'
    };

    function scrollToBottom() {
        messagesEl.scrollTop = messagesEl.scrollHeight;
    }

    function createMessageEl(role) {
        var msg = document.createElement('div');
        msg.className = 'agentic-msg agentic-msg--' + role;

        var label = document.createElement('div');
        label.className = 'agentic-role-label';
        label.textContent = ROLE_LABELS[role] || role;
        msg.appendChild(label);

        var bubble = document.createElement('div');
        bubble.className = 'agentic-bubble';
        msg.appendChild(bubble);

        messagesEl.appendChild(msg);
        scrollToBottom();

        return { root: msg, bubble: bubble, toolBody: null };
    }

    function showTyping(bubble) {
        var typing = document.createElement('span');
        typing.className = 'agentic-typing';
        typing.innerHTML = '<span></span><span></span><span></span>';
        bubble.appendChild(typing);
    }

    function clearTyping(bubble) {
        var typing = bubble.querySelector('.agentic-typing');

        if (typing) {
            bubble.removeChild(typing);
        }
    }

    // Renders {fileName, path?} chips into `container` - used both for a just-sent message
    // (container is a freshly created div, `path` not yet known - the upload happens server-side
    // as part of the in-flight request) and for history reloaded from the DB (container is the
    // template's own .agentic-attachments/.agentic-generated-files div, see the parsing loops
    // below, `path` is set there so the chip can link to the download endpoint). Also reused for
    // agent-generated files (see the 'generated_files' SSE handler and the matching history loop)
    // with a different iconClass to distinguish "you gave this to the agent" from the reverse.
    // `path` is always relative to the agent's workspace root - the full path is sent (not just
    // the last segment), since generated files can live in subfolders, not just uploads/.
    // File types the chips know: an icon (Font Awesome 4) and a colour class per kind. Anything
    // else gets the plain file icon. Images additionally show a thumbnail instead of the chip.
    var FILE_KINDS = [
        { kind: 'pdf', icon: 'fa-file-pdf-o', ext: ['pdf'] },
        { kind: 'word', icon: 'fa-file-word-o', ext: ['doc', 'docx', 'odt', 'rtf'] },
        { kind: 'excel', icon: 'fa-file-excel-o', ext: ['xls', 'xlsx', 'ods', 'csv', 'tsv'] },
        { kind: 'powerpoint', icon: 'fa-file-powerpoint-o', ext: ['ppt', 'pptx', 'odp', 'key'] },
        { kind: 'image', icon: 'fa-file-image-o', ext: ['png', 'jpg', 'jpeg', 'gif', 'webp', 'bmp', 'svg'] },
        { kind: 'archive', icon: 'fa-file-archive-o', ext: ['zip', 'gz', 'tgz', 'tar', '7z', 'rar', 'jar'] },
        { kind: 'audio', icon: 'fa-file-audio-o', ext: ['mp3', 'wav', 'm4a', 'ogg', 'flac'] },
        { kind: 'video', icon: 'fa-file-video-o', ext: ['mp4', 'mov', 'webm', 'avi', 'mkv'] },
        { kind: 'code', icon: 'fa-file-code-o', ext: ['java', 'groovy', 'js', 'ts', 'py', 'r', 'sql', 'sh', 'json', 'xml', 'yml', 'yaml', 'html', 'css'] },
        { kind: 'text', icon: 'fa-file-text-o', ext: ['txt', 'md', 'log'] }
    ];
    // Thumbnails only for formats every browser draws (no svg: an uploaded svg is not ours to render inline).
    var PREVIEW_EXT = ['png', 'jpg', 'jpeg', 'gif', 'webp', 'bmp'];

    function fileExtension(name) {
        var match = /\.([a-z0-9]+)$/i.exec(name || '');
        return match ? match[1].toLowerCase() : '';
    }

    function fileKind(name) {
        var ext = fileExtension(name);

        for (var i = 0; i < FILE_KINDS.length; i++) {
            if (FILE_KINDS[i].ext.indexOf(ext) >= 0) {
                return FILE_KINDS[i];
            }
        }

        return { kind: 'other', icon: 'fa-file-o' };
    }

    function canPreview(name) {
        return PREVIEW_EXT.indexOf(fileExtension(name)) >= 0;
    }

    // One attachment: an image thumbnail with its name below, or a chip with the type icon.
    // previewUrl (an object URL of a local file) is used before the file is on the server.
    function buildAttachment(a, href) {
        var name = a.fileName || 'File';
        var previewSrc = a.previewUrl || (href && canPreview(name) ? href : null);
        var el = document.createElement(href ? 'a' : 'span');

        if (href) {
            el.href = href;
            el.target = '_blank';
            el.rel = 'noopener';
            el.title = name;
        }

        if (previewSrc && canPreview(name)) {
            el.className = 'agentic-attachment-thumb';
            var img = document.createElement('img');
            img.src = previewSrc;
            img.alt = name;
            img.loading = 'lazy';
            el.appendChild(img);

            var caption = document.createElement('span');
            caption.className = 'agentic-attachment-thumb-name';
            caption.textContent = name;
            el.appendChild(caption);

            return el;
        }

        var kind = fileKind(name);
        el.className = 'agentic-attachment-chip agentic-file--' + kind.kind;
        var icon = document.createElement('i');
        icon.className = 'fa ' + kind.icon;
        el.appendChild(icon);
        el.appendChild(document.createTextNode(' ' + name));

        return el;
    }

    function renderAttachmentChips(container, attachments) {
        (attachments || []).forEach(function (a) {
            var href = a.path ? downloadEndpoint + '/' + a.path.split('/').map(encodeURIComponent).join('/') : null;
            container.appendChild(buildAttachment(a, href));
        });
    }

    // Object URLs for the thumbnails of chosen files - released when the files are sent or removed.
    var pendingPreviewUrls = [];

    function previewUrlFor(file) {
        if (!canPreview(file.name) || !window.URL || !URL.createObjectURL) {
            return null;
        }

        var url = URL.createObjectURL(file);
        pendingPreviewUrls.push(url);
        return url;
    }

    function releasePreviewUrls() {
        pendingPreviewUrls.forEach(function (url) { URL.revokeObjectURL(url); });
        pendingPreviewUrls = [];
    }

    // The row of removable chips (or thumbnails) shown above the composer for files chosen but not yet sent.
    function renderPendingFiles() {
        releasePreviewUrls();
        pendingFilesEl.innerHTML = '';

        pendingFiles.forEach(function (file, index) {
            var chip = buildAttachment({ fileName: file.name, previewUrl: previewUrlFor(file) }, null);
            chip.classList.add(chip.classList.contains('agentic-attachment-thumb') ? 'agentic-attachment-thumb--pending' : 'agentic-attachment-chip--pending');

            var remove = document.createElement('button');
            remove.type = 'button';
            remove.className = 'agentic-attachment-remove';
            remove.setAttribute('aria-label', 'Remove');
            remove.title = 'Remove';
            remove.textContent = '×';
            remove.addEventListener('click', function () {
                pendingFiles.splice(index, 1);
                renderPendingFiles();
            });
            chip.appendChild(remove);

            pendingFilesEl.appendChild(chip);
        });

        pendingFilesEl.style.display = pendingFiles.length > 0 ? 'flex' : 'none';
    }

    function clearPendingFiles() {
        pendingFiles = [];
        renderPendingFiles();
    }

    function ensureToolContainer(message) {
        if (!message.toolBody) {
            var details = document.createElement('details');
            details.className = 'agentic-tool-activity';

            var summary = document.createElement('summary');
            summary.innerHTML = '<i class="fa fa-wrench"></i> Tool Activity';
            details.appendChild(summary);

            var body = document.createElement('div');
            body.className = 'agentic-tool-activity-body';
            details.appendChild(body);

            message.root.appendChild(details);
            message.toolBody = body;
        }

        return message.toolBody;
    }

    // Truncates long text for display, returning both the shown slice and whether it was cut.
    function truncate(text, max) {
        if (text.length <= max) {
            return { text: text, truncated: false };
        }

        return { text: text.substring(0, max), truncated: true };
    }

    // Renders `fullText` into a <pre>, with a "show full" toggle if it was truncated.
    function appendTruncatable(parent, fullText, max) {
        var pre = document.createElement('pre');
        var cut = truncate(fullText, max);
        pre.textContent = cut.text + (cut.truncated ? '…' : '');
        parent.appendChild(pre);

        if (!cut.truncated) {
            return;
        }

        var expanded = false;
        var toggle = document.createElement('button');
        toggle.type = 'button';
        toggle.className = 'agentic-tool-expand';
        toggle.textContent = 'Show full';

        toggle.addEventListener('click', function () {
            expanded = !expanded;
            pre.textContent = expanded ? fullText : (cut.text + '…');
            toggle.textContent = expanded ? 'Collapse' : 'Show full';
        });

        parent.appendChild(toggle);
    }

    // Renders one structured tool-activity entry ({type:'tool_use',...} or {type:'tool_result',...})
    // as a card. Used identically for live SSE events and for history reloaded from the DB, so
    // there's exactly one place that decides what a tool call looks like.
    function renderToolEntry(container, entry) {
        if (entry.type === 'tool_use') {
            var card = document.createElement('div');
            card.className = 'agentic-tool-call';

            var header = document.createElement('div');
            header.className = 'agentic-tool-call-header';
            header.innerHTML = '<i class="fa ' + (TOOL_ICONS[entry.tool] || 'fa-wrench') + '"></i> <span>' + entry.tool + '</span>';
            card.appendChild(header);

            var input = entry.input || {};

            if (typeof input.description === 'string') {
                var desc = document.createElement('div');
                desc.className = 'agentic-tool-call-desc';
                desc.textContent = input.description;
                card.appendChild(desc);
            }

            if (typeof input.command === 'string') {
                var cmd = document.createElement('pre');
                cmd.className = 'agentic-tool-call-command';
                cmd.textContent = '$ ' + input.command;
                card.appendChild(cmd);
            }

            Object.keys(input).forEach(function (key) {
                if (key === 'command' || key === 'description') {
                    return;
                }

                var value = input[key];
                var valueText = typeof value === 'string' ? value : JSON.stringify(value);
                var cut = truncate(valueText, 200);

                var row = document.createElement('div');
                row.className = 'agentic-tool-call-field';

                var keyEl = document.createElement('span');
                keyEl.className = 'agentic-tool-call-field-key';
                keyEl.textContent = key + ': ';
                row.appendChild(keyEl);

                var valueEl = document.createElement('span');
                valueEl.className = 'agentic-tool-call-field-value';
                valueEl.textContent = cut.text + (cut.truncated ? '…' : '');
                row.appendChild(valueEl);

                card.appendChild(row);
            });

            container.appendChild(card);
        } else if (entry.type === 'tool_result') {
            var resultBlock = document.createElement('div');
            resultBlock.className = 'agentic-tool-result';

            var label = document.createElement('div');
            label.className = 'agentic-tool-result-label';
            label.innerHTML = '<i class="fa fa-reply"></i> Result';
            resultBlock.appendChild(label);

            appendTruncatable(resultBlock, entry.result || '', 500);

            container.appendChild(resultBlock);
        }
    }

    function autoResize() {
        inputEl.style.height = 'auto';
        inputEl.style.height = Math.min(inputEl.scrollHeight, 200) + 'px';
    }

    // The composer stays usable while a turn runs: what is sent then waits in the server-side queue
    // and runs as the next turn (see sendMessage / 'queued' / 'next_turn'). turnBusy only tracks
    // whether a turn is running in this page; read-only viewers keep their disabled composer.
    var turnBusy = false;

    function setSending(sending) {
        turnBusy = sending;

        if (sending) {
            hiddenDuringTurn = false; // a new turn starts watching from scratch (see recoverBrokenStream)
        }
    }

    // Parses one raw multi-line SSE chunk (from the fetch()+ReadableStream buffer in sendMessage())
    // into an {eventName, data} pair and applies it - the manual parsing EventSource does natively
    // but which fetch()-based streaming (needed for POST - EventSource is GET-only) has to redo by
    // hand. The EventSource-based reconnect below (see the 'agentRunning' block) doesn't go through
    // this at all - its listeners get eventName/data pre-split by the browser and call applyEvent
    // directly - but both paths end up rendering through the exact same applyEvent, so a live-sent
    // turn and one you reconnect to mid-flight are visually indistinguishable.
    // ---- Chat queue ---------------------------------------------------------------------------
    function markQueued(msg, queueId) {
        msg.root.classList.add('agentic-msg--queued');
        msg.root.dataset.queueId = queueId;

        var label = msg.root.querySelector('.agentic-role-label');

        if (label && !label.querySelector('.agentic-queued-badge')) {
            var badge = document.createElement('span');
            badge.className = 'agentic-queued-badge';
            badge.textContent = 'wartet';
            label.appendChild(badge);
        }

        if (!msg.root.querySelector('.agentic-msg-delete')) {
            var del = document.createElement('button');
            del.type = 'button';
            del.className = 'agentic-msg-delete';
            del.title = 'Remove from queue';
            del.innerHTML = '<i class="fa fa-trash-o"></i>';
            del.dataset.deleteEndpoint = chatEndpoint.replace(/\/$/, '') + '/queued/' + queueId + '/delete';
            msg.root.insertBefore(del, msg.root.querySelector('.agentic-bubble'));
        }
    }

    function unmarkQueued(el) {
        el.classList.remove('agentic-msg--queued');
        delete el.dataset.queueId;

        var badge = el.querySelector('.agentic-queued-badge');
        if (badge) badge.remove();

        // the queue's remove button points at the queue entry, which no longer exists
        var del = el.querySelector('.agentic-msg-delete');
        if (del) del.remove();
    }

    // "next_turn": the queued messages listed in data just became normal messages and run now.
    // Returns the new answer bubble - placed before any message that is still waiting.
    function startNextTurn(currentAssistant, data) {
        if (currentAssistant) {
            clearTyping(currentAssistant.bubble);
            renderMarkdown([currentAssistant.bubble]);
        }

        JSON.parse(data).forEach(function (pair) {
            var el = messagesEl.querySelector('[data-queue-id="' + pair.queueId + '"]');

            if (el) {
                unmarkQueued(el);
                el.dataset.messageId = pair.messageId;
                return;
            }

            // An entry this page never saw (queued by another agent, or in another tab): render it,
            // in order, before anything that is still waiting.
            var msg = createMessageEl(pair.role === 'agent' ? 'agent' : 'user');
            if (pair.role === 'agent') {
                msg.root.querySelector('.agentic-role-label').textContent = 'Agent: ' + (pair.fromAgentName || '?');
            }
            if (pair.role !== 'agent' && pair.userLabel) {
                msg.root.querySelector('.agentic-role-label').textContent = pair.userLabel;
            }
            msg.bubble.textContent = pair.content || '';
            msg.root.dataset.messageId = pair.messageId;

            var waiting = messagesEl.querySelector('.agentic-msg--queued');
            if (waiting) {
                messagesEl.insertBefore(msg.root, waiting);
            }
        });

        var next = createMessageEl('assistant');
        var stillWaiting = messagesEl.querySelector('.agentic-msg--queued');

        if (stillWaiting) {
            messagesEl.insertBefore(next.root, stillWaiting);
        }

        showTyping(next.bubble);

        return next;
    }

    // Replaces an answer bubble's content with the server's snapshot of the running turn - sent
    // first whenever a stream attaches (send, reload, automatic reconnect). The events that follow
    // continue exactly where the snapshot ends (server-side lock), so this is idempotent.
    function applySnapshot(message, data) {
        var snapshot = typeof data === 'string' ? JSON.parse(data) : data;

        message.bubble.textContent = snapshot.text || '';

        if (snapshot.toolActivity && snapshot.toolActivity.length) {
            var body = ensureToolContainer(message);
            body.innerHTML = '';
            snapshot.toolActivity.forEach(function (entry) {
                renderToolEntry(body, entry);
            });
        }

        showTyping(message.bubble);
        scrollToBottom();
    }

    // THE live path of the chat (since 2026-11-06): an EventSource on the turn - after sending,
    // and when a page loads mid-turn. Replaced the former streamed POST response, which proxies
    // (Edge web isolation) buffered until the turn ended. turn = { assistant: answer bubble }.
    // ---- Polling fallback for buffering proxies ------------------------------------------------
    // The server sends the snapshot the moment a stream attaches; normally it arrives within
    // milliseconds. Edge under web isolation buffers EventSource (and any stream) until it ends -
    // then nothing arrives, and the chat switches to polling the snapshot every 2 s: short, complete
    // requests every proxy passes on at once. Remembered per tab, so later turns poll right away.
    var POLL_MODE_KEY = 'ksfx-chat-poll-mode';
    var STREAM_WATCHDOG_MS = 3000;
    var POLL_INTERVAL_MS_TURN = 2000;

    function pollModeRemembered() {
        try { return sessionStorage.getItem(POLL_MODE_KEY) === '1'; } catch (e) { return false; }
    }

    function rememberPollMode() {
        try { sessionStorage.setItem(POLL_MODE_KEY, '1'); } catch (e) { /* storage unavailable */ }
    }

    function pollTurn(turn) {
        var lastKey = null;

        function next() {
            setTimeout(tick, POLL_INTERVAL_MS_TURN);
        }

        function tick() {
            fetch(root.dataset.snapshotEndpoint, { credentials: 'same-origin', headers: { 'Accept': 'application/json' } })
                .then(function (response) {
                    if (response.status === 401) {
                        reloadKeepingDraft(); // session gone - the reload leads to the login
                        return null;
                    }

                    return response.ok ? response.json() : undefined;
                })
                .then(function (snapshot) {
                    if (snapshot === null) {
                        return;
                    }

                    if (snapshot === undefined) {
                        next(); // transient server problem - try again
                        return;
                    }

                    // Turn over, or the queue hand-off started the next one: the reload shows the
                    // final answer (and follows the next turn, polling again) - simplest correct state.
                    if (!snapshot.running || (lastKey !== null && snapshot.turnKey !== lastKey)) {
                        reloadKeepingDraft();
                        return;
                    }

                    lastKey = snapshot.turnKey;
                    applySnapshot(turn.assistant, snapshot);
                    next();
                })
                .catch(next);
        }

        tick();
    }

    function followTurn(turn) {
        if (pollModeRemembered()) {
            pollTurn(turn);
            return null;
        }

        var stream = new EventSource(root.dataset.streamEndpoint);
        var finished = false;
        var receivedSomething = false;

        // Nothing at all within 3 s (not even the snapshot sent on attach) means something between
        // here and the server buffers the stream: switch to polling for this tab.
        var watchdog = setTimeout(function () {
            if (!receivedSomething && !finished) {
                finished = true;
                stream.close();
                rememberPollMode();
                pollTurn(turn);
            }
        }, STREAM_WATCHDOG_MS);

        stream.addEventListener('snapshot', function (e) {
            receivedSomething = true;
            clearTimeout(watchdog);
            applySnapshot(turn.assistant, e.data);
        });

        ['text', 'tool_use', 'tool_result', 'model', 'usage', 'generated_files'].forEach(function (name) {
            stream.addEventListener(name, function (e) {
                receivedSomething = true;
                applyEvent(name, e.data, turn.assistant);
            });
        });

        // Chat queue hand-off: the queued messages run next on this same stream.
        stream.addEventListener('next_turn', function (e) {
            turn.assistant = startNextTurn(turn.assistant, e.data);
        });

        stream.addEventListener('done', function (e) {
            clearTimeout(watchdog);
            finished = true;
            stream.close();
            clearTyping(turn.assistant.bubble);
            renderMarkdown([turn.assistant.bubble]).then(scrollToBottom);
            setSending(false);

            var info = {};
            try { info = JSON.parse(e.data); } catch (parseError) { /* plain done */ }

            // The turn was over before this stream attached (very fast turn or early failure):
            // nothing streamed, so show the persisted result.
            if (info.notRunning && !receivedSomething) {
                reloadKeepingDraft();
            }
        });

        // Two kinds of 'error' arrive here: the server's error EVENT (carries data - show it), and
        // EventSource's own connection error (no data). On the latter the browser reconnects by
        // itself and the fresh snapshot fills in whatever was missed; only if it gave up for good
        // (CLOSED) does the reload recovery take over.
        stream.addEventListener('error', function (e) {
            if (e.data !== undefined) {
                applyEvent('error', e.data, turn.assistant);
                return;
            }

            if (finished) {
                return;
            }

            if (stream.readyState === EventSource.CLOSED) {
                recoverBrokenStream(turn.assistant, 'connection lost');
            }
        });

        return stream;
    }

    function applyEvent(eventName, data, assistantMessage) {
        if (eventName === 'text') {
            clearTyping(assistantMessage.bubble);

            // JSON-encoded server-side (see AgentTurnService) so embedded newlines/paragraph
            // breaks in the text can't be mistaken for the blank-line SSE event boundary below.
            var textChunk;
            try {
                textChunk = JSON.parse(data);
            } catch (parseError) {
                textChunk = data;
            }

            assistantMessage.bubble.appendChild(document.createTextNode(textChunk));
        } else if (eventName === 'tool_use' || eventName === 'tool_result') {
            clearTyping(assistantMessage.bubble);

            try {
                renderToolEntry(ensureToolContainer(assistantMessage), JSON.parse(data));
            } catch (parseError) {
                renderToolEntry(ensureToolContainer(assistantMessage), { type: eventName, result: data });
            }

            // Re-show the indicator: there's often a gap before the next tool call or the
            // final text while the agent keeps working, and without this it looks hung.
            showTyping(assistantMessage.bubble);
        } else if (eventName === 'model') {
            // Arrives just before 'usage' - remembered so the token line can show it, matching
            // the server-rendered line ("N tokens · model") that a reload would produce.
            assistantMessage.model = JSON.parse(data);
        } else if (eventName === 'usage') {
            var tokens = document.createElement('div');
            tokens.className = 'agentic-message-tokens';
            tokens.textContent = JSON.parse(data) + ' tokens' + (assistantMessage.model ? ' \u00b7 ' + assistantMessage.model : '');
            assistantMessage.root.appendChild(tokens);
        } else if (eventName === 'generated_files') {
            var filesDiv = document.createElement('div');
            filesDiv.className = 'agentic-attachments';
            renderAttachmentChips(filesDiv, JSON.parse(data));
            assistantMessage.root.appendChild(filesDiv);
        } else if (eventName === 'error') {
            clearTyping(assistantMessage.bubble);
            createMessageEl('system').bubble.textContent = data;
        }

        scrollToBottom();
    }

    // ---- Recovering a stream that broke because the app went to the background -----------------
    // Leaving the app (mobile) kills the streaming connection, but the turn keeps running
    // server-side and ends up persisted either way. A reload is the COMPLETE way back: the chat page
    // re-renders the partial turn and re-attaches to the rest (see the 'agentRunning' block below) -
    // re-attaching in place would only receive events from now on and miss what happened meanwhile.
    // No draft to protect: the composer is disabled while a turn runs (setSending), and a stream can
    // only break during one.
    var hiddenDuringTurn = false;
    var reloadWhenVisible = false;

    document.addEventListener('visibilitychange', function () {
        if (document.visibilityState === 'hidden' && turnBusy) {
            hiddenDuringTurn = true;
        }

        if (document.visibilityState === 'visible' && reloadWhenVisible) {
            reloadKeepingDraft();
        }
    });

    // Mobile browsers freeze scripts in the background, so the broken fetch often only rejects
    // AFTER returning - "was the page hidden at some point during this turn" is the reliable test,
    // not "is it hidden right now".
    // Since the composer stays open during a turn (chat queue), a reload could hit a half-typed
    // message: it is parked in sessionStorage (per tab, per agent, never leaves the browser) and
    // restored after the reload. Chosen files and a running dictation cannot be parked, so with
    // either pending there is no automatic reload - the error gets the "Neu laden" button instead.
    var draftKey = 'ksfx-chat-draft:' + chatEndpoint;

    function canReloadSafely() {
        return pendingFiles.length === 0 && !isVoiceInputListening();
    }

    function reloadKeepingDraft() {
        try {
            if (inputEl.value) {
                sessionStorage.setItem(draftKey, inputEl.value);
            }
        } catch (storageError) {
            // storage unavailable (private mode quota etc.) - the reload still recovers the turn
        }

        location.reload();
    }

    try {
        var parkedDraft = sessionStorage.getItem(draftKey);

        if (parkedDraft !== null) {
            sessionStorage.removeItem(draftKey);

            if (!inputEl.value && !inputEl.disabled) {
                inputEl.value = parkedDraft;
            }
        }
    } catch (storageError) {
        // nothing parked / storage unavailable
    }

    function recoverBrokenStream(assistantMessage, error) {
        if (hiddenDuringTurn && canReloadSafely()) {
            if (document.visibilityState === 'visible') {
                reloadKeepingDraft();
            } else {
                reloadWhenVisible = true;
            }

            return;
        }

        // A real network problem while watching: say so, and offer the same complete way back.
        clearTyping(assistantMessage.bubble);
        var errorMessage = createMessageEl('system');
        errorMessage.bubble.textContent = 'Connection error: ' + error + ' ';
        var reloadBtn = document.createElement('button');
        reloadBtn.type = 'button';
        reloadBtn.className = 'agentic-reload-btn';
        reloadBtn.textContent = 'Neu laden';
        reloadBtn.addEventListener('click', function () {
            reloadKeepingDraft();
        });
        errorMessage.bubble.appendChild(reloadBtn);
        setSending(false);
    }

    function sendMessage() {
        stopVoiceInputIfListening();

        var text = inputEl.value.trim();

        if (!text && pendingFiles.length === 0) {
            return;
        }

        var userMessage = createMessageEl('user');
        userMessage.bubble.textContent = text;

        // Mirrors the server-rendered icon (agent_chat.html, for m.voiceInput) so a message shows
        // it immediately, not just after the next page reload - read before wasVoiceInput gets
        // reset below.
        if (wasVoiceInput) {
            var voiceIcon = document.createElement('i');
            voiceIcon.className = 'fa fa-microphone agentic-voice-indicator';
            voiceIcon.title = 'Sent via voice input - cleaned up automatically, worth a glance if something reads oddly';
            userMessage.root.querySelector('.agentic-role-label').appendChild(voiceIcon);
        }

        var attachDiv = null;

        if (pendingFiles.length > 0) {
            attachDiv = document.createElement('div');
            attachDiv.className = 'agentic-attachments';
            // Own object URLs (not the pending ones, those are released right below) - the bubble
            // keeps its thumbnails until the page reloads.
            renderAttachmentChips(attachDiv, pendingFiles.map(function (f) {
                return { fileName: f.name, previewUrl: canPreview(f.name) && window.URL ? URL.createObjectURL(f) : null };
            }));
            userMessage.root.appendChild(attachDiv);
        }

        var formData = new FormData();
        formData.append('message', text);
        formData.append('voiceInput', wasVoiceInput ? 'true' : 'false');
        wasVoiceInput = false;
        pendingFiles.forEach(function (file) {
            formData.append('files', file);
        });
        clearPendingFiles();
        inputEl.value = '';
        autoResize();

        // A turn already runs in this page: the server will queue this message, so no answer
        // bubble yet. Otherwise a normal turn starts.
        var turn = { assistant: null };

        if (turnBusy) {
            userMessage.root.classList.add('agentic-msg--queued');
        } else {
            setSending(true);
            turn.assistant = createMessageEl('assistant');
            showTyping(turn.assistant.bubble);
        }

        // No Content-Type header here - the browser sets multipart/form-data with the correct
        // boundary itself; setting it manually would drop the boundary and break parsing server-side.
        var headers = {};
        headers[csrfHeader] = csrfToken;

        // The POST only sends; it answers at once (started / queued / error). The answer then
        // streams over followTurn's EventSource.
        fetch(chatEndpoint, {
            method: 'POST',
            headers: headers,
            body: formData
        }).then(function (response) {
            return response.json();
        }).then(function (result) {
            if (result.status === 'error') {
                if (turn.assistant) {
                    clearTyping(turn.assistant.bubble);
                    turn.assistant.root.remove();
                    setSending(false);
                }

                userMessage.root.classList.remove('agentic-msg--queued');
                createMessageEl('system').bubble.textContent = result.error || 'Could not send the message.';
                return;
            }

            // Voice input the voice access could not clean up (off, no key, failed): sent as dictated -
            // the mic icon says so, worth a glance at the text.
            if (result.voiceCleaned === false) {
                var micIcon = userMessage.root.querySelector('.agentic-voice-indicator');
                if (micIcon) {
                    micIcon.classList.add('agentic-voice-indicator--raw');
                    micIcon.title = 'Sent via voice input as dictated - not cleaned up (voice access off or unavailable)';
                }
            }

            // The server stored the files: from now on the chips link to them (download, full image).
            if (attachDiv && result.attachments && result.attachments.length) {
                attachDiv.querySelectorAll('img').forEach(function (img) {
                    if (img.src.indexOf('blob:') === 0) {
                        URL.revokeObjectURL(img.src);
                    }
                });
                attachDiv.innerHTML = '';
                renderAttachmentChips(attachDiv, result.attachments);
            }

            if (result.status === 'queued') {
                if (turn.assistant) {
                    // This page thought the agent was idle, but a turn was running (another tab, a
                    // schedule, another agent): the reload shows that turn and the queue correctly.
                    reloadKeepingDraft();
                    return;
                }

                markQueued(userMessage, result.queueId);

                if (result.content) {
                    userMessage.bubble.textContent = result.content;
                }

                return;
            }

            // started (voice input: the server returns the cleaned-up text)
            if (result.content) {
                userMessage.bubble.textContent = result.content;
            }

            if (!turn.assistant) {
                // Sent as "queued", but the previous turn had just ended: it runs right away.
                unmarkQueued(userMessage.root);
                setSending(true);
                turn.assistant = createMessageEl('assistant');
                showTyping(turn.assistant.bubble);
            }

            followTurn(turn);
        }).catch(function (error) {
            if (turn.assistant) {
                recoverBrokenStream(turn.assistant, error);
            } else {
                createMessageEl('system').bubble.textContent = 'Could not queue the message: ' + error;
            }
        });
    }

    sendBtn.addEventListener('click', sendMessage);

    inputEl.addEventListener('keydown', function (event) {
        if (event.key === 'Enter' && !event.shiftKey) {
            event.preventDefault();
            sendMessage();
        }
    });

    inputEl.addEventListener('input', autoResize);

    attachBtn.addEventListener('click', function () {
        fileInputEl.click();
    });

    fileInputEl.addEventListener('change', function () {
        Array.prototype.forEach.call(fileInputEl.files, function (file) {
            pendingFiles.push(file);
        });
        fileInputEl.value = ''; // reset so picking the same file again later still fires 'change'
        renderPendingFiles();
    });

    // Ctrl+V / Cmd+V into the message field: screenshots and copied files become pending
    // attachments, exactly like files chosen with the paperclip. Plain text pastes as before - and
    // when the clipboard carries text AND an image (copying from Word or a web page), the text wins,
    // that is what the user meant to paste into a text field.
    inputEl.addEventListener('paste', function (e) {
        var data = e.clipboardData;

        if (!data || !data.files || data.files.length === 0 || attachBtn.disabled) {
            return;
        }

        if ((data.getData('text/plain') || '').trim() !== '') {
            return;
        }

        e.preventDefault();

        Array.prototype.forEach.call(data.files, function (file) {
            pendingFiles.push(namePastedFile(file));
        });
        renderPendingFiles();
    });

    // Drag & drop: files dropped anywhere on the chat column become pending attachments, like the
    // paperclip and Ctrl+V. While files are dragged over it, the composer is highlighted. Text or
    // links dragged in (no files) keep the browser's normal behaviour. dragenter/dragleave fire for
    // every child element, so a counter tells when the pointer really left the column.
    var chatColumn = document.getElementById('agenticChatRoot');
    var composerEl = inputEl.closest('.agentic-composer');
    var dragDepth = 0;

    function draggingFiles(e) {
        return e.dataTransfer && Array.prototype.indexOf.call(e.dataTransfer.types || [], 'Files') >= 0 && !attachBtn.disabled;
    }

    function setDropHighlight(on) {
        if (composerEl) {
            composerEl.classList.toggle('agentic-composer--drop', on);
        }
    }

    if (chatColumn) {
        chatColumn.addEventListener('dragenter', function (e) {
            if (!draggingFiles(e)) {
                return;
            }

            e.preventDefault();
            dragDepth++;
            setDropHighlight(true);
        });

        chatColumn.addEventListener('dragover', function (e) {
            if (!draggingFiles(e)) {
                return;
            }

            e.preventDefault(); // without this the browser would open the file instead of dropping it here
            e.dataTransfer.dropEffect = 'copy';
        });

        chatColumn.addEventListener('dragleave', function (e) {
            if (!draggingFiles(e)) {
                return;
            }

            dragDepth = Math.max(0, dragDepth - 1);

            if (dragDepth === 0) {
                setDropHighlight(false);
            }
        });

        chatColumn.addEventListener('drop', function (e) {
            if (!draggingFiles(e)) {
                return;
            }

            e.preventDefault();
            dragDepth = 0;
            setDropHighlight(false);

            // Dropped files come from disk and keep their own names.
            Array.prototype.forEach.call(e.dataTransfer.files, function (file) {
                pendingFiles.push(file);
            });
            renderPendingFiles();
            inputEl.focus();
        });
    }

    // Screenshots arrive as "image.png" (or without a name at all) - give them a readable, unique
    // one, so two pasted screenshots in one message do not end up as the same file for the agent.
    function namePastedFile(file) {
        if (file.name && !/^image\.(png|jpe?g|gif|webp|bmp)$/i.test(file.name)) {
            return file;
        }

        var now = new Date();
        var pad = function (n) { return (n < 10 ? '0' : '') + n; };
        var stamp = now.getFullYear() + pad(now.getMonth() + 1) + pad(now.getDate()) + '-' +
                pad(now.getHours()) + pad(now.getMinutes()) + pad(now.getSeconds());
        var extension = (file.type && file.type.indexOf('image/') === 0) ? file.type.substring(6).replace('jpeg', 'jpg') : 'png';
        var base = 'screenshot-' + stamp;
        var name = base + '.' + extension;

        // Two pastes within the same second, or several images in one paste.
        for (var n = 2; pendingFiles.some(function (f) { return f.name === name; }); n++) {
            name = base + '-' + n + '.' + extension;
        }

        try {
            return new File([file], name, { type: file.type });
        } catch (err) {
            return file; // very old browsers without the File constructor keep the original name
        }
    }

    // Web Speech API (SpeechRecognition) - browser-only, no server round-trip. Hidden by default in
    // the template; only shown if the browser actually implements it (Chrome/Edge today; Firefox has
    // none, Safari's is limited) and only reachable at all over a secure context (https, or
    // localhost - see the Windows/Fritzbox discussion this was built from). Dictates straight into
    // the textarea rather than auto-sending, so a misheard word can still be corrected before Enter.
    var SpeechRecognitionCtor = window.SpeechRecognition || window.webkitSpeechRecognition;

    if (SpeechRecognitionCtor && micBtn) {
        micBtn.hidden = false;

        var recognition = new SpeechRecognitionCtor();
        recognition.lang = document.documentElement.lang || 'de-DE';
        recognition.continuous = true;
        recognition.interimResults = true;

        var listening = false;
        var baseText = '';
        // True only while the button itself is asking recognition to stop - lets the 'end' handler
        // tell "user clicked the button" apart from "the browser/OS ended the session on its own"
        // (Android in particular has been seen to stop after a few seconds of silence, or after its
        // own internal max-duration cap, even with continuous=true set below).
        var manualStop = false;
        // Set by the 'error' handler for a real failure (bad permissions, no mic, ...) so the 'end'
        // handler that always follows it doesn't also try to transparently restart into the same
        // failure - see both handlers below.
        var fatalError = false;
        // Set when sending ends the recording: everything recognition still delivers afterwards
        // belongs to a message that is already on its way. Without this, a final result arriving
        // after the send rewrote the just-cleared input with the whole dictation, and re-set
        // wasVoiceInput so the NEXT message was wrongly flagged as voice (found 2026-10-29).
        // Cleared again when the next recording starts.
        var discardResults = false;

        // Two earlier versions of this handler both assumed event.results entries are disjoint
        // chunks that should simply be concatenated - one summed from event.resultIndex onward
        // (double-counted revisions of the same entry), the other rebuilt the whole array fresh
        // each event but still joined every entry (double-counted across separate entries instead).
        // Neither matches what was actually observed on Android Chrome, 2026-09-15: multiple
        // entries marked isFinal, each one a fuller revision of the last, e.g. "hallo" / "hallo" /
        // "hallo das" / "hallo das ist" / ... / "hallo das ist nur ein Test" all landing as
        // separate array entries - i.e. Android re-finalizes the same growing utterance repeatedly
        // instead of updating one entry in place. Concatenating those repeats the shared prefix
        // every time ("hallo hallo hallo das hallo das ist..."). Fix: when the next chunk already
        // starts with everything accumulated so far, it's a fuller revision of the same utterance -
        // replace instead of append. Only append when the chunk is genuinely new (doesn't extend
        // what's already there), which is what lets multiple distinct sentences within one
        // continuous session still accumulate correctly.
        recognition.addEventListener('result', function (event) {
            if (discardResults) {
                return;
            }

            // Compared against the last committed segment only, not the whole accumulated text -
            // comparing against everything would (and, while building this fix, briefly did) wrongly
            // merge two genuinely separate sentences whenever the second one doesn't happen to start
            // with the first one's text too.
            var segments = [];

            for (var i = 0; i < event.results.length; i++) {
                var chunk = event.results[i][0].transcript.trim();

                if (!chunk) {
                    continue;
                }

                var lastSegment = segments.length ? segments[segments.length - 1] : '';

                if (lastSegment && chunk.toLowerCase().indexOf(lastSegment.toLowerCase()) === 0) {
                    segments[segments.length - 1] = chunk;
                } else {
                    segments.push(chunk);
                }
            }

            wasVoiceInput = true;
            inputEl.value = (baseText ? baseText + ' ' : '') + segments.join(' ');
            autoResize();
            // Setting .value programmatically doesn't move the caret the way actually typing does,
            // so once the textarea hits autoResize's 200px cap and starts scrolling internally, the
            // view stays wherever it happened to be - typically the top - instead of following the
            // text being dictated. Pin it to the bottom on every update so what's currently being
            // said is always the visible part.
            inputEl.scrollTop = inputEl.scrollHeight;
        });

        // Screen Wake Lock API - keeps the display (not the CPU/mic) from sleeping while actively
        // dictating, so a phone locking itself mid-sentence doesn't silently kill the recording.
        // Chrome/Edge only (desktop and Android) as of writing, same rough support picture as
        // SpeechRecognition itself - feature-detected, so unsupported browsers just keep today's
        // behavior (screen can sleep, exactly as before this was added).
        var wakeLock = null;

        function requestWakeLock() {
            if (!('wakeLock' in navigator)) {
                return;
            }

            navigator.wakeLock.request('screen').then(function (lock) {
                wakeLock = lock;
            }).catch(function () {
                // Permission/policy denied (e.g. battery saver) - dictation still works fine, the
                // screen just might time out during a long recording, same as before this existed.
            });
        }

        function releaseWakeLock() {
            if (wakeLock) {
                wakeLock.release().catch(function () {});
                wakeLock = null;
            }
        }

        // The OS/browser force-releases the lock whenever the page is hidden (switching apps,
        // locking the screen manually) - it does NOT come back on its own once the page is visible
        // again, so a recording that's still going needs to explicitly re-request it.
        document.addEventListener('visibilitychange', function () {
            if (document.visibilityState === 'visible' && listening) {
                requestWakeLock();
            }
        });

        recognition.addEventListener('end', function () {
            if (manualStop || fatalError) {
                manualStop = false;
                fatalError = false;
                listening = false;
                micBtn.classList.remove('agentic-mic-btn--active');
                releaseWakeLock();
                return;
            }

            // Neither the user nor a real error ended this - the browser/OS did, on its own.
            // Restart transparently so the mic stays "listening" for as long as the button says it
            // is. A fresh start() begins a brand new event.results array from scratch, so whatever
            // was recognized in the session that just ended has to be folded into baseText first,
            // exactly like a manual click-to-start does - otherwise the restart would silently wipe
            // it from the field.
            baseText = inputEl.value.trim();

            try {
                recognition.start();
            } catch (e) {
                listening = false;
                micBtn.classList.remove('agentic-mic-btn--active');
            }
        });

        recognition.addEventListener('error', function (event) {
            // 'no-speech' is the OS/browser's own silence timeout, not a real failure - it's
            // immediately followed by 'end' (handled above), which is what actually restarts.
            // 'aborted' is what stop()/abort() themselves report; ignored here for the same reason.
            if (event.error === 'no-speech' || event.error === 'aborted') {
                return;
            }

            fatalError = true;
            // event.error is the browser's own error code (e.g. 'not-allowed', 'service-not-allowed',
            // 'audio-capture', 'network') - surfaced verbatim since it's the fastest way to tell apart
            // "no https", "mic permission denied" and "no mic hardware" without guessing.
            alert('Voice input failed: ' + event.error);
        });

        function stopListening() {
            manualStop = true;
            recognition.stop();
        }

        // Called by sendMessage(): abort() rather than the button's stop() - stop() lets the
        // recognizer finish the pending audio and deliver one more result, which used to land in
        // the input AFTER it had been cleared. abort() drops pending results; discardResults guards
        // against any that still slip through. Nothing is lost: the message sends the text that was
        // in the field when the button was pressed.
        isVoiceInputListening = function () { return listening; };

        stopVoiceInputIfListening = function () {
            if (listening) {
                discardResults = true;
                manualStop = true;
                recognition.abort();
            }
        };

        micBtn.addEventListener('click', function () {
            if (listening) {
                stopListening();
                return;
            }

            baseText = inputEl.value.trim();
            discardResults = false;
            listening = true;
            micBtn.classList.add('agentic-mic-btn--active');
            requestWakeLock();
            recognition.start();
        });
    }

    // Server-rendered history (both the page's initial batch and any "load older" page fetched
    // later - see loadOlderMessages) only embeds each message's attachments/tool activity as raw
    // JSON strings (see agent_chat.html) - render the same chips/cards used for live streaming,
    // right here, so there's one formatting implementation instead of duplicating it in Thymeleaf.
    // Idempotent by construction rather than by scoping to "just the new nodes": each data-*
    // attribute is deleted once consumed, so a selector requiring it present can never match
    // something already-hydrated, however many times (page load, then any number of "load older"
    // clicks) this runs over the whole document.
    // ---- Markdown in agent answers ---------------------------------------------------------------
    // Finished assistant answers render as Markdown through the same vendored Toast UI viewer the
    // wiki and the issues use (one renderer, same look; its viewer sanitizes HTML). Lazy-loaded
    // once. Live text stays plain while it streams - half a table would flicker on every chunk - and
    // is rendered once its turn ends. If the renderer cannot load, the plain text simply stays.
    var markdownReady = null;

    function loadMarkdownRenderer() {
        if (!markdownReady) {
            markdownReady = new Promise(function (resolve, reject) {
                if (window.toastui && window.toastui.Editor) {
                    resolve();
                    return;
                }

                var link = document.createElement('link');
                link.rel = 'stylesheet';
                link.href = root.dataset.toastuiCss;
                document.head.appendChild(link);

                var script = document.createElement('script');
                script.src = root.dataset.toastuiJs;
                script.onload = resolve;
                script.onerror = reject;
                document.head.appendChild(script);
            });
        }

        return markdownReady;
    }

    // Renders the given answer bubbles; resolves once done (or failed - then they stay plain text).
    function renderMarkdown(bubbles) {
        bubbles = Array.prototype.filter.call(bubbles, function (bubble) {
            return !bubble.classList.contains('agentic-bubble--md') && bubble.textContent.trim() !== '';
        });

        if (!bubbles.length || !root.dataset.toastuiJs) {
            return Promise.resolve();
        }

        return loadMarkdownRenderer().then(function () {
            bubbles.forEach(function (bubble) {
                var markdown = bubble.textContent;
                bubble.textContent = '';
                bubble.classList.add('agentic-bubble--md');
                window.toastui.Editor.factory({ el: bubble, viewer: true, initialValue: markdown });
            });
        }).catch(function (error) {
            console.error('Markdown renderer not available', error);
        });
    }

    // The persisted answers on the page (they carry a message id; live and in-progress ones do not).
    function renderHistoryMarkdown() {
        return renderMarkdown(document.querySelectorAll('.agentic-msg--assistant[data-message-id] > .agentic-bubble'));
    }

    function hydrateHistory() {
        document.querySelectorAll('.agentic-attachments[data-attachments]').forEach(function (el) {
            try {
                renderAttachmentChips(el, JSON.parse(el.dataset.attachments));
            } catch (parseError) {
                // malformed - leave the (empty) placeholder rather than losing the message
            }

            delete el.dataset.attachments;
        });

        document.querySelectorAll('.agentic-generated-files[data-generated-files]').forEach(function (el) {
            try {
                renderAttachmentChips(el, JSON.parse(el.dataset.generatedFiles));
            } catch (parseError) {
                // malformed - leave the (empty) placeholder rather than losing the message
            }

            delete el.dataset.generatedFiles;
        });

        document.querySelectorAll('.agentic-tool-activity-body[data-tool-activity]').forEach(function (body) {
            try {
                JSON.parse(body.dataset.toolActivity).forEach(function (entry) {
                    renderToolEntry(body, entry);
                });
            } catch (parseError) {
                // Pre-existing rows saved before this format changed (or anything malformed) - show
                // as-is rather than losing the data.
                var pre = document.createElement('pre');
                pre.textContent = body.dataset.toolActivity;
                body.appendChild(pre);
            }

            delete body.dataset.toolActivity;
        });

        return renderHistoryMarkdown();
    }

    hydrateHistory().then(function () {
        // Rendered Markdown is taller than the plain text was - stay at the bottom unless the user
        // has scrolled in the meantime (pinUntil is 0 then, see pinToBottom below).
        if (pinUntil) {
            scrollToBottom();
        }
    });

    // Exposed globally so agentic-search.js can reuse this exact rendering logic for the message
    // bubbles it injects into the search-context view (see its loadContext()), instead of
    // duplicating attachment/tool-activity chip rendering there. Idempotent (see the comment on the
    // function itself), so calling it again for a document that already contains hydrated history
    // elsewhere is harmless.
    window.agenticHydrateHistory = hydrateHistory;

    // If this agent had a turn already running when the page loaded (see AgentController.chat()'s
    // partialText/partialToolActivity and the '#agenticInProgressMessage' block in agent_chat.html),
    // catch up on it: show the busy indicator and keep appending everything still to come, exactly
    // like a turn started from this page - see EventSource below. Without this, navigating to
    // another agent and back used to silently lose both the busy indicator and any not-yet-persisted
    // output, even though the turn itself kept running server-side the whole time.
    if (root.dataset.agentRunning === 'true') {
        var inProgressEl = document.getElementById('agenticInProgressMessage');

        var assistantMessage = inProgressEl
            ? {
                root: inProgressEl,
                bubble: inProgressEl.querySelector('.agentic-bubble'),
                // Reuse the server-rendered tool block (hydrateHistory) so the snapshot refills it
                // instead of ensureToolContainer creating a second one.
                toolBody: inProgressEl.querySelector('.agentic-tool-activity-body')
            }
            : createMessageEl('assistant');

        showTyping(assistantMessage.bubble);
        setSending(true);

        // Same live path as after sending; the snapshot it starts with supersedes the partial text
        // the server rendered into the page.
        followTurn({ assistant: assistantMessage });
    }

    // Per-message delete (the small trash icon revealed on hover, see .agentic-msg-delete in
    // agentic-chat.css) - event delegation on the container, same pattern as the sidebar's stop
    // button below, since messages are added dynamically (sendMessage()) as well as server-rendered.
    messagesEl.addEventListener('click', function (e) {
        var deleteBtn = e.target.closest('.agentic-msg-delete');

        if (!deleteBtn) {
            return;
        }

        e.preventDefault();

        if (!window.confirm('Diese Nachricht löschen?')) {
            return;
        }

        var msgEl = deleteBtn.closest('.agentic-msg');
        var headers = {};
        headers[csrfHeader] = csrfToken;

        fetch(deleteBtn.dataset.deleteEndpoint, { method: 'POST', headers: headers })
            .then(function (response) { return response.ok ? response.json() : { deleted: false }; })
            .then(function (result) {
                if (result.deleted && msgEl) {
                    msgEl.remove();
                }
            })
            .catch(function () {
                // best-effort - leave the message in place, user can retry
            });
    });

    // "Load older messages" - AgentController.chat() only sends the most recent MESSAGE_PAGE_SIZE
    // rows (a chat with months of history used to mean loading and rendering every single message,
    // every time the page opened - unbounded growth). This fetches and prepends one page further
    // back each click, keyed off whichever message is currently oldest in the DOM rather than a
    // separately-tracked cursor variable, so it stays correct regardless of how many pages have
    // already been loaded.
    var loadOlderBtn = document.getElementById('agenticLoadOlder');

    if (loadOlderBtn && olderMessagesEndpoint) {
        loadOlderBtn.addEventListener('click', function () {
            var oldestEl = messagesEl.querySelector('.agentic-msg[data-message-id]');

            if (!oldestEl) {
                loadOlderBtn.remove();
                return;
            }

            loadOlderBtn.disabled = true;

            var previousScrollHeight = messagesEl.scrollHeight;
            var previousScrollTop = messagesEl.scrollTop;

            fetch(olderMessagesEndpoint + '?beforeId=' + encodeURIComponent(oldestEl.dataset.messageId))
                .then(function (response) { return response.ok ? response.text() : ''; })
                .then(function (html) {
                    var container = document.createElement('div');
                    container.innerHTML = html;
                    var fetchedCount = container.querySelectorAll('.agentic-msg').length;

                    loadOlderBtn.insertAdjacentHTML('afterend', html);

                    // Prepending content above the current scroll position shoves everything below
                    // it down by the same amount - without this, the view visibly jumps and whatever
                    // you were reading scrolls out of view instead of staying put. Again once the
                    // new answers are rendered as Markdown (asynchronously, and taller).
                    function keepPosition() {
                        messagesEl.scrollTop = previousScrollTop + (messagesEl.scrollHeight - previousScrollHeight);
                    }

                    hydrateHistory().then(keepPosition);
                    keepPosition();

                    if (fetchedCount < MESSAGE_PAGE_SIZE) {
                        loadOlderBtn.remove();
                    } else {
                        loadOlderBtn.disabled = false;
                    }
                })
                .catch(function () {
                    loadOlderBtn.disabled = false;
                });
        });
    }

    // Keep the chat at the bottom for a moment after the page loads: in Edge under web isolation the
    // page is rendered remotely and the layout settles late - even after 'load' when CSS and fonts
    // come from the cache (switching agents) - so a single scroll can land at the top. Pinned on every
    // frame until 2 s after 'load', and released at once when the user scrolls, taps or types.
    var pinUntil = Date.now() + 2000;
    function pinToBottom() {
        if (Date.now() > pinUntil) return;
        scrollToBottom();
        requestAnimationFrame(pinToBottom);
    }
    function releasePin() { pinUntil = 0; }
    ['wheel', 'touchstart', 'mousedown', 'keydown'].forEach(function (type) {
        window.addEventListener(type, releasePin, { passive: true, once: true });
    });
    window.addEventListener('load', function () {
        if (!pinUntil) return;
        var running = Date.now() <= pinUntil;
        pinUntil = Date.now() + 2000;
        if (!running) pinToBottom();
    });
    pinToBottom();
    autoResize();
})();

/*
 * Sidebar live-status polling: shows a pulsing dot + tooltip on any agent that's currently
 * working (thinking / tool / etc.), even for agents you're not actively chatting with. Separate
 * IIFE from the chat client above since it only needs the sidebar, not #agenticChatRoot.
 */
(function () {
    'use strict';

    var sidebar = document.querySelector('.agentic-sidebar');

    if (!sidebar) {
        return;
    }

    // Mobile: sidebar starts as a closed slide-in overlay (see the max-width:768px block in
    // agentic-chat.css) - the hamburger button opens it, the backdrop or Escape closes it. No
    // open/closed state persisted across page loads: every agent switch is a full navigation
    // (not a SPA), so "start closed on the new page" is already the right default, same as most
    // mobile chat apps landing on the conversation rather than the list.
    var sidebarToggle = document.getElementById('agenticSidebarToggle');
    var backdrop = document.getElementById('agenticBackdrop');

    function closeSidebar() {
        sidebar.classList.remove('agentic-sidebar--open');

        if (backdrop) {
            backdrop.classList.remove('agentic-backdrop--visible');
        }
    }

    if (sidebarToggle && backdrop) {
        sidebarToggle.addEventListener('click', function () {
            sidebar.classList.add('agentic-sidebar--open');
            backdrop.classList.add('agentic-backdrop--visible');
        });

        backdrop.addEventListener('click', closeSidebar);

        document.addEventListener('keydown', function (e) {
            if (e.key === 'Escape') {
                closeSidebar();
            }
        });
    }

    // Units: every unit group can be collapsed; open by default. The collapsed units are remembered
    // per browser (localStorage, unit ids), the open agent's unit always starts open so the active
    // entry is never hidden.
    var UNITS_KEY = 'ksfx-agent-units-collapsed';

    function collapsedUnits() {
        try {
            return JSON.parse(localStorage.getItem(UNITS_KEY)) || [];
        } catch (e) {
            return [];
        }
    }

    function setUnitCollapsed(unit, collapsed) {
        unit.classList.toggle('agentic-sidebar-unit--collapsed', collapsed);
        unit.querySelector('.agentic-sidebar-unit-head').setAttribute('aria-expanded', collapsed ? 'false' : 'true');
    }

    var initiallyCollapsed = collapsedUnits();

    sidebar.querySelectorAll('.agentic-sidebar-unit').forEach(function (unit) {
        if (initiallyCollapsed.indexOf(unit.dataset.unitId) >= 0 && !unit.classList.contains('agentic-sidebar-unit--current')) {
            setUnitCollapsed(unit, true);
        }
    });

    sidebar.addEventListener('click', function (e) {
        var head = e.target.closest('.agentic-sidebar-unit-head');

        if (!head) {
            return;
        }

        var unit = head.closest('.agentic-sidebar-unit');
        var collapse = !unit.classList.contains('agentic-sidebar-unit--collapsed');
        var stored = collapsedUnits().filter(function (id) { return id !== unit.dataset.unitId; });

        if (collapse) {
            stored.push(unit.dataset.unitId);
        }

        setUnitCollapsed(unit, collapse);

        try {
            localStorage.setItem(UNITS_KEY, JSON.stringify(stored));
        } catch (err) {
            // private mode / storage full - the unit just won't stay collapsed across pages
        }
    });

    var statusEndpoint = sidebar.dataset.statusEndpoint;
    var csrfHeader = sidebar.dataset.csrfHeader;
    var csrfToken = sidebar.dataset.csrfToken;
    var POLL_INTERVAL_MS = 2500;

    function applyStatuses(statuses) {
        var items = sidebar.querySelectorAll('.agentic-sidebar-item[data-agent-id]');

        items.forEach(function (item) {
            var statusText = statuses[item.dataset.agentId];
            var statusEl = item.querySelector('.agentic-sidebar-item-status');

            if (statusText) {
                item.classList.add('agentic-sidebar-item--running');
                statusEl.title = statusText;
            } else {
                item.classList.remove('agentic-sidebar-item--running');
                statusEl.title = '';
            }
        });

        // A collapsed unit still shows that something runs in it (CSS shows this only while collapsed).
        sidebar.querySelectorAll('.agentic-sidebar-unit').forEach(function (unit) {
            var running = unit.querySelectorAll('.agentic-sidebar-item--running').length;

            unit.classList.toggle('agentic-sidebar-unit--running', running > 0);
            unit.querySelector('.agentic-sidebar-unit-running-text').textContent = running > 0 ? running + ' running' : '';
        });
    }

    function poll() {
        fetch(statusEndpoint)
            .then(function (response) {
                if (response.status === 401) {
                    // Session expired: stop polling (the server answers background requests with a
                    // clean 401 now, see WebSecurityConfig) - the next real navigation goes to the
                    // login page anyway, and a dead poll must not keep overwriting anything.
                    clearInterval(pollTimer);
                    return {};
                }
                return response.ok ? response.json() : {};
            })
            .then(applyStatuses)
            .catch(function () {
                // transient polling error - just wait for the next tick
            });
    }

    sidebar.addEventListener('click', function (e) {
        var stopBtn = e.target.closest('.agentic-sidebar-item-stop');

        if (!stopBtn) {
            return;
        }

        e.preventDefault();

        var headers = {};
        headers[csrfHeader] = csrfToken;

        fetch(stopBtn.dataset.stopEndpoint, { method: 'POST', headers: headers })
            .then(poll)
            .catch(function () {
                // best-effort - the next scheduled poll will reconcile the sidebar either way
            });
    });

    poll();
    var pollTimer = setInterval(poll, POLL_INTERVAL_MS);
})();
