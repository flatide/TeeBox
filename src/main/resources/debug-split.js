(function () {
    'use strict';
    // The bar between the debug page's Output and Debug State panes: drag it (or focus it and press
    // the left/right arrow keys) to share the width between them; a double-click puts back the
    // default 2 : 1. The split is Output's share of the width in percent. This browser remembers it,
    // because Restart opens a new debug page. MIN_OUTPUT / MIN_STATE match the .dbg-workbench
    // column minimums in AdminPageRenderer.pageStart.
    var workbench = document.getElementById('dbg-workbench');
    var splitter = document.getElementById('dbg-splitter');
    if (!workbench || !splitter) return;
    var KEY = 'teebox-debug-split';
    var DEFAULT_SHARE = 200 / 3;
    var MIN_OUTPUT = 240;
    var MIN_STATE = 280;
    var STEP = 2;
    var share = DEFAULT_SHARE;
    var dragging = null;

    function show(value) {
        share = value;
        workbench.style.setProperty('--dbg-output-share', value + 'fr');
        workbench.style.setProperty('--dbg-state-share', (100 - value) + 'fr');
        splitter.setAttribute('aria-valuenow', String(Math.round(value)));
    }

    // The width the two panes share (the workbench inside its border, less the bar).
    function paneWidth() {
        return workbench.clientWidth - splitter.offsetWidth;
    }

    // Keep both panes at least at their minimum width.
    function clamp(value) {
        var width = paneWidth();
        if (!(width > MIN_OUTPUT + MIN_STATE)) return value;
        return Math.min(Math.max(value, MIN_OUTPUT / width * 100), 100 - MIN_STATE / width * 100);
    }

    function remember(value) {
        try {
            if (value === null) window.localStorage.removeItem(KEY);
            else window.localStorage.setItem(KEY, String(Math.round(value * 10) / 10));
        } catch (e) {
            // No storage (private window, blocked site data): the split lasts until the page is left.
        }
    }

    function recall() {
        try {
            var stored = parseFloat(window.localStorage.getItem(KEY));
            if (stored > 0 && stored < 100) return stored;
        } catch (e) {
            // No storage: start from the default.
        }
        return DEFAULT_SHARE;
    }

    splitter.addEventListener('pointerdown', function (event) {
        if (event.button !== 0) return;
        event.preventDefault();
        dragging = event.pointerId;
        splitter.setPointerCapture(event.pointerId);
        document.body.classList.add('dbg-resizing');
    });
    splitter.addEventListener('pointermove', function (event) {
        if (dragging !== event.pointerId) return;
        // The bar's middle follows the pointer.
        var left = workbench.getBoundingClientRect().left + workbench.clientLeft;
        show(clamp((event.clientX - left - splitter.offsetWidth / 2) / paneWidth() * 100));
    });
    function stop(event) {
        if (dragging !== event.pointerId) return;
        dragging = null;
        document.body.classList.remove('dbg-resizing');
        remember(share);
    }
    splitter.addEventListener('pointerup', stop);
    splitter.addEventListener('pointercancel', stop);
    splitter.addEventListener('keydown', function (event) {
        var step = event.key === 'ArrowLeft' ? -STEP : event.key === 'ArrowRight' ? STEP : 0;
        if (!step) return;
        event.preventDefault();
        show(clamp(share + step));
        remember(share);
    });
    splitter.addEventListener('dblclick', function () {
        show(DEFAULT_SHARE);
        remember(null);
    });

    show(recall());
})();
