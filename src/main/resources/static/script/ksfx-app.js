/*
 * Installable app (PWA): registers the service worker, offers "Install app" in the user menu where
 * the browser supports an install prompt (Chrome/Edge/Android), and tells iPhone/iPad Safari users
 * once how to add KSFX to the home screen (Safari has no install prompt).
 */
(function () {
    if ('serviceWorker' in navigator) {
        window.addEventListener('load', function () {
            navigator.serviceWorker.register('/sw.js', { scope: '/' }).catch(function () { /* app works without it */ });
        });
    }

    var standalone = window.matchMedia('(display-mode: standalone)').matches || window.navigator.standalone === true;
    var deferredPrompt = null;

    window.addEventListener('beforeinstallprompt', function (event) {
        event.preventDefault();
        deferredPrompt = event;
        $('.ksfx-install-app').removeClass('d-none');
    });

    window.addEventListener('appinstalled', function () {
        deferredPrompt = null;
        $('.ksfx-install-app').addClass('d-none');
    });

    $(document).on('click', '.ksfx-install-app', function (event) {
        event.preventDefault();

        if (deferredPrompt) {
            deferredPrompt.prompt();
            deferredPrompt.userChoice.finally(function () { deferredPrompt = null; $('.ksfx-install-app').addClass('d-none'); });
        }
    });

    // iOS/iPadOS Safari (iPadOS reports itself as Mac with touch); not in other iOS browsers' own shells
    var ua = navigator.userAgent;
    var ios = /iPhone|iPad|iPod/.test(ua) || (ua.indexOf('Macintosh') >= 0 && navigator.maxTouchPoints > 1);
    var safari = /Safari/.test(ua) && !/CriOS|FxiOS|EdgiOS|OPiOS/.test(ua);
    var dismissed = false;

    try { dismissed = localStorage.getItem('ksfxIosInstallHint') === 'dismissed'; } catch (e) { }

    if (ios && safari && !standalone && !dismissed) {
        $(function () {
            var hint = $('#ksfxIosInstallHint');
            hint.removeClass('d-none');
            hint.find('.close').on('click', function () {
                hint.addClass('d-none');
                try { localStorage.setItem('ksfxIosInstallHint', 'dismissed'); } catch (e) { }
            });
        });
    }
})();
