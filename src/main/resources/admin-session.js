// Editing and inspecting output can take hours without a page request. Report real input only,
// at most once per minute per page. Polling and programmatic scrolling must not keep a tab alive.
(function () {
    'use strict';
    var lastSent = 0;
    function onActivity(event) {
        if (!event.isTrusted || document.hidden) return;
        var now = Date.now();
        if (now - lastSent < 60000) return;
        // Navigation sends its own request. Keep counting wheel and paging keys over links.
        if (event.target.closest) {
            var activate = event.type === 'pointerdown' || event.key === 'Enter';
            if (activate && event.target.closest('a[href^="/admin"]')) return;
            if ((activate || event.key === ' ') && event.target.closest('form[action="/admin/logout"]')) return;
        }
        lastSent = now;
        fetch('/admin/session/touch', {method: 'POST', redirect: 'manual'}).catch(function () {
            // Leave unsaved edits in place. Subsequent activity can retry.
        });
    }
    ['keydown', 'input', 'pointerdown', 'wheel'].forEach(function (type) {
        document.addEventListener(type, onActivity, {capture: true, passive: true});
    });
})();
