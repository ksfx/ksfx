/*
 * KSFX service worker - makes KSFX installable as an app and shows /offline.html without a connection.
 *
 * Deliberately caches only the app shell (own styles, scripts, icons, fonts) - never pages or API
 * answers: chats, wikis and secrets must not end up in a device cache, and stale project data would
 * be worse than none. Pages always come from the network; only if that fails the offline page shows.
 * Bump VERSION when the precached files change in a way that must not wait for revalidation.
 */
const VERSION = 'ksfx-shell-v1';
const OFFLINE_URL = '/offline.html';
const PRECACHE = [OFFLINE_URL, '/images/icon-192.png', '/images/favicon.svg'];
const SHELL = /^\/(styles|script|vendor|images)\//;

self.addEventListener('install', event => {
    event.waitUntil(caches.open(VERSION).then(cache => cache.addAll(PRECACHE)).then(() => self.skipWaiting()));
});

self.addEventListener('activate', event => {
    event.waitUntil(caches.keys()
        .then(keys => Promise.all(keys.filter(key => key !== VERSION).map(key => caches.delete(key))))
        .then(() => self.clients.claim()));
});

self.addEventListener('fetch', event => {
    const request = event.request;

    if (request.method !== 'GET') {
        return;
    }

    const url = new URL(request.url);

    if (url.origin !== self.location.origin) {
        return; // CDN files: the browser's own HTTP cache handles them
    }

    if (request.mode === 'navigate') {
        event.respondWith(fetch(request).catch(() => caches.match(OFFLINE_URL)));
        return;
    }

    if (SHELL.test(url.pathname)) {
        // stale-while-revalidate: fast from the cache, refreshed in the background
        event.respondWith(caches.open(VERSION).then(cache => cache.match(request).then(cached => {
            const network = fetch(request).then(response => {
                if (response.ok && response.type === 'basic') {
                    cache.put(request, response.clone());
                }
                return response;
            }).catch(() => cached);

            return cached || network;
        })));
    }
});
