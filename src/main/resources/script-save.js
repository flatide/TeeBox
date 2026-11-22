(function () {
    'use strict';
    // Saving without leaving the script page: the buttons marked data-save-in-place (Save, which
    // overwrites the version in the editor, and Save inputs) post the version-source form with fetch
    // and stay on the page, so the editor keeps its text, caret, undo history and scroll position.
    // Save as new version and Debug still submit normally — they go to another version or page.
    //
    // This listener runs after the syntax pre-check's (registered earlier): while the check holds
    // the submit it has called preventDefault, and this one waits for the re-submit it makes when
    // the check passes. Without fetch, or without event.submitter, the form submits as before.
    var form = document.getElementById('version-source-form');
    if (!form || typeof window.fetch !== 'function') return;

    var SHOW_MS = 4000;
    var saving = false;
    var hideTimer = null;

    // The form as the browser would send it: every field plus the pressed button, line breaks as
    // CRLF (what a form submission sends for a textarea), so a version saved here has the same
    // bytes, and the same SHA-256, as one saved by a plain submit.
    function body(button) {
        var params = new URLSearchParams();
        function add(name, value) {
            params.append(name, typeof value === 'string' ? value.replace(/\r\n|\r|\n/g, '\r\n') : value);
        }
        new FormData(form).forEach(function (value, name) { add(name, value); });
        if (button.name) add(button.name, button.value);
        return params.toString();
    }

    function toast() {
        var element = document.getElementById('save-toast');
        if (!element) {
            element = document.createElement('div');
            element.id = 'save-toast';
            element.setAttribute('role', 'status');
            element.addEventListener('click', hide);
            document.body.appendChild(element);
        }
        return element;
    }

    function hide() {
        if (hideTimer !== null) { clearTimeout(hideTimer); hideTimer = null; }
        var element = document.getElementById('save-toast');
        if (element) element.style.display = 'none';
    }

    // A saved message goes away by itself; a failure stays until it is clicked or the next save.
    function notify(text, failed) {
        var element = toast();
        if (hideTimer !== null) { clearTimeout(hideTimer); hideTimer = null; }
        element.className = failed ? 'save-toast save-toast-err' : 'save-toast';
        element.setAttribute('aria-live', failed ? 'assertive' : 'polite');
        element.textContent = text;
        element.style.display = '';
        if (!failed) hideTimer = setTimeout(hide, SHOW_MS);
    }

    // What the save changed elsewhere on the page: the version's row in the Versions table, the
    // script's Updated time, and the Run card's input hint (it may show this version's inputs).
    function applySaved(result) {
        var rows = document.querySelectorAll('tr[data-version]');
        for (var i = 0; i < rows.length; i++) {
            if (rows[i].getAttribute('data-version') !== result.version) continue;
            var description = rows[i].querySelector('.version-description');
            if (description) description.textContent = result.description || '';
            var sha = rows[i].querySelector('.version-sha');
            if (sha) sha.textContent = result.sha256Short || '';
        }
        var updated = document.getElementById('script-updated');
        if (updated && result.updated) updated.textContent = result.updated;
        var runVersion = document.getElementById('run-input-version');
        if (runVersion && typeof Event === 'function') runVersion.dispatchEvent(new Event('change'));
    }

    function save(button) {
        saving = true;
        button.disabled = true;
        hide();
        var action = button.getAttribute('formaction') || form.getAttribute('action');
        window.fetch(action, {
            method: 'POST',
            credentials: 'same-origin',
            headers: {
                'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8',
                'Accept': 'application/json'
            },
            body: body(button)
        }).then(function (response) {
            var type = response.headers.get('Content-Type') || '';
            if (type.indexOf('application/json') < 0) {
                // A session that ended sends the request to the login page, which answers 200.
                throw new Error(response.redirected
                    ? 'you are signed out. Sign in again in another tab, then save again.'
                    : 'the server answered HTTP ' + response.status + '.');
            }
            return response.json().then(function (result) {
                if (!response.ok || !result || result.ok !== true) {
                    throw new Error(result && result.error ? result.error : 'the server answered HTTP ' + response.status + '.');
                }
                return result;
            });
        }, function () {
            throw new Error('the server could not be reached.');
        }).then(function (result) {
            applySaved(result);
            notify(button.hasAttribute('data-inputs-save')
                ? 'Inputs saved to version ' + result.version + '.'
                : 'Saved version ' + result.version + '.', false);
        }).catch(function (error) {
            notify('Not saved: ' + error.message, true);
        }).then(function () {
            saving = false;
            button.disabled = false;
        });
    }

    form.addEventListener('submit', function (event) {
        var button = event.submitter;
        if (event.defaultPrevented || !button || !button.hasAttribute('data-save-in-place')) return;
        event.preventDefault();
        if (!saving) save(button);
    });
})();
