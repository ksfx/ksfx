// The line between a side column and the page (Knowledge: the page tree, Team: the list of
// teammates) can be dragged. The width is a CSS variable on <html> (--ks-split-wiki / -team,
// used in simple.css), remembered in this browser and set again in layout.html before the page is
// drawn. Wide screens only: on a phone these columns are slide-in menus.
(function () {
    var MIN = 180, MAX = 900;
    var columns = [{ key: 'wiki', selector: '.wiki-layout > .wiki-sidebar', standard: 260 }, { key: 'team', selector: '.agentic-layout > .agentic-sidebar', standard: 240 }];
    var root = document.documentElement;
    var title = (document.currentScript && document.currentScript.getAttribute('data-title')) || 'Drag to change the width';

    columns.forEach(function (column) {
        var side = document.querySelector(column.selector);

        if (!side) {
            return;
        }

        var handle = document.createElement('div');
        handle.className = 'ksfx-split';
        handle.setAttribute('role', 'separator');
        handle.setAttribute('aria-orientation', 'vertical');
        handle.setAttribute('tabindex', '0');
        handle.title = title;
        handle.setAttribute('aria-label', handle.title);
        side.classList.add('ksfx-split-host');
        side.appendChild(handle);

        function limit(width) {
            var room = side.parentElement.getBoundingClientRect().width;

            return Math.round(Math.max(MIN, Math.min(width, MAX, room * 0.6)));
        }

        function set(width, remember) {
            if (width === null) {
                root.style.removeProperty('--ks-split-' + column.key);
            } else {
                width = limit(width);
                root.style.setProperty('--ks-split-' + column.key, width + 'px');
            }

            handle.setAttribute('aria-valuenow', Math.round(side.getBoundingClientRect().width));

            if (remember) {
                try {
                    if (width === null) { localStorage.removeItem('ksfxSplit.' + column.key); } else { localStorage.setItem('ksfxSplit.' + column.key, width); }
                } catch (e) { /* private mode: the width holds for this page */ }

                window.dispatchEvent(new Event('resize')); // editors and the chat measure again
            }
        }

        handle.addEventListener('pointerdown', function (event) {
            if (event.button !== undefined && event.button !== 0) {
                return;
            }

            event.preventDefault();
            var startX = event.clientX, startWidth = side.getBoundingClientRect().width, width = startWidth;
            handle.setPointerCapture(event.pointerId);
            root.classList.add('ksfx-splitting');

            function move(e) { width = startWidth + (e.clientX - startX); set(width, false); }
            function end() {
                handle.removeEventListener('pointermove', move);
                handle.removeEventListener('pointerup', end);
                handle.removeEventListener('pointercancel', end);
                root.classList.remove('ksfx-splitting');
                if (Math.abs(width - startWidth) >= 1) { set(width, true); }
            }

            handle.addEventListener('pointermove', move);
            handle.addEventListener('pointerup', end);
            handle.addEventListener('pointercancel', end);
        });

        handle.addEventListener('dblclick', function () { set(null, true); });

        handle.addEventListener('keydown', function (event) {
            var step = event.key === 'ArrowLeft' ? -16 : (event.key === 'ArrowRight' ? 16 : 0);

            if (step) {
                event.preventDefault();
                set(side.getBoundingClientRect().width + step, true);
            } else if (event.key === 'Home') {
                event.preventDefault();
                set(null, true);
            }
        });

        handle.setAttribute('aria-valuemin', MIN);
        handle.setAttribute('aria-valuemax', MAX);
        handle.setAttribute('aria-valuenow', Math.round(side.getBoundingClientRect().width));
    });
})();
