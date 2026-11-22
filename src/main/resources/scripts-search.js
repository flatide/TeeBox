(function () {
    'use strict';
    // Search on the scripts page: shows the rows of the Registered and Deleted tables whose script
    // ID or alias contains the query, ignoring case. The list is not paged, so every script is on
    // the page and the filter needs no request. The query is kept in the address (?q=), and the
    // server puts it back into the box, so a reload or Back shows the same rows.
    var input = document.getElementById('scripts-search');
    if (!input) return;
    var DELAY_MS = 150;
    var timer = null;

    function contains(value, needle) {
        return value !== null && value.toLowerCase().indexOf(needle) >= 0;
    }

    // Shows the matching rows of one table and returns how many are shown (-1: no such table).
    // While a query is active the heading's count reads "(shown of all)".
    function filterRows(bodyId, countId, needle) {
        var body = document.getElementById(bodyId);
        if (!body) return -1;
        var rows = body.children;
        var shown = 0;
        for (var i = 0; i < rows.length; i++) {
            var row = rows[i];
            var hit = needle === '' || contains(row.getAttribute('data-script-id'), needle)
                || contains(row.getAttribute('data-alias'), needle);
            row.style.display = hit ? '' : 'none';
            if (hit) shown++;
        }
        var count = document.getElementById(countId);
        if (count) {
            count.textContent = needle === '' ? '(' + rows.length + ')'
                : '(' + shown + ' of ' + rows.length + ')';
        }
        return shown;
    }

    function show(id, visible) {
        var element = document.getElementById(id);
        if (element) element.style.display = visible ? '' : 'none';
    }

    function remember(query) {
        try {
            var params = new URLSearchParams(window.location.search);
            if (query) {
                params.set('q', query);
            } else {
                params.delete('q');
            }
            var search = params.toString();
            window.history.replaceState(window.history.state, '',
                window.location.pathname + (search ? '?' + search : '') + window.location.hash);
        } catch (e) {
            // Keeping the query in the address is a convenience (Safari refuses too many
            // replaceState calls); the rows are already filtered.
        }
    }

    function apply() {
        timer = null;
        var query = input.value.trim();
        var needle = query.toLowerCase();
        var shown = filterRows('scripts-rows', 'scripts-count', needle);
        show('scripts-no-match', needle !== '' && shown === 0);
        // The Deleted card is left out while no deleted script matches.
        var deleted = filterRows('deleted-scripts-rows', 'deleted-scripts-count', needle);
        show('deleted-scripts-card', needle === '' || deleted > 0);
        remember(query);
    }

    // A short wait after the last key, so a Hangul syllable still being composed does not empty
    // the list for a moment.
    input.addEventListener('input', function () {
        if (timer !== null) clearTimeout(timer);
        timer = setTimeout(apply, DELAY_MS);
    });
    if (input.value.trim() !== '') apply();
})();
